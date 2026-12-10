package app.harvester.companion.browser.reader

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Request
import org.json.JSONObject

// --- Section: NeuralTtsClient ---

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

// --- Section: NeuralTtsWordTracker ---

data class WordMark(
    val startMs: Long,
    val charOffset: Int,
    val charLength: Int,
    val wordText: String
)

/**
 * Parses word-boundary timestamps, aligns offsets to source text, and polls MediaPlayer progress.
 */
internal class NeuralTtsWordTracker(
    private val mainHandler: Handler,
    private val currentGeneration: () -> Long,
) {
    @Volatile
    private var wordTrackerRunnable: Runnable? = null

    fun start(
        gen: Long,
        mp: MediaPlayer,
        words: List<WordMark>,
        sourceText: String,
        onWordProgress: (Int, Int) -> Unit
    ) {
        stop()
        if (words.isEmpty() && sourceText.isEmpty()) return

        var lastEmittedIdx = -1
        val runnable = object : Runnable {
            override fun run() {
                if (currentGeneration() != gen) return
                val posMs = try {
                    if (mp.isPlaying) mp.currentPosition.toLong() else -1L
                } catch (_: Exception) {
                    -1L
                }
                if (posMs < 0L) return

                if (words.isNotEmpty()) {
                    var activeIdx = -1
                    for (i in words.indices) {
                        if (words[i].startMs <= posMs + 35L) {
                            activeIdx = i
                        } else {
                            break
                        }
                    }
                    if (activeIdx >= 0 && activeIdx != lastEmittedIdx) {
                        lastEmittedIdx = activeIdx
                        val w = words[activeIdx]
                        onWordProgress(w.charOffset, w.charLength)
                    }
                } else {
                    val durMs = runCatching { mp.duration.toLong() }.getOrDefault(0L)
                    if (durMs > 100L) {
                        val frac = (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 0.99f)
                        val offset = (frac * sourceText.length).toInt().coerceIn(0, (sourceText.length - 1).coerceAtLeast(0))
                        if (offset != lastEmittedIdx) {
                            lastEmittedIdx = offset
                            onWordProgress(offset, 1)
                        }
                    }
                }
                mainHandler.postDelayed(this, 48L)
            }
        }
        wordTrackerRunnable = runnable
        mainHandler.post(runnable)
    }

    fun stop() {
        wordTrackerRunnable?.let { mainHandler.removeCallbacks(it) }
        wordTrackerRunnable = null
    }

    companion object {
        fun parseWordMetadata(jsonStr: String, out: MutableList<WordMark>) {
            try {
                val root = JSONObject(jsonStr)
                val meta = root.optJSONArray("Metadata") ?: return
                for (i in 0 until meta.length()) {
                    val item = meta.optJSONObject(i) ?: continue
                    if (item.optString("Type") != "WordBoundary") continue
                    val data = item.optJSONObject("Data") ?: continue
                    val offsetTicks = data.optLong("Offset", 0L)
                    val startMs = offsetTicks / 10_000L
                    val textObj = data.optJSONObject("text") ?: continue
                    val wordText = textObj.optString("Text", "")
                    if (wordText.isNotEmpty()) {
                        out.add(
                            WordMark(
                                startMs = startMs,
                                charOffset = 0,
                                charLength = wordText.length,
                                wordText = wordText
                            )
                        )
                    }
                }
            } catch (_: Exception) {}
        }

        fun alignWordOffsetsToText(rawMarks: List<WordMark>, sourceText: String): List<WordMark> {
            if (rawMarks.isEmpty()) return emptyList()
            val lowerSrc = sourceText.lowercase(Locale.ROOT)
            var cursor = 0
            val aligned = ArrayList<WordMark>(rawMarks.size)
            for (m in rawMarks) {
                val needle = m.wordText.trim().lowercase(Locale.ROOT)
                if (needle.isEmpty()) continue
                var found = lowerSrc.indexOf(needle, cursor)
                if (found < 0 && cursor > 0) {
                    found = lowerSrc.indexOf(needle, (cursor - 8).coerceAtLeast(0))
                }
                if (found >= 0) {
                    aligned.add(m.copy(charOffset = found, charLength = needle.length))
                    cursor = (found + needle.length).coerceAtMost(sourceText.length)
                } else {
                    aligned.add(
                        m.copy(
                            charOffset = cursor.coerceAtMost((sourceText.length - 1).coerceAtLeast(0)),
                            charLength = 1
                        )
                    )
                }
            }
            return aligned
        }
    }
}

// --- Section: NeuralTtsEndpointConfig ---

/**
 * Endpoint builders, request headers, SSML framing, and clock-skew token signing
 * for online neural TTS WebSockets and multi-voice HTTP speech fallback.
 */
internal object NeuralTtsEndpointConfig {

    const val SYNTH_TIMEOUT_MS = 8500L
    const val WS_COOLDOWN_MS = 45_000L
    const val CACHE_DIR_NAME = "uh_neural_tts"

    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val ENGINE_FULL_VERSION = "143.0.3650.96"
    private const val SEC_MS_GEC_VERSION = "1-$ENGINE_FULL_VERSION"
    private const val WIN_EPOCH_OFFSET_SEC = 11644473600L

    private val clockSkewSeconds = AtomicLong(0L)
    private val secureRandom = SecureRandom()

    fun buildWebSocketRequest(connId: String): Request {
        val gec = generateSecMsGec()
        val muid = generateMuid()
        val wsUrl = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
            "?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
            "&Sec-MS-GEC=$gec" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION" +
            "&ConnectionId=$connId"

        return Request.Builder()
            .url(wsUrl)
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Cookie", "MUID=$muid;")
            .header("Accept-Encoding", "gzip, deflate, br")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$ENGINE_FULL_VERSION Safari/537.36 Edg/$ENGINE_FULL_VERSION"
            )
            .build()
    }

    fun buildSpeechConfigMessage(ts: String): String =
        "X-Timestamp:$ts\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"true\"},\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"

    fun buildSsmlMessage(reqId: String, ts: String, ssml: String): String =
        "X-RequestId:$reqId\r\n" +
            "Content-Type:application/ssml+xml\r\n" +
            "X-Timestamp:$ts\r\n" +
            "Path:ssml\r\n\r\n" +
            ssml

    fun buildSsml(
        text: String,
        voiceShortName: String,
        ssmlLang: String,
        ratePct: Int
    ): String {
        val rateSign = if (ratePct >= 0) "+${ratePct}%" else "${ratePct}%"
        val escapedText = escapeXml(text)
        val cleanSsmlLang = ssmlLang.ifBlank { "en-US" }
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$cleanSsmlLang'>" +
            "<voice name='$voiceShortName'>" +
            "<prosody pitch='+0Hz' rate='$rateSign' volume='+0%'>$escapedText</prosody>" +
            "</voice></speak>"
    }

    fun buildMultiVoiceHttpUrls(
        httpVoiceId: String?,
        tl: String,
        encodedSegment: String
    ): List<String> {
        val urls = ArrayList<String>(4)
        if (!httpVoiceId.isNullOrBlank()) {
            urls.add("https://api.streamelements.com/kappa/v2/speech?voice=$httpVoiceId&text=$encodedSegment")
        }
        urls.add("https://translate.googleapis.com/translate_tts?ie=UTF-8&client=tw-ob&tl=$tl&q=$encodedSegment")
        urls.add("https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx&tl=$tl&q=$encodedSegment")
        return urls
    }

    fun buildHttpFallbackRequest(url: String): Request {
        val isStreamElements = url.contains("streamelements.com", ignoreCase = true)
        return Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
            )
            .header("Accept", "audio/mpeg, audio/*;q=0.9, */*;q=0.5")
            .apply {
                if (!isStreamElements) {
                    header("Referer", "https://translate.google.com/")
                }
            }
            .build()
    }

    fun isValidAudioBytes(bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.size < 256) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val isId3 = b0 == 'I'.code && b1 == 'D'.code && b2 == '3'.code
        val isMp3Frame = b0 == 0xFF && (b1 and 0xE0) == 0xE0
        val isRiff = b0 == 'R'.code && b1 == 'I'.code && b2 == 'F'.code
        val isOgg = b0 == 'O'.code && b1 == 'g'.code && b2 == 'g'.code
        return isId3 || isMp3Frame || isRiff || isOgg
    }

    fun updateClockSkewFromHeader(dateHeader: String): Boolean {
        return try {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("GMT")
            val serverDate = fmt.parse(dateHeader) ?: return false
            val serverSec = serverDate.time / 1000L
            val localSec = System.currentTimeMillis() / 1000L
            clockSkewSeconds.set(serverSec - localSec)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun utcTimestamp(): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(System.currentTimeMillis() + clockSkewSeconds.get() * 1000L))
    }

    private fun generateMuid(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02X", b))
        }
        return sb.toString()
    }

    private fun generateSecMsGec(): String {
        val nowSec = (System.currentTimeMillis() / 1000L) + clockSkewSeconds.get()
        var ticks = nowSec + WIN_EPOCH_OFFSET_SEC
        ticks -= (ticks % 300L)
        val fileTime = ticks * 10_000_000L
        val raw = "$fileTime$TRUSTED_CLIENT_TOKEN"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.US_ASCII))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02X", b))
        }
        return sb.toString()
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
