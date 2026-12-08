package app.harvester.companion.update

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Persistent ETag + response disk cache for release API endpoints.
 * Prevents exhausting unauthenticated API rate limits via conditional 304 requests.
 */
internal object UpdateReleaseCache {

    private const val CACHE_DIR = "updates_api_cache"

    fun fetchWithEtag(
        context: Context?,
        client: OkHttpClient,
        cacheKey: String,
        url: String,
    ): String? {
        val dir = context?.applicationContext?.let { File(it.cacheDir, CACHE_DIR).apply { mkdirs() } }
        val etagFile = dir?.let { File(it, "$cacheKey.etag") }
        val bodyFile = dir?.let { File(it, "$cacheKey.json") }

        val savedEtag = etagFile?.takeIf { it.exists() }?.runCatching { readText().trim() }?.getOrNull().orEmpty()
        val cachedBody = bodyFile?.takeIf { it.exists() }?.runCatching { readText() }?.getOrNull()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "UH-Browser-Updater/2.1 (Android)")
        if (savedEtag.isNotBlank() && !cachedBody.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", savedEtag)
        }

        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                when {
                    resp.code == 304 && !cachedBody.isNullOrBlank() -> cachedBody
                    resp.isSuccessful -> {
                        val text = resp.body?.string().orEmpty()
                        if (text.isNotBlank() && bodyFile != null && etagFile != null) {
                            runCatching {
                                bodyFile.writeText(text)
                                val newEtag = resp.header("ETag").orEmpty().trim()
                                if (newEtag.isNotBlank()) etagFile.writeText(newEtag)
                            }
                        }
                        text
                    }
                    else -> cachedBody
                }
            }
        } catch (_: Exception) {
            cachedBody
        }
    }
}
