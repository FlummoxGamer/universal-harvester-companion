package app.harvester.companion.wallpaper

import app.harvester.companion.UHLog
import app.harvester.companion.core.network.UhHttpClient
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal object WallpaperMediaDownloadHelper {

    private const val THUMB_HEAD_BYTES = 1_572_864L // 1.5 MB faststart MP4 head probe
    private const val MIRROR_COOLDOWN_MS = 45_000L

    private val inFlightCalls = ConcurrentHashMap<String, Call>()
    private val mirrorCooldownUntil = ConcurrentHashMap<String, Long>()

    private val downloadClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(24, TimeUnit.SECONDS)
            .build()
    }

    private val thumbClient: OkHttpClient by lazy {
        UhHttpClient.client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(11, TimeUnit.SECONDS)
            .build()
    }

    fun cancelCall(callKey: String) {
        inFlightCalls.remove(callKey)?.cancel()
    }

    fun hostKey(url: String): String = try {
        URI(url).host?.lowercase().orEmpty()
    } catch (_: Exception) {
        ""
    }

    fun markMirrorCooldown(host: String) {
        if (host.isNotBlank()) {
            mirrorCooldownUntil[host] = System.currentTimeMillis() + MIRROR_COOLDOWN_MS
        }
    }

    fun prioritizedMirrors(url: String): List<String> {
        val candidates = WallpaperCatalog.candidateUrls(url)
        val now = System.currentTimeMillis()
        val healthy = candidates.filter { (mirrorCooldownUntil[hostKey(it)] ?: 0L) <= now }
        val cooling = candidates.filterNot { it in healthy }
        return healthy + cooling
    }

    fun fetchHeadSliceToFile(candidate: String, headFile: File): Boolean {
        val host = hostKey(candidate)
        val req = Request.Builder()
            .url(candidate)
            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            .header("Range", "bytes=0-${THUMB_HEAD_BYTES - 1}")
            .build()
        return try {
            thumbClient.newCall(req).execute().use { resp ->
                if (resp.code == 429 || resp.code in 500..599) {
                    markMirrorCooldown(host)
                    return@use false
                }
                if (!resp.isSuccessful) return@use false
                val body = resp.body ?: return@use false
                headFile.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        var written = 0L
                        while (written < THUMB_HEAD_BYTES) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            val toWrite = minOf(n.toLong(), THUMB_HEAD_BYTES - written).toInt()
                            out.write(buf, 0, toWrite)
                            written += toWrite
                        }
                    }
                }
                headFile.exists() && headFile.length() > 4096L
            }
        } catch (_: Exception) {
            markMirrorCooldown(host)
            false
        }
    }

    fun downloadToFile(
        url: String,
        destFile: File,
        callKey: String? = null,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        for (candidate in prioritizedMirrors(url)) {
            if (downloadSingleUrlToFile(candidate, destFile, callKey, onProgress)) {
                return true
            }
            destFile.delete()
        }
        return false
    }

    private fun downloadSingleUrlToFile(
        url: String,
        destFile: File,
        callKey: String? = null,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean {
        var call: Call? = null
        val host = hostKey(url)
        try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                .build()
            call = downloadClient.newCall(request)
            if (callKey != null) {
                inFlightCalls[callKey] = call
            }
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 429 || response.code in 500..599) {
                        markMirrorCooldown(host)
                    }
                    UHLog.w("wallpaper_warn", "Download HTTP ${response.code} for $url")
                    return false
                }
                val body = response.body ?: return false
                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastReportedPct = -1
                if (totalBytes <= 0L) onProgress?.invoke(-1f)

                destFile.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L && onProgress != null) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastReportedPct && (pct - lastReportedPct >= 2 || pct == 100)) {
                                    lastReportedPct = pct
                                    onProgress(pct / 100f)
                                }
                            }
                        }
                    }
                }
            }
            return destFile.exists() && destFile.length() > 64L
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "downloadToFile failed ($url): ${e.message}")
            return false
        } finally {
            if (callKey != null && call != null) {
                inFlightCalls.remove(callKey, call)
            }
        }
    }
}
