package app.harvester.companion.wallpaper

import android.media.MediaDataSource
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

    private const val THUMB_HEAD_BYTES = 524_288L // 512 KB fallback faststart MP4 head probe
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
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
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

    fun createRangeMediaDataSource(candidateUrl: String): MediaDataSource {
        return HttpRangeMediaDataSource(
            url = candidateUrl,
            client = thumbClient,
            onMirrorRateLimited = { markMirrorCooldown(hostKey(candidateUrl)) },
        )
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

// --- Section: HttpRangeMediaDataSource ---

/**
 * Random-access HTTP-Range [MediaDataSource] backed by OkHttp with an aligned 64 KB block LRU cache
 * and a strict 1 MB total transfer budget so [android.media.MediaMetadataRetriever] reads only
 * MP4 container atoms + the first sync keyframe regardless of whether `moov` is at head or tail.
 */
private class HttpRangeMediaDataSource(
    private val url: String,
    private val client: OkHttpClient,
    private val onMirrorRateLimited: () -> Unit,
) : MediaDataSource() {

    private companion object {
        const val BLOCK_SIZE = 65_536 // 64 KB aligned blocks
        const val MAX_CACHED_BLOCKS = 8
        const val MAX_TOTAL_FETCHED_BYTES = 1_048_576L // 1 MB hard budget per thumbnail probe
    }

    private val lock = Any()
    private val blockCache = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean {
            return size > MAX_CACHED_BLOCKS
        }
    }

    @Volatile
    private var totalLength: Long = -1L

    @Volatile
    private var closed: Boolean = false

    @Volatile
    private var activeCall: Call? = null

    private var totalFetchedBytes: Long = 0L

    override fun getSize(): Long {
        if (closed) return -1L
        if (totalLength >= 0L) return totalLength
        synchronized(lock) {
            if (totalLength >= 0L) return totalLength
            // Prime block 0 and extract total file length from Content-Range in a single round trip
            fetchBlockLocked(0L)
            if (totalLength < 0L) {
                probeLengthViaHeadLocked()
            }
            return totalLength
        }
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (closed || size <= 0 || position < 0L) return 0
        val fileLen = getSize()
        if (fileLen <= 0L || position >= fileLen) return -1

        val clampedSize = minOf(size.toLong(), fileLen - position).toInt()
        if (clampedSize <= 0) return -1

        var copied = 0
        while (copied < clampedSize && !closed) {
            val curPos = position + copied
            val blockIndex = curPos / BLOCK_SIZE
            val blockStart = blockIndex * BLOCK_SIZE
            val offsetInBlock = (curPos - blockStart).toInt()

            val block = synchronized(lock) {
                blockCache[blockIndex] ?: fetchBlockLocked(blockIndex)
            } ?: return if (copied > 0) copied else -1

            if (offsetInBlock >= block.size) {
                return if (copied > 0) copied else -1
            }

            val toCopy = minOf(clampedSize - copied, block.size - offsetInBlock)
            System.arraycopy(block, offsetInBlock, buffer, offset + copied, toCopy)
            copied += toCopy
        }
        return if (copied > 0) copied else -1
    }

    override fun close() {
        closed = true
        activeCall?.cancel()
        activeCall = null
        synchronized(lock) {
            blockCache.clear()
        }
    }

    private fun fetchBlockLocked(blockIndex: Long): ByteArray? {
        if (closed || totalFetchedBytes >= MAX_TOTAL_FETCHED_BYTES) return null
        val start = blockIndex * BLOCK_SIZE
        val end = if (totalLength > 0L) {
            minOf(start + BLOCK_SIZE - 1L, totalLength - 1L)
        } else {
            start + BLOCK_SIZE - 1L
        }
        if (end < start) return null

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            .header("Range", "bytes=$start-$end")
            .build()

        val call = client.newCall(req)
        activeCall = call
        return try {
            call.execute().use { resp ->
                if (resp.code == 429 || resp.code in 500..599) {
                    onMirrorRateLimited()
                    return@use null
                }
                if (resp.code != 206 && resp.code != 200) return@use null

                if (totalLength < 0L) {
                    val parsedTotal = parseContentRangeTotal(resp.header("Content-Range"))
                    if (parsedTotal > 0L) {
                        totalLength = parsedTotal
                    } else if (resp.code == 200) {
                        val cl = resp.body?.contentLength() ?: -1L
                        if (cl > 0L) totalLength = cl
                    }
                }

                // If server ignored Range (HTTP 200) on a non-zero block, abort rather than downloading full file
                if (resp.code == 200 && blockIndex > 0L) return@use null

                val body = resp.body ?: return@use null
                val maxRead = (end - start + 1L).coerceAtMost(BLOCK_SIZE.toLong()).toInt()
                val bytes = readExactUpTo(body.byteStream(), maxRead)
                if (bytes.isEmpty()) return@use null
                totalFetchedBytes += bytes.size.toLong()
                blockCache[blockIndex] = bytes
                bytes
            }
        } catch (_: Exception) {
            null
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun probeLengthViaHeadLocked() {
        if (closed) return
        val req = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
            .build()
        val call = client.newCall(req)
        activeCall = call
        try {
            call.execute().use { resp ->
                if (resp.isSuccessful) {
                    val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    if (cl > 0L) totalLength = cl
                }
            }
        } catch (_: Exception) {
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    private fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= header.length) return -1L
        return header.substring(slash + 1).trim().toLongOrNull() ?: -1L
    }

    private fun readExactUpTo(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16_384))
        val buf = ByteArray(8_192)
        var remaining = maxBytes
        while (remaining > 0 && !closed) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }
}
