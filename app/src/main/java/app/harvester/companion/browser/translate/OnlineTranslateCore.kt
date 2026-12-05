package app.harvester.companion.browser.translate

import app.harvester.companion.core.network.UhHttpClient
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Shared transport configuration, LRU translation cache, and language code normalization
 * for [OnlineTranslateClient].
 */
internal object OnlineTranslateCore {

    const val MAX_CACHE_ENTRIES = 8000
    const val MAX_CONCURRENT_CHUNKS = 2
    const val CHUNK_HARD_TIMEOUT_MS = 10_000L

    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
    const val EDGE_DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36 Edg/136.0.0.0"

    val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaTypeOrNull()

    val httpClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(3500, TimeUnit.MILLISECONDS)
            .readTimeout(7000, TimeUnit.MILLISECONDS)
            .writeTimeout(3500, TimeUnit.MILLISECONDS)
            .callTimeout(8500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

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

    fun encodeParam(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
}
