package app.harvester.companion.browser.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Host facade for online Neural TTS in Reader Mode Read Aloud.
 */
object NeuralTtsClient {

    typealias NeuralVoiceSpec = app.harvester.companion.browser.reader.NeuralVoiceSpec
    typealias WordMark = app.harvester.companion.browser.reader.WordMark
    typealias SynthesizedChunk = app.harvester.companion.browser.reader.SynthesizedChunk

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val synthesizer = NeuralTtsSynthesizer(scope)
    private val player = NeuralTtsPlayer(scope, mainHandler, synthesizer)

    fun demoLineForLanguage(langTag: String): String =
        NeuralTtsVoiceCatalog.demoLineForLanguage(langTag)

    fun voicesForLanguage(langTag: String): List<ReaderVoiceOption> =
        NeuralTtsVoiceCatalog.voicesForLanguage(langTag)

    fun resolveVoiceSpec(langTag: String, prefs: ReaderPrefsState): NeuralVoiceSpec =
        NeuralTtsVoiceCatalog.resolveVoiceSpec(langTag, prefs)

    fun findSpecByShortName(shortName: String): NeuralVoiceSpec? =
        NeuralTtsVoiceCatalog.findSpecByShortName(shortName)

    fun normalizeBaseLang(langTag: String): String =
        NeuralTtsVoiceCatalog.normalizeBaseLang(langTag)

    fun stop() = player.stop()

    fun stopDemo() = player.stopDemo()

    fun speakDemoLine(
        context: Context,
        voiceShortName: String,
        articleLangTag: String,
        speed: Float,
        onStarted: () -> Unit = {},
        onFinished: () -> Unit = {},
        onFallbackNeeded: () -> Unit = {}
    ) = player.speakDemoLine(
        context = context,
        voiceShortName = voiceShortName,
        articleLangTag = articleLangTag,
        speed = speed,
        onStarted = onStarted,
        onFinished = onFinished,
        onFallbackNeeded = onFallbackNeeded
    )

    fun speakSequence(
        context: Context,
        items: List<Pair<Int, String>>,
        langTag: String,
        prefs: ReaderPrefsState,
        onSentenceStarted: (sentenceIndex: Int) -> Unit,
        onWordProgress: (sentenceIndex: Int, charOffset: Int, charLength: Int) -> Unit,
        onSequenceCompleted: () -> Unit,
        onFallbackNeeded: (failedSentenceIndex: Int) -> Unit
    ) = player.speakSequence(
        context = context,
        items = items,
        langTag = langTag,
        prefs = prefs,
        onSentenceStarted = onSentenceStarted,
        onWordProgress = onWordProgress,
        onSequenceCompleted = onSequenceCompleted,
        onFallbackNeeded = onFallbackNeeded
    )
}
