package app.harvester.companion.browser.translate

import app.harvester.companion.core.network.UhHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Shared transport configuration, LRU translation cache, circuit breaker, language code
 * normalization, script/Latin inference, and hedged request utility for [OnlineTranslateClient].
 */
internal object OnlineTranslateCore {

    const val MAX_CACHE_ENTRIES = 8000
    const val MAX_CONCURRENT_CHUNKS = 4
    const val MAX_FALLBACK_CONCURRENCY = 4
    const val CIRCUIT_BREAKER_COOLDOWN_MS = 10_000L
    const val HEDGED_STAGGER_MS = 260L
    const val CHUNK_HARD_TIMEOUT_MS = 12_000L

    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
    const val EDGE_DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36 Edg/136.0.0.0"

    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

    val ANCHOR_REGEX = Regex(
        "(?:\\[+|【+|⟦)\\s*UH\\s*(\\d+)\\s*(?:\\]+|】+|⟧)",
        RegexOption.IGNORE_CASE
    )
    val MOBILE_RESULT_REGEX = Regex(
        "<div[^>]*class=[\"'][^\"']*result-container[^\"']*[\"'][^>]*>([\\s\\S]*?)</div>",
        RegexOption.IGNORE_CASE
    )

    val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(3200, TimeUnit.MILLISECONDS)
            .readTimeout(6500, TimeUnit.MILLISECONDS)
            .writeTimeout(3200, TimeUnit.MILLISECONDS)
            .callTimeout(9000, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val endpointCooldownUntil = ConcurrentHashMap<String, Long>()
    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<String, String>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun getCached(providerId: String, sl: String, tl: String, text: String): String? =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] ?: cache["any|$sl|$tl|$text"]
        }

    fun putCached(providerId: String, sl: String, tl: String, text: String, value: String) =
        synchronized(cacheLock) {
            cache["$providerId|$sl|$tl|$text"] = value
            cache["any|$sl|$tl|$text"] = value
        }

    fun isEndpointAvailable(key: String): Boolean {
        val until = endpointCooldownUntil[key] ?: return true
        if (System.currentTimeMillis() >= until) {
            endpointCooldownUntil.remove(key)
            return true
        }
        return false
    }

    fun tripCircuitBreaker(key: String, cooldownMs: Long = CIRCUIT_BREAKER_COOLDOWN_MS) {
        endpointCooldownUntil[key] = System.currentTimeMillis() + cooldownMs
    }

    fun normalizeApiCode(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> "auto"
            "zh-hans", "zh-cn", "zh" -> "zh-CN"
            "zh-hant", "zh-tw", "zh-hk" -> "zh-TW"
            "he", "iw" -> "iw"
            "fil", "tl" -> "tl"
            "nb", "no" -> "no"
            "in", "id" -> "id"
            else -> c.substringBefore("_")
        }
    }

    fun normalizeDisplayCode(returnedCode: String?): String? {
        val c = returnedCode?.trim()?.lowercase(Locale.ROOT)?.ifBlank { null } ?: return null
        return when (c) {
            "zh-cn", "zh-hans" -> "zh-Hans"
            "zh-tw", "zh-hant" -> "zh-Hant"
            "iw" -> "he"
            else -> c
        }
    }

    fun toMicrosoftLang(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return when (c) {
            "", "auto" -> ""
            "zh-hans", "zh-cn", "zh" -> "zh-Hans"
            "zh-hant", "zh-tw", "zh-hk" -> "zh-Hant"
            "iw", "he" -> "he"
            "tl", "fil" -> "fil"
            "no", "nb" -> "nb"
            "in", "id" -> "id"
            else -> c.substringBefore("_")
        }
    }

    fun toMyMemoryLang(code: String): String {
        return when (code.lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "tl" -> "fil"
            else -> code
        }
    }

    fun inferScriptSourceLang(text: String, targetLang: String): String {
        for (ch in text) {
            when (ch.code) {
                in 0x0900..0x097F -> return "hi"
                in 0xAC00..0xD7AF, in 0x1100..0x11FF -> return "ko"
                in 0x3040..0x30FF -> return "ja"
                in 0x4E00..0x9FFF -> return "zh-CN"
                in 0x0600..0x06FF -> return "ar"
                in 0x0400..0x04FF -> return "ru"
                in 0x0590..0x05FF -> return "he"
                in 0x0E00..0x0E7F -> return "th"
                in 0x0370..0x03FF -> return "el"
                in 0x0B80..0x0BFF -> return "ta"
                in 0x0980..0x09FF -> return "bn"
                in 0x0C00..0x0C7F -> return "te"
                in 0x0A80..0x0AFF -> return "gu"
                in 0x0C80..0x0CFF -> return "kn"
                in 0x0D00..0x0D7F -> return "ml"
            }
        }
        val lower = " ${text.lowercase(Locale.ROOT)} "
        return when {
            lower.contains(" der ") || lower.contains(" die ") || lower.contains(" und ") || lower.contains(" nicht ") || text.any { it in "äöüßÄÖÜ" } -> "de"
            lower.contains(" les ") || lower.contains(" des ") || lower.contains(" est ") || lower.contains(" une ") || lower.contains(" dans ") -> "fr"
            lower.contains(" los ") || lower.contains(" las ") || lower.contains(" una ") || lower.contains(" para ") || text.any { it in "ñ¿¡" } -> "es"
            lower.contains(" não ") || lower.contains(" uma ") || lower.contains(" com ") || text.any { it in "ãõç" } -> "pt"
            lower.contains(" della ") || lower.contains(" sono ") || lower.contains(" nella ") || lower.contains(" anche ") -> "it"
            lower.contains(" het ") || lower.contains(" een ") || lower.contains(" van ") || lower.contains(" niet ") -> "nl"
            text.any { it in "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ" } -> "pl"
            text.any { it in "ğışĞİŞ" } -> "tr"
            text.any { it in "ăâđêôơưĂÂĐÊÔƠƯ" } -> "vi"
            !targetLang.equals("en", ignoreCase = true) -> "en"
            else -> "es"
        }
    }

    fun unescapeBasicHtml(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)

    suspend fun hedgedPair(
        primary: suspend () -> Triple<String?, String?, String?>,
        secondary: suspend () -> Triple<String?, String?, String?>,
    ): Triple<String?, String?, String?> = coroutineScope {
        val resultChannel = Channel<Pair<Int, Triple<String?, String?, String?>>>(2)
        val wakeBackup = CompletableDeferred<Unit>()

        val primaryJob = launch(Dispatchers.IO) {
            val res = primary()
            if (res.first == null) wakeBackup.complete(Unit)
            resultChannel.trySend(0 to res)
        }
        val backupJob = launch(Dispatchers.IO) {
            withTimeoutOrNull(HEDGED_STAGGER_MS) { wakeBackup.await() }
            resultChannel.trySend(1 to secondary())
        }

        var lastError: String? = null
        try {
            repeat(2) {
                val (_, res) = resultChannel.receive()
                if (res.first != null) {
                    primaryJob.cancel()
                    backupJob.cancel()
                    return@coroutineScope res
                }
                if (res.third != null) lastError = res.third
            }
        } catch (_: CancellationException) {
            primaryJob.cancel()
            backupJob.cancel()
        }
        Triple(null, null, lastError)
    }
}
