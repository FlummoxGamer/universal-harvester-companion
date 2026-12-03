package app.harvester.companion.browser.reader

import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

/**
 * Endpoint builders, request headers, SSML framing, and clock-skew token signing
 * for online neural TTS and HTTP speech fallback.
 */
internal object NeuralTtsEndpointConfig {

    const val SYNTH_TIMEOUT_MS = 8500L
    const val WS_COOLDOWN_MS = 45_000L
    const val CACHE_DIR_NAME = "uh_neural_tts"

    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
    private const val CHROMIUM_MAJOR_VERSION = "143"
    private const val SEC_MS_GEC_VERSION = "1-$CHROMIUM_FULL_VERSION"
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
            .header("Accept-Language", "en-US,en;q=0.9")
            .header(
                "Sec-CH-UA",
                "\"Microsoft Edge\";v=\"$CHROMIUM_MAJOR_VERSION\", \"Chromium\";v=\"$CHROMIUM_MAJOR_VERSION\", \"Not_A Brand\";v=\"24\""
            )
            .header("Sec-CH-UA-Mobile", "?0")
            .header("Sec-CH-UA-Platform", "\"Windows\"")
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "websocket")
            .header("Sec-Fetch-Site", "none")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$CHROMIUM_FULL_VERSION Safari/537.36 Edg/$CHROMIUM_FULL_VERSION"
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
