package app.harvester.companion.browser.reader

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import app.harvester.companion.UHLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Dual-MediaPlayer gapless audio sequencer and demo preview player for Neural TTS.
 */
internal class NeuralTtsPlayer(
    private val scope: CoroutineScope,
    private val mainHandler: Handler,
    private val synthesizer: NeuralTtsSynthesizer,
) {
    private val generation = AtomicLong(0L)
    private val demoGeneration = AtomicLong(0L)
    private val wordTracker = NeuralTtsWordTracker(mainHandler) { generation.get() }

    @Volatile
    private var mediaPlayer: MediaPlayer? = null

    @Volatile
    private var nextMediaPlayer: MediaPlayer? = null

    @Volatile
    private var nextPreparedFile: File? = null

    @Volatile
    private var nextPreparedIndex: Int = -1

    @Volatile
    private var nextPreparedChunk: SynthesizedChunk? = null

    @Volatile
    private var nextPreparedText: String = ""

    @Volatile
    private var demoPlayer: MediaPlayer? = null

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var demoJob: Job? = null

    fun stop() {
        generation.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        wordTracker.stop()
        releaseAllPlayers()
        synthesizer.clearPrefetchCache()
    }

    fun stopDemo() {
        demoGeneration.incrementAndGet()
        demoJob?.cancel()
        demoJob = null
        releaseDemoPlayer()
    }

    fun speakDemoLine(
        context: Context,
        voiceShortName: String,
        articleLangTag: String,
        speed: Float,
        onStarted: () -> Unit,
        onFinished: () -> Unit,
        onFallbackNeeded: () -> Unit
    ) {
        val dGen = demoGeneration.incrementAndGet()
        demoJob?.cancel()
        releaseDemoPlayer()
        synthesizer.resetWsCooldown()

        val spec = NeuralTtsVoiceCatalog.findSpecByShortName(voiceShortName)
        val effectiveLangTag = if (spec != null && !spec.isMultilingual) {
            spec.langTag
        } else {
            articleLangTag.ifBlank { spec?.langTag ?: "en-US" }
        }
        val ssmlLang = spec?.langTag ?: effectiveLangTag.ifBlank { "en-US" }
        val demoText = NeuralTtsVoiceCatalog.demoLineForLanguage(articleLangTag.ifBlank { effectiveLangTag })
        val ratePct = ((speed - 1.0f) * 100f).roundToInt().coerceIn(-40, 100)
        val appCtx = context.applicationContext

        demoJob = scope.launch {
            val chunk = synthesizer.synthesizeWithSkewRetry(appCtx, demoText, voiceShortName, ssmlLang, ratePct)
            if (demoGeneration.get() != dGen) {
                runCatching { chunk?.audioFile?.delete() }
                return@launch
            }
            if (chunk == null || !chunk.audioFile.exists() || chunk.audioFile.length() < 64L) {
                mainHandler.post {
                    if (demoGeneration.get() == dGen) onFallbackNeeded()
                }
                return@launch
            }

            mainHandler.post {
                if (demoGeneration.get() != dGen) {
                    runCatching { chunk.audioFile.delete() }
                    return@post
                }
                try {
                    val mp = createSpeechMediaPlayer(chunk.audioFile).apply {
                        setOnCompletionListener {
                            runCatching { chunk.audioFile.delete() }
                            releaseDemoPlayer()
                            if (demoGeneration.get() == dGen) onFinished()
                        }
                        setOnErrorListener { _, _, _ ->
                            runCatching { chunk.audioFile.delete() }
                            releaseDemoPlayer()
                            if (demoGeneration.get() == dGen) onFallbackNeeded()
                            true
                        }
                        prepare()
                        applySpeedIfNeeded(this, chunk.playbackSpeed)
                        start()
                    }
                    demoPlayer = mp
                    onStarted()
                } catch (e: Exception) {
                    UHLog.w("reader_tts", "Demo playback failed: ${e.message}")
                    runCatching { chunk.audioFile.delete() }
                    releaseDemoPlayer()
                    if (demoGeneration.get() == dGen) onFallbackNeeded()
                }
            }
        }
    }

    fun speakSequence(
        context: Context,
        items: List<Pair<Int, String>>,
        langTag: String,
        prefs: ReaderPrefsState,
        onSentenceStarted: (sentenceIndex: Int) -> Unit,
        onWordProgress: (sentenceIndex: Int, charOffset: Int, charLength: Int) -> Unit,
        onSequenceCompleted: () -> Unit,
        onFallbackNeeded: (failedSentenceIndex: Int) -> Unit
    ) {
        if (items.isEmpty()) {
            onSequenceCompleted()
            return
        }
        stopDemo()
        val gen = generation.incrementAndGet()
        activeJob?.cancel()
        wordTracker.stop()
        releaseAllPlayers()
        synthesizer.clearPrefetchCache()
        synthesizer.resetWsCooldown()

        val spec = NeuralTtsVoiceCatalog.resolveVoiceSpec(langTag, prefs)
        val ratePct = ((prefs.ttsSpeed - 1.0f) * 100f).roundToInt().coerceIn(-40, 100)
        val appCtx = context.applicationContext

        playPositionInSequence(
            appCtx = appCtx,
            gen = gen,
            items = items,
            pos = 0,
            spec = spec,
            ratePct = ratePct,
            onSentenceStarted = onSentenceStarted,
            onWordProgress = onWordProgress,
            onSequenceCompleted = onSequenceCompleted,
            onFallbackNeeded = onFallbackNeeded
        )
    }

    private fun playPositionInSequence(
        appCtx: Context,
        gen: Long,
        items: List<Pair<Int, String>>,
        pos: Int,
        spec: NeuralVoiceSpec,
        ratePct: Int,
        onSentenceStarted: (Int) -> Unit,
        onWordProgress: (Int, Int, Int) -> Unit,
        onSequenceCompleted: () -> Unit,
        onFallbackNeeded: (Int) -> Unit
    ) {
        if (generation.get() != gen) return
        if (pos !in items.indices) {
            releaseAllPlayers()
            onSequenceCompleted()
            return
        }

        val (sentenceIndex, sentenceText) = items[pos]

        for (lookahead in 1..3) {
            val aheadPos = pos + lookahead
            if (aheadPos in items.indices) {
                synthesizer.prefetch(appCtx, items[aheadPos].second, spec.shortName, spec.langTag, ratePct)
            }
        }

        val alreadyPrepared = nextMediaPlayer
        val alreadyChunk = nextPreparedChunk
        if (alreadyPrepared != null && alreadyChunk != null && nextPreparedIndex == sentenceIndex) {
            nextMediaPlayer = null
            nextPreparedChunk = null
            nextPreparedFile = null
            nextPreparedIndex = -1
            nextPreparedText = ""

            val oldPlayer = mediaPlayer
            mediaPlayer = alreadyPrepared
            runCatching { oldPlayer?.release() }

            onSentenceStarted(sentenceIndex)
            attachActivePlayerCallbacks(
                appCtx = appCtx,
                gen = gen,
                mp = alreadyPrepared,
                chunk = alreadyChunk,
                sentenceIndex = sentenceIndex,
                sentenceText = sentenceText,
                items = items,
                pos = pos,
                spec = spec,
                ratePct = ratePct,
                onSentenceStarted = onSentenceStarted,
                onWordProgress = onWordProgress,
                onSequenceCompleted = onSequenceCompleted,
                onFallbackNeeded = onFallbackNeeded
            )
            prepareNextChainedPlayer(appCtx, gen, alreadyPrepared, items, pos + 1, spec, ratePct)
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            val chunk = synthesizer.fetchOrSynthesize(appCtx, sentenceText, spec.shortName, spec.langTag, ratePct)
            if (generation.get() != gen) return@launch

            if (chunk == null || !chunk.audioFile.exists() || chunk.audioFile.length() < 64L) {
                mainHandler.post {
                    if (generation.get() == gen) onFallbackNeeded(sentenceIndex)
                }
                return@launch
            }

            mainHandler.post {
                if (generation.get() != gen) {
                    runCatching { chunk.audioFile.delete() }
                    return@post
                }
                try {
                    releaseAllPlayers()
                    val mp = createSpeechMediaPlayer(chunk.audioFile)
                    mp.prepare()
                    applySpeedIfNeeded(mp, chunk.playbackSpeed)
                    mp.start()
                    mediaPlayer = mp
                    onSentenceStarted(sentenceIndex)
                    attachActivePlayerCallbacks(
                        appCtx = appCtx,
                        gen = gen,
                        mp = mp,
                        chunk = chunk,
                        sentenceIndex = sentenceIndex,
                        sentenceText = sentenceText,
                        items = items,
                        pos = pos,
                        spec = spec,
                        ratePct = ratePct,
                        onSentenceStarted = onSentenceStarted,
                        onWordProgress = onWordProgress,
                        onSequenceCompleted = onSequenceCompleted,
                        onFallbackNeeded = onFallbackNeeded
                    )
                    prepareNextChainedPlayer(appCtx, gen, mp, items, pos + 1, spec, ratePct)
                } catch (e: Exception) {
                    UHLog.w("reader_tts", "Neural MediaPlayer start failed: ${e.message}")
                    runCatching { chunk.audioFile.delete() }
                    releaseAllPlayers()
                    if (generation.get() == gen) onFallbackNeeded(sentenceIndex)
                }
            }
        }
    }

    private fun attachActivePlayerCallbacks(
        appCtx: Context,
        gen: Long,
        mp: MediaPlayer,
        chunk: SynthesizedChunk,
        sentenceIndex: Int,
        sentenceText: String,
        items: List<Pair<Int, String>>,
        pos: Int,
        spec: NeuralVoiceSpec,
        ratePct: Int,
        onSentenceStarted: (Int) -> Unit,
        onWordProgress: (Int, Int, Int) -> Unit,
        onSequenceCompleted: () -> Unit,
        onFallbackNeeded: (Int) -> Unit
    ) {
        mp.setOnCompletionListener {
            wordTracker.stop()
            runCatching { chunk.audioFile.delete() }
            if (generation.get() != gen) {
                runCatching { mp.release() }
                return@setOnCompletionListener
            }
            if (pos + 1 < items.size) {
                playPositionInSequence(
                    appCtx = appCtx,
                    gen = gen,
                    items = items,
                    pos = pos + 1,
                    spec = spec,
                    ratePct = ratePct,
                    onSentenceStarted = onSentenceStarted,
                    onWordProgress = onWordProgress,
                    onSequenceCompleted = onSequenceCompleted,
                    onFallbackNeeded = onFallbackNeeded
                )
            } else {
                releaseAllPlayers()
                onSequenceCompleted()
            }
        }
        mp.setOnErrorListener { _, _, _ ->
            wordTracker.stop()
            runCatching { chunk.audioFile.delete() }
            releaseAllPlayers()
            if (generation.get() == gen) {
                onFallbackNeeded(sentenceIndex)
            }
            true
        }
        wordTracker.start(gen, mp, chunk.words, sentenceText) { offset, len ->
            onWordProgress(sentenceIndex, offset, len)
        }
    }

    private fun prepareNextChainedPlayer(
        appCtx: Context,
        gen: Long,
        currentPlayer: MediaPlayer,
        items: List<Pair<Int, String>>,
        nextPos: Int,
        spec: NeuralVoiceSpec,
        ratePct: Int
    ) {
        if (nextPos !in items.indices) return
        val (nextSentenceIdx, nextText) = items[nextPos]

        scope.launch {
            val nextChunk = synthesizer.fetchOrSynthesize(appCtx, nextText, spec.shortName, spec.langTag, ratePct)
            if (generation.get() != gen) {
                runCatching { nextChunk?.audioFile?.delete() }
                return@launch
            }
            if (nextChunk == null || !nextChunk.audioFile.exists() || nextChunk.audioFile.length() < 64L) {
                return@launch
            }

            mainHandler.post {
                if (generation.get() != gen || mediaPlayer !== currentPlayer) {
                    runCatching { nextChunk.audioFile.delete() }
                    return@post
                }
                try {
                    releaseNextPlayerOnly()
                    val nextMp = createSpeechMediaPlayer(nextChunk.audioFile)
                    nextMp.prepare()
                    applySpeedIfNeeded(nextMp, nextChunk.playbackSpeed)
                    currentPlayer.setNextMediaPlayer(nextMp)
                    nextMediaPlayer = nextMp
                    nextPreparedChunk = nextChunk
                    nextPreparedFile = nextChunk.audioFile
                    nextPreparedIndex = nextSentenceIdx
                    nextPreparedText = nextText
                } catch (e: Exception) {
                    UHLog.w("reader_tts", "Gapless next-player chain skipped: ${e.message}")
                    releaseNextPlayerOnly()
                    synthesizer.putCachedChunk(nextText, spec.shortName, ratePct, nextChunk)
                }
            }
        }
    }

    private fun createSpeechMediaPlayer(audioFile: File): MediaPlayer {
        return MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(audioFile.absolutePath)
        }
    }

    private fun applySpeedIfNeeded(mp: MediaPlayer, speed: Float) {
        if (kotlin.math.abs(speed - 1.0f) < 0.03f) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = mp.playbackParams
                params.speed = speed.coerceIn(0.5f, 2.5f)
                mp.playbackParams = params
            }
        }
    }

    private fun releaseNextPlayerOnly() {
        val next = nextMediaPlayer
        nextMediaPlayer = null
        nextPreparedChunk = null
        val f = nextPreparedFile
        nextPreparedFile = null
        nextPreparedIndex = -1
        nextPreparedText = ""
        if (next != null) {
            runCatching { if (next.isPlaying) next.stop() }
            runCatching { next.release() }
        }
        if (f != null) {
            runCatching { f.delete() }
        }
    }

    private fun releaseAllPlayers() {
        releaseNextPlayerOnly()
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }

    private fun releaseDemoPlayer() {
        val mp = demoPlayer
        demoPlayer = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }
}
