package app.harvester.companion.browser.reader

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UHLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages Neural online + local Android TTS playback, lookahead buffering,
 * voice previews, and sentence/word highlight synchronization for Reader Mode.
 */
internal class ReaderTtsController(
    private val mainHandler: Handler,
    private val state: MutableStateFlow<ReaderUiState>,
    private val appContextProvider: () -> Context?,
) {
    companion object {
        private const val LOCAL_LOOKAHEAD_COUNT = 4
        private const val NEURAL_START_FALLBACK_TIMEOUT_MS = 3500L
    }

    val savedSentenceByUrl = ConcurrentHashMap<String, Int>()
    private val ttsSessionGen = AtomicLong(0L)

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var lastAppliedLocalVoiceKey: String = ""

    @Volatile
    private var localQueuedUpToIndex: Int = -1

    @Volatile
    private var localSpeakingActiveGen: Long = -1L

    fun ensureReadyAndCatalogVoices(ctx: Context, langTag: String) {
        updateVoiceCatalog(tts?.takeIf { ttsReady }, langTag)

        val existing = tts
        if (existing != null && ttsReady) return

        try {
            val app = ctx.applicationContext
            tts = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    attachUtteranceListener()
                    mainHandler.post {
                        updateVoiceCatalog(tts, state.value.detectedLang)
                    }
                } else {
                    ttsReady = false
                }
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS prewarm failed: ${e.message}")
        }
    }

    fun updateVoiceCatalog(engine: TextToSpeech?, langTag: String) {
        val (options, hasOffline) = ReaderVoiceCatalog.buildCatalog(engine, langTag)
        state.update {
            it.copy(
                availableVoices = options,
                hasOfflineVoicesForLang = hasOffline
            )
        }
    }

    fun previewVoice(ctx: Context, option: ReaderVoiceOption) {
        val lang = state.value.detectedLang
        val speed = state.value.prefs.ttsSpeed
        state.update { it.copy(previewingVoiceName = option.name) }

        if (option.isNeural && option.name.startsWith("neural:")) {
            val shortName = option.name.removePrefix("neural:")
            NeuralTtsClient.speakDemoLine(
                context = ctx,
                voiceShortName = shortName,
                articleLangTag = lang,
                speed = speed,
                onStarted = {
                    state.update { it.copy(previewingVoiceName = option.name) }
                },
                onFinished = {
                    state.update { cur ->
                        if (cur.previewingVoiceName == option.name) cur.copy(previewingVoiceName = null) else cur
                    }
                },
                onFallbackNeeded = {
                    speakLocalDemoLine(ctx, option, lang, speed)
                }
            )
        } else {
            NeuralTtsClient.stopDemo()
            speakLocalDemoLine(ctx, option, lang, speed)
        }
    }

    fun togglePlayPause(ctx: Context) {
        val s = state.value
        if (!s.prefs.ttsEnabled) return
        if (s.ttsPlaying) {
            pause(keepHighlight = true)
            return
        }
        if (s.sentences.isEmpty()) return
        val saved = savedSentenceByUrl[s.currentUrl]
        val startIdx = when {
            s.ttsIndex in s.sentences.indices -> s.ttsIndex
            saved != null && saved in s.sentences.indices -> saved
            else -> 0
        }
        speakFromIndex(ctx, startIdx)
    }

    fun playFromSentenceIndex(index: Int) {
        val ctx = appContextProvider() ?: return
        val s = state.value
        if (!s.prefs.ttsEnabled || s.sentences.isEmpty()) return
        val clamped = index.coerceIn(0, s.sentences.lastIndex)
        speakFromIndex(ctx, clamped)
    }

    fun skip(ctx: Context, delta: Int) {
        val s = state.value
        if (s.sentences.isEmpty()) return
        val base = if (s.ttsIndex >= 0) s.ttsIndex else (savedSentenceByUrl[s.currentUrl] ?: 0)
        val nextIdx = (base + delta).coerceIn(0, s.sentences.lastIndex)
        speakFromIndex(ctx, nextIdx)
    }

    fun seekToSentenceFromMedia(positionMs: Long) {
        val ctx = appContextProvider() ?: return
        val s = state.value
        if (s.sentences.isEmpty()) return
        val targetIdx = ((positionMs / 1000L).toInt() - 1).coerceIn(0, s.sentences.lastIndex)
        if (s.ttsPlaying) {
            speakFromIndex(ctx, targetIdx)
        } else {
            if (s.currentUrl.isNotBlank()) savedSentenceByUrl[s.currentUrl] = targetIdx
            state.update { it.copy(ttsIndex = targetIdx) }
            if (s.isActive) GeckoWebExtensionBridge.sendReaderTtsHighlight(targetIdx, playing = false)
        }
    }

    fun speakFromIndex(ctx: Context, requestedIndex: Int) {
        val st = state.value
        val startIdx = findNextSpeakableIndex(st.sentences, requestedIndex)
        if (startIdx < 0) {
            stop()
            return
        }

        val gen = ttsSessionGen.incrementAndGet()
        NeuralTtsClient.stop()
        try { tts?.stop() } catch (_: Exception) {}
        localSpeakingActiveGen = -1L
        localQueuedUpToIndex = -1

        val forceLocal = st.prefs.voiceName.startsWith("local:")
        if (!forceLocal) {
            speakNeuralAt(ctx, gen, startIdx)
        } else {
            speakLocalFrom(ctx, gen, startIdx)
        }
    }

    fun pause(keepHighlight: Boolean = true) {
        stopAllEnginesInternal()
        val st = state.value
        if (st.currentUrl.isNotBlank() && st.ttsIndex in st.sentences.indices) {
            savedSentenceByUrl[st.currentUrl] = st.ttsIndex
        }
        if (st.isActive) {
            GeckoWebExtensionBridge.sendReaderTtsHighlight(
                index = if (keepHighlight) st.ttsIndex else -1,
                playing = false
            )
        }
        state.update { it.copy(ttsPlaying = false) }
        appContextProvider()?.let { ctx ->
            val keepNotif = keepHighlight && st.isActive && st.sentences.isNotEmpty() && st.ttsIndex >= 0
            ReaderTtsMediaService.sync(ctx, shouldRun = keepNotif, isPlaying = false)
        }
    }

    fun stop() {
        stopAllEnginesInternal()
        val st = state.value
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl.remove(st.currentUrl)
        }
        if (st.isActive) {
            GeckoWebExtensionBridge.sendReaderTtsHighlight(-1, playing = false)
        }
        state.update { it.copy(ttsPlaying = false, ttsIndex = -1) }
        appContextProvider()?.let { ReaderTtsMediaService.sync(it, shouldRun = false, isPlaying = false) }
    }

    fun stopAllEnginesInternal() {
        ttsSessionGen.incrementAndGet()
        localSpeakingActiveGen = -1L
        localQueuedUpToIndex = -1
        NeuralTtsClient.stop()
        NeuralTtsClient.stopDemo()
        state.update { it.copy(previewingVoiceName = null) }
        try { tts?.stop() } catch (_: Exception) {}
    }

    private fun speakLocalDemoLine(ctx: Context, option: ReaderVoiceOption, langTag: String, speed: Float) {
        val demoText = NeuralTtsClient.demoLineForLanguage(langTag)
        val engine = tts
        val runSpeak: (TextToSpeech) -> Unit = { e ->
            try {
                val previewPrefs = state.value.prefs.copy(
                    voiceGender = option.gender,
                    voiceName = option.name
                )
                lastAppliedLocalVoiceKey = ""
                applyLocalVoiceOnce(e, langTag, previewPrefs)
                e.setSpeechRate(speed)
                e.speak(demoText, TextToSpeech.QUEUE_FLUSH, Bundle(), "uh_demo_${System.currentTimeMillis()}")
                mainHandler.postDelayed({
                    state.update { cur ->
                        if (cur.previewingVoiceName == option.name) cur.copy(previewingVoiceName = null) else cur
                    }
                }, 2600L)
            } catch (_: Exception) {
                state.update { it.copy(previewingVoiceName = null) }
            }
        }
        if (engine != null && ttsReady) {
            runSpeak(engine)
        } else {
            try {
                tts = TextToSpeech(ctx.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsReady = true
                        attachUtteranceListener()
                        mainHandler.post {
                            tts?.let {
                                updateVoiceCatalog(it, state.value.detectedLang)
                                runSpeak(it)
                            }
                        }
                    } else {
                        mainHandler.post { state.update { it.copy(previewingVoiceName = null) } }
                    }
                }
            } catch (_: Exception) {
                state.update { it.copy(previewingVoiceName = null) }
            }
        }
    }

    private fun attachUtteranceListener() {
        try {
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    val (gen, idx) = ReaderTextSanitizer.parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen != gen) return@post
                        val st = state.value
                        if (!st.ttsPlaying || !st.isActive) return@post
                        if (st.currentUrl.isNotBlank()) {
                            savedSentenceByUrl[st.currentUrl] = idx
                        }
                        state.update { it.copy(ttsIndex = idx) }
                        GeckoWebExtensionBridge.sendReaderTtsHighlight(idx, playing = true)
                        enqueueLocalLookahead(gen, idx)
                    }
                }

                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                    val (gen, idx) = ReaderTextSanitizer.parseUtteranceId(utteranceId) ?: return
                    if (localSpeakingActiveGen != gen) return
                    val len = (end - start).coerceAtLeast(1)
                    GeckoWebExtensionBridge.sendReaderTtsWord(idx, start, len)
                }

                override fun onDone(utteranceId: String?) {
                    val (gen, doneIdx) = ReaderTextSanitizer.parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen != gen) return@post
                        val st = state.value
                        if (!st.ttsPlaying || !st.isActive) return@post
                        val nextPlayable = findNextSpeakableIndex(st.sentences, doneIdx + 1)
                        if (nextPlayable < 0) {
                            stop()
                        } else if (nextPlayable > localQueuedUpToIndex) {
                            enqueueLocalLookahead(gen, doneIdx)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    val (gen, _) = ReaderTextSanitizer.parseUtteranceId(utteranceId) ?: return
                    mainHandler.post {
                        if (localSpeakingActiveGen == gen) {
                            pause(keepHighlight = true)
                        }
                    }
                }
            })
        } catch (e: Exception) {
            UHLog.w("reader", "TTS listener setup failed: ${e.message}")
        }
    }

    private fun speakNeuralAt(ctx: Context, gen: Long, index: Int) {
        if (ttsSessionGen.get() != gen) return
        val st = state.value
        if (!st.isActive) return

        val sequence = mutableListOf<Pair<Int, String>>()
        for (i in index.coerceAtLeast(0) until st.sentences.size) {
            val cleaned = ReaderTextSanitizer.cleanSentenceForSpeech(st.sentences[i], st.detectedLang)
            if (cleaned.length >= 2 && !ReaderTextSanitizer.isUnnecessaryBoilerplate(cleaned)) {
                sequence.add(i to cleaned)
            }
        }
        if (sequence.isEmpty()) {
            stop()
            return
        }

        val firstIdx = sequence.first().first
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl[st.currentUrl] = firstIdx
        }
        state.update { it.copy(ttsPlaying = true, ttsIndex = firstIdx) }
        GeckoWebExtensionBridge.sendReaderTtsHighlight(firstIdx, playing = true)
        ReaderTtsMediaService.sync(ctx, shouldRun = true, isPlaying = true)

        val neuralStartedOrFallenBack = AtomicBoolean(false)
        mainHandler.postDelayed({
            if (ttsSessionGen.get() == gen &&
                state.value.isActive &&
                state.value.ttsPlaying &&
                neuralStartedOrFallenBack.compareAndSet(false, true)
            ) {
                UHLog.d("reader", "Online Neural TTS timed out starting, switching to on-device voice")
                NeuralTtsClient.stop()
                speakLocalFrom(ctx, gen, firstIdx)
            }
        }, NEURAL_START_FALLBACK_TIMEOUT_MS)

        NeuralTtsClient.speakSequence(
            context = ctx,
            items = sequence,
            langTag = st.detectedLang,
            prefs = st.prefs,
            onSentenceStarted = { sentenceIdx ->
                if (ttsSessionGen.get() != gen || !state.value.isActive) return@speakSequence
                neuralStartedOrFallenBack.set(true)
                val curUrl = state.value.currentUrl
                if (curUrl.isNotBlank()) {
                    savedSentenceByUrl[curUrl] = sentenceIdx
                }
                state.update { it.copy(ttsPlaying = true, ttsIndex = sentenceIdx) }
                GeckoWebExtensionBridge.sendReaderTtsHighlight(sentenceIdx, playing = true)
            },
            onWordProgress = { sentenceIdx, charOffset, charLen ->
                if (ttsSessionGen.get() == gen && state.value.ttsPlaying) {
                    GeckoWebExtensionBridge.sendReaderTtsWord(sentenceIdx, charOffset, charLen)
                }
            },
            onSequenceCompleted = {
                neuralStartedOrFallenBack.set(true)
                if (ttsSessionGen.get() == gen && state.value.ttsPlaying) {
                    stop()
                }
            },
            onFallbackNeeded = { failedIdx ->
                if (ttsSessionGen.get() == gen && state.value.isActive &&
                    neuralStartedOrFallenBack.compareAndSet(false, true)
                ) {
                    UHLog.d("reader", "Online Neural TTS unavailable, switching to on-device voice")
                    speakLocalFrom(ctx, gen, failedIdx)
                }
            }
        )
    }

    private fun speakLocalFrom(ctx: Context, gen: Long, startIdx: Int) {
        if (ttsSessionGen.get() != gen) return
        val engine = tts
        if (engine != null && ttsReady) {
            startLocalQueue(engine, gen, startIdx)
            return
        }

        try {
            val app = ctx.applicationContext
            tts = TextToSpeech(app) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    attachUtteranceListener()
                    mainHandler.post {
                        if (ttsSessionGen.get() != gen) return@post
                        tts?.let {
                            updateVoiceCatalog(it, state.value.detectedLang)
                            startLocalQueue(it, gen, startIdx)
                        }
                    }
                } else {
                    ttsReady = false
                    mainHandler.post { pause(keepHighlight = true) }
                }
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS init failed: ${e.message}")
            pause(keepHighlight = true)
        }
    }

    private fun startLocalQueue(engine: TextToSpeech, gen: Long, startIdx: Int) {
        if (ttsSessionGen.get() != gen) return
        val st = state.value
        val actualIdx = findNextSpeakableIndex(st.sentences, startIdx)
        if (actualIdx < 0) {
            stop()
            return
        }

        localSpeakingActiveGen = gen
        localQueuedUpToIndex = actualIdx
        if (st.currentUrl.isNotBlank()) {
            savedSentenceByUrl[st.currentUrl] = actualIdx
        }
        state.update { it.copy(ttsPlaying = true, ttsIndex = actualIdx) }
        GeckoWebExtensionBridge.sendReaderTtsHighlight(actualIdx, playing = true)
        appContextProvider()?.let { ReaderTtsMediaService.sync(it, shouldRun = true, isPlaying = true) }

        try {
            applyLocalVoiceOnce(engine, st.detectedLang, st.prefs)
            engine.setSpeechRate(st.prefs.ttsSpeed)
            val text = ReaderTextSanitizer.cleanSentenceForSpeech(st.sentences[actualIdx])
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), "uh_tts_${gen}_$actualIdx")
            enqueueLocalLookahead(gen, actualIdx)
        } catch (e: Exception) {
            UHLog.w("reader", "Local TTS speak failed: ${e.message}")
            pause(keepHighlight = true)
        }
    }

    private fun enqueueLocalLookahead(gen: Long, currentIndex: Int) {
        val engine = tts ?: return
        if (!ttsReady || localSpeakingActiveGen != gen) return
        val sentences = state.value.sentences
        val targetUpTo = (currentIndex + LOCAL_LOOKAHEAD_COUNT).coerceAtMost(sentences.lastIndex)
        var cursor = localQueuedUpToIndex + 1
        while (cursor <= targetUpTo) {
            val nextIdx = findNextSpeakableIndex(sentences, cursor)
            if (nextIdx < 0 || nextIdx > targetUpTo) break
            val cleanText = ReaderTextSanitizer.cleanSentenceForSpeech(sentences[nextIdx])
            try {
                engine.speak(cleanText, TextToSpeech.QUEUE_ADD, Bundle(), "uh_tts_${gen}_$nextIdx")
                localQueuedUpToIndex = nextIdx
            } catch (_: Exception) {
                break
            }
            cursor = nextIdx + 1
        }
    }

    private fun applyLocalVoiceOnce(engine: TextToSpeech, langTag: String, prefs: ReaderPrefsState) {
        val voiceKey = "${langTag}|${prefs.voiceGender.id}|${prefs.voiceName}"
        if (voiceKey == lastAppliedLocalVoiceKey) return
        ReaderVoiceCatalog.applyLocalVoice(engine, langTag, prefs)
        lastAppliedLocalVoiceKey = voiceKey
    }

    private fun findNextSpeakableIndex(sentences: List<String>, start: Int): Int {
        val lang = state.value.detectedLang
        for (i in start.coerceAtLeast(0) until sentences.size) {
            val cleaned = ReaderTextSanitizer.cleanSentenceForSpeech(sentences[i], lang)
            if (cleaned.length >= 2 && !ReaderTextSanitizer.isUnnecessaryBoilerplate(cleaned)) {
                return i
            }
        }
        return -1
    }
}
