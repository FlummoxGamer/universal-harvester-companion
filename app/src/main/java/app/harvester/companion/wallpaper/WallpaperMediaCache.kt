package app.harvester.companion.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import app.harvester.companion.UHLog
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Single-flight remote wallpaper cache coordinating disk cache, reactive progress,
 * motion thumbnail extraction, and promotion into saved wallpaper storage.
 */
object WallpaperMediaCache {

    private const val CACHE_DIR_NAME = "wallpaper_remote_cache"
    private const val THUMB_DIR_NAME = "wallpaper_thumbs"
    private const val MAX_CACHE_BYTES = 140L * 1024L * 1024L // 140 MB cap for preview video cache
    private const val STALE_CACHE_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L // 7-day stale eviction
    private const val VIDEO_DOWNLOAD_TIMEOUT_MS = 28_000L
    private const val THUMB_EXTRACT_TIMEOUT_MS = 12_000L

    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val inFlightThumbs = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val thumbSemaphore = Semaphore(4)

    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()

    private val _cachedVideoTick = MutableStateFlow(0)
    val cachedVideoTick: StateFlow<Int> = _cachedVideoTick.asStateFlow()

    private fun cacheDir(ctx: Context): File {
        val dir = File(ctx.applicationContext.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun thumbDir(ctx: Context): File {
        val dir = File(ctx.applicationContext.filesDir, THUMB_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun urlHash(url: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(WallpaperCatalog.canonicalSourceKey(url).toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun getCachedVideoFile(ctx: Context, url: String): File? {
        val file = File(cacheDir(ctx), "vid_${urlHash(url)}.mp4")
        return if (file.exists() && file.length() > 1024L) file else null
    }

    fun getCachedMotionThumb(ctx: Context, url: String): File? {
        val file = File(thumbDir(ctx), "mthumb_${urlHash(url)}.webp")
        return if (file.exists() && file.length() > 256L) file else null
    }

    @OptIn(ExperimentalCoilApi::class)
    fun hasCoilCachedImage(ctx: Context, resolvedUrl: String): Boolean {
        return try {
            val diskCache = ctx.applicationContext.imageLoader.diskCache ?: return false
            val snapshot = diskCache.openSnapshot(resolvedUrl) ?: return false
            snapshot.use { snap ->
                val src = snap.data.toFile()
                src.exists() && src.length() > 128L
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isRemoteAssetCached(ctx: Context, rawUrl: String, isVideo: Boolean): Boolean {
        val resolvedUrl = WallpaperCatalog.fullResolutionUrl(ctx, rawUrl)
        return if (isVideo) {
            getCachedVideoFile(ctx, rawUrl) != null || getCachedVideoFile(ctx, resolvedUrl) != null
        } else {
            hasCoilCachedImage(ctx, resolvedUrl) || hasCoilCachedImage(ctx, rawUrl)
        }
    }

    suspend fun getOrExtractMotionThumb(ctx: Context, url: String): File? = withContext(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        getCachedMotionThumb(appCtx, url)?.let { return@withContext it }

        val hash = urlHash(url)
        val existing = inFlightThumbs[hash]
        if (existing != null) {
            return@withContext withTimeoutOrNull(THUMB_EXTRACT_TIMEOUT_MS) { existing.await() }
        }

        val deferred = CompletableDeferred<File?>()
        val raced = inFlightThumbs.putIfAbsent(hash, deferred)
        if (raced != null) {
            return@withContext withTimeoutOrNull(THUMB_EXTRACT_TIMEOUT_MS) { raced.await() }
        }

        try {
            val result = thumbSemaphore.withPermit {
                withTimeoutOrNull(THUMB_EXTRACT_TIMEOUT_MS) {
                    val dest = File(thumbDir(appCtx), "mthumb_$hash.webp")
                    val cachedVideo = getCachedVideoFile(appCtx, url)
                    val bitmap = if (cachedVideo != null) {
                        extractScaledVideoFrameFromFile(cachedVideo.absolutePath, 500L)
                    } else {
                        extractScaledVideoFrameViaBoundedHttp(appCtx, url, hash, 500L)
                    }

                    if (bitmap != null) {
                        try {
                            val tmp = File(dest.parentFile, "${dest.name}.tmp")
                            tmp.outputStream().use { out ->
                                bitmap.compress(WallpaperMediaProcessor.webpPosterFormat(), 88, out)
                            }
                            if (tmp.exists() && tmp.length() > 256L) {
                                if (dest.exists()) dest.delete()
                                if (!tmp.renameTo(dest)) {
                                    tmp.copyTo(dest, overwrite = true)
                                    tmp.delete()
                                }
                                dest
                            } else {
                                tmp.delete()
                                null
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    } else null
                }
            }

            deferred.complete(result)
            result
        } catch (ce: CancellationException) {
            deferred.complete(null)
            throw ce
        } catch (e: Exception) {
            UHLog.w("wallpaper_warn", "Motion thumb extraction failed: ${e.message}")
            deferred.complete(null)
            null
        } finally {
            inFlightThumbs.remove(hash, deferred)
        }
    }

    private fun extractScaledVideoFrameFromFile(path: String, timeMs: Long): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(path)
            extractFrameScaled(retriever, timeMs)
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private suspend fun extractScaledVideoFrameViaBoundedHttp(
        ctx: Context,
        url: String,
        hash: String,
        timeMs: Long,
    ): Bitmap? {
        val orderedMirrors = WallpaperMediaDownloadHelper.prioritizedMirrors(url)

        // Primary path: random-access HTTP-Range MediaDataSource reads only MP4 atoms + 1 keyframe (~60-180 KB),
        // working even when the moov atom sits at the end of the file without downloading the whole video.
        for (candidate in orderedMirrors) {
            val retriever = MediaMetadataRetriever()
            val dataSource = WallpaperMediaDownloadHelper.createRangeMediaDataSource(candidate)
            try {
                retriever.setDataSource(dataSource)
                val bmp = extractFrameScaled(retriever, timeMs)
                if (bmp != null) return bmp
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Fall through to next mirror or compact head probe
            } finally {
                try { retriever.release() } catch (_: Exception) {}
                try { dataSource.close() } catch (_: Exception) {}
            }
        }

        // Fallback path: compact 512 KB head-slice probe for servers/codecs that dislike chunked MediaDataSource.
        // Never silently download the full multi-MB video just for a grid thumbnail.
        val headFile = File(cacheDir(ctx), "mhead_${hash}_${System.currentTimeMillis()}.tmp")
        try {
            for (candidate in orderedMirrors) {
                val fetched = WallpaperMediaDownloadHelper.fetchHeadSliceToFile(candidate, headFile)
                if (fetched) {
                    val bmp = extractScaledVideoFrameFromFile(headFile.absolutePath, timeMs)
                    if (bmp != null) return bmp
                }
                headFile.delete()
            }
        } finally {
            headFile.delete()
        }
        return null
    }

    private fun extractFrameScaled(retriever: MediaMetadataRetriever, timeMs: Long): Bitmap? {
        val maxSide = 480
        val raw = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)
                ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, maxSide, maxSide)
                ?: retriever.getFrameAtTime()
        } else {
            retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime()
        } ?: return null
        val largest = maxOf(raw.width, raw.height)
        if (largest <= maxSide) return raw
        val scale = maxSide.toFloat() / largest.toFloat()
        val w = (raw.width * scale).roundToInt().coerceAtLeast(1)
        val h = (raw.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    fun prefetchVideoAsync(ctx: Context, url: String) {
        val appCtx = ctx.applicationContext
        if (getCachedVideoFile(appCtx, url) != null) return
        val key = "vid_${urlHash(url)}"
        if (inFlight.containsKey(key)) return
        cacheScope.launch {
            getOrDownloadVideo(appCtx, url)
        }
    }

    fun cancelInFlightVideo(url: String) {
        val hash = urlHash(url)
        val key = "vid_$hash"
        WallpaperMediaDownloadHelper.cancelCall(key)
        inFlight.remove(key)?.complete(null)
        clearProgress(hash)
    }

    suspend fun getOrDownloadVideo(ctx: Context, url: String): File? = withContext(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        getCachedVideoFile(appCtx, url)?.let { existing ->
            existing.setLastModified(System.currentTimeMillis())
            return@withContext existing
        }

        val hash = urlHash(url)
        val key = "vid_$hash"
        val existingDeferred = inFlight[key]
        if (existingDeferred != null) {
            val joined = withTimeoutOrNull(VIDEO_DOWNLOAD_TIMEOUT_MS) { existingDeferred.await() }
            if (joined != null) return@withContext joined
            if (!existingDeferred.isCompleted) {
                UHLog.w("wallpaper_warn", "In-flight video prefetch timed out; resetting for clean retry.")
                cancelInFlightVideo(url)
            } else {
                return@withContext null
            }
        }

        val deferred = CompletableDeferred<File?>()
        val raced = inFlight.putIfAbsent(key, deferred)
        if (raced != null) {
            return@withContext withTimeoutOrNull(VIDEO_DOWNLOAD_TIMEOUT_MS) { raced.await() }
        }

        setProgress(hash, -1f)
        try {
            val dest = File(cacheDir(appCtx), "$key.mp4")
            val part = File(cacheDir(appCtx), "$key.mp4.part")
            val ok = withTimeoutOrNull(VIDEO_DOWNLOAD_TIMEOUT_MS) {
                downloadToFile(url, part, callKey = key) { frac ->
                    setProgress(hash, frac)
                }
            } == true
            if (!ok && inFlight[key] === deferred) {
                WallpaperMediaDownloadHelper.cancelCall(key)
            }
            val result = if (ok && part.exists() && part.length() > 1024L) {
                if (dest.exists()) dest.delete()
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                trimCacheIfNeeded(appCtx)
                _cachedVideoTick.update { it + 1 }
                if (getCachedMotionThumb(appCtx, url) == null) {
                    cacheScope.launch { getOrExtractMotionThumb(appCtx, url) }
                }
                dest
            } else {
                part.delete()
                null
            }
            deferred.complete(result)
            result
        } catch (ce: CancellationException) {
            if (inFlight[key] === deferred) {
                WallpaperMediaDownloadHelper.cancelCall(key)
            }
            deferred.complete(null)
            throw ce
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "Remote video cache failed: ${e.message}")
            if (inFlight[key] === deferred) {
                WallpaperMediaDownloadHelper.cancelCall(key)
            }
            deferred.complete(null)
            null
        } finally {
            clearProgress(hash)
            if (inFlight[key] === deferred) {
                WallpaperMediaDownloadHelper.cancelCall(key)
            }
            inFlight.remove(key, deferred)
        }
    }

    private fun setProgress(hash: String, value: Float) {
        _downloadProgress.update { current ->
            if (current[hash] == value) current else current + (hash to value)
        }
    }

    private fun clearProgress(hash: String) {
        _downloadProgress.update { current ->
            if (hash !in current) current else current - hash
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun tryExportCoilCachedImage(ctx: Context, url: String, destFile: File): Boolean {
        return try {
            val diskCache = ctx.applicationContext.imageLoader.diskCache ?: return false
            val snapshot = diskCache.openSnapshot(url) ?: return false
            snapshot.use { snap ->
                val src = snap.data.toFile()
                if (src.exists() && src.length() > 128L) {
                    src.copyTo(destFile, overwrite = true)
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun downloadToFile(
        url: String,
        destFile: File,
        callKey: String? = null,
        onProgress: ((Float) -> Unit)? = null,
    ): Boolean = WallpaperMediaDownloadHelper.downloadToFile(url, destFile, callKey, onProgress)

    fun deleteCachedVideo(ctx: Context, url: String) {
        try {
            val hash = urlHash(url)
            File(cacheDir(ctx), "vid_$hash.mp4").takeIf { it.exists() }?.delete()
            File(cacheDir(ctx), "vid_$hash.mp4.part").takeIf { it.exists() }?.delete()
        } catch (_: Exception) {}
    }

    fun evictStaleCache(ctx: Context, maxAgeMs: Long = STALE_CACHE_MAX_AGE_MS) {
        try {
            val cutoff = System.currentTimeMillis() - maxAgeMs
            val dir = cacheDir(ctx)
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val isTemp = file.name.endsWith(".part") || file.name.endsWith(".tmp")
                val ageThreshold = if (isTemp) System.currentTimeMillis() - 2L * 60L * 60L * 1000L else cutoff
                if (file.lastModified() < ageThreshold) {
                    file.delete()
                }
            }
            trimCacheIfNeeded(ctx)
            sweepOrphanedTempFiles(ctx)
        } catch (_: Exception) {}
    }

    fun sweepOrphanedTempFiles(ctx: Context) {
        try {
            val tempCutoff = System.currentTimeMillis() - 2L * 60L * 60L * 1000L
            ctx.applicationContext.cacheDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val name = file.name
                val isOrphanTemp = (name.startsWith("wp_dl_") && name.endsWith(".tmp")) ||
                    (name.startsWith("mhead_") && name.endsWith(".tmp")) ||
                    (name.startsWith("wp_trim_") && name.endsWith(".mp4"))
                if (isOrphanTemp && file.lastModified() < tempCutoff) {
                    file.delete()
                }
            }
        } catch (_: Exception) {}
    }

    private fun trimCacheIfNeeded(ctx: Context) {
        try {
            val files = cacheDir(ctx).listFiles { f -> f.isFile && !f.name.endsWith(".part") } ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_CACHE_BYTES) return
            files.sortedBy { it.lastModified() }.forEach { file ->
                if (total <= MAX_CACHE_BYTES * 8 / 10) return@forEach
                val size = file.length()
                if (file.delete()) total -= size
            }
        } catch (_: Exception) {}
    }

    fun clearCache(ctx: Context) {
        try {
            cacheDir(ctx).listFiles()?.forEach { it.delete() }
        } catch (_: Exception) {}
    }
}
