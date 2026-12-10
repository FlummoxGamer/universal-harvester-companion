package app.harvester.companion.wallpaper

import android.content.Context
import android.net.Uri
import app.harvester.companion.UHLog
import app.harvester.companion.WallpaperStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Handles wallpaper disk storage, lossless local/remote media imports, content-hash
 * deduplication, video poster generation, recents ordering, and storage budget eviction.
 */
internal object WallpaperStorageManager {

    private const val MAX_NON_ACTIVE_STORAGE_BYTES = 600L * 1024L * 1024L

    fun getWallpaperDir(ctx: Context): File {
        val dir = File(ctx.getExternalFilesDir(null)?.parentFile ?: ctx.filesDir, "wallpapers")
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) {
            try { nomedia.createNewFile() } catch (_: Exception) {}
        }
        return dir
    }

    fun posterFileFor(videoPath: String): File = File("${videoPath}.poster.webp")

    fun isVideoFileOrUrl(value: String): Boolean {
        val lower = value.lowercase().substringBefore('?')
        return lower.endsWith(".mp4") ||
            lower.endsWith(".webm") ||
            lower.endsWith(".mkv") ||
            lower.endsWith(".mov") ||
            lower.endsWith(".m4v") ||
            lower.endsWith(".3gp") ||
            lower.endsWith(".avi") ||
            File(value).name.startsWith("motion_")
    }

    fun saveWallpaper(ctx: Context, uri: Uri): String? {
        return try {
            val destFile = WallpaperMediaProcessor.importLocalImageLossless(ctx, uri, getWallpaperDir(ctx))
                ?: return null
            val canonical = dedupeWallpapers(ctx, destFile, "wall_")
            WallpaperPrefsCodec.prependToRecentOrder(ctx, canonical.name)
            cleanOldWallpapers(ctx)
            canonical.absolutePath
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "saveWallpaper failed: ${e.message}")
            null
        }
    }

    fun saveLocalVideo(
        ctx: Context,
        uri: Uri,
        startSec: Float?,
        durationSec: Float?,
        loopMode: WallpaperLoopMode = WallpaperLoopMode.STANDARD,
        onProgress: ((Float) -> Unit)?,
        onStageChanged: ((String) -> Unit)?,
        cancelToken: WallpaperMediaProcessor.TrimCancellationToken?,
        onClipBoundsUpdated: (String, VideoClipBounds?) -> Unit,
    ): String? {
        return try {
            val isTrimmed: Boolean
            val destFile: File
            val fineClipBounds: VideoClipBounds?

            if (startSec != null && durationSec != null && durationSec >= 0.5f) {
                isTrimmed = true
                val sMs = (startSec * 1000f).toLong().coerceAtLeast(0L)
                val eMs = ((startSec + durationSec) * 1000f).toLong().coerceAtLeast(sMs + 500L)
                val trimmed = WallpaperMediaProcessor.importLocalVideoTrimmedLossless(
                    ctx = ctx,
                    uri = uri,
                    destDir = getWallpaperDir(ctx),
                    startMs = sMs,
                    endMs = eMs,
                    loopMode = loopMode,
                    onProgress = onProgress,
                    onStageChanged = onStageChanged,
                    cancelToken = cancelToken,
                ) ?: return null
                destFile = trimmed.file
                fineClipBounds = trimmed.fineClipBounds
            } else {
                isTrimmed = false
                onStageChanged?.invoke("Copying original video…")
                destFile = WallpaperMediaProcessor.importLocalVideoVerbatim(
                    ctx = ctx,
                    uri = uri,
                    destDir = getWallpaperDir(ctx),
                    onProgress = onProgress,
                    cancelToken = cancelToken,
                ) ?: return null
                fineClipBounds = null
            }

            if (cancelToken?.isCancelled == true) {
                destFile.delete()
                return null
            }

            onStageChanged?.invoke("Finalizing preview…")
            onProgress?.invoke(0.96f)
            val canonical = dedupeWallpapers(ctx, destFile, "motion_")
            onClipBoundsUpdated(canonical.absolutePath, fineClipBounds)
            ensureVideoPoster(
                videoPath = canonical.absolutePath,
                timeMs = fineClipBounds?.startMs ?: 0L,
                forceRegenerate = isTrimmed,
            )
            WallpaperPrefsCodec.prependToRecentOrder(ctx, canonical.name)
            cleanOldWallpapers(ctx)
            onProgress?.invoke(1f)
            canonical.absolutePath
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "saveLocalVideo failed: ${e.message}")
            null
        }
    }

    suspend fun downloadAndPrepareWallpaper(
        ctx: Context,
        rawUrl: String,
        onStageChanged: ((isDownloading: Boolean) -> Unit)? = null,
    ): String? = withContext(Dispatchers.IO) {
        try {
            val resolvedUrl = WallpaperCatalog.fullResolutionUrl(ctx, rawUrl)
            val hash = WallpaperMediaCache.urlHash(rawUrl)
            val dir = getWallpaperDir(ctx)

            findExistingByHash(dir, hash)?.let { existing ->
                onStageChanged?.invoke(false)
                existing.setLastModified(System.currentTimeMillis())
                WallpaperPrefsCodec.prependToRecentOrder(ctx, existing.name)
                if (isVideoFileOrUrl(existing.absolutePath)) {
                    ensureVideoPoster(existing.absolutePath)
                }
                return@withContext existing.absolutePath
            }

            val expectVideo = isVideoFileOrUrl(rawUrl)
            if (expectVideo) {
                val alreadyCached = WallpaperMediaCache.getCachedVideoFile(ctx, resolvedUrl) != null
                onStageChanged?.invoke(!alreadyCached)
                val cachedVideo = WallpaperMediaCache.getOrDownloadVideo(ctx, resolvedUrl)
                    ?: return@withContext null
                onStageChanged?.invoke(false)
                val finalVideo = WallpaperMediaProcessor.finalizeRemoteVideoVerbatim(
                    srcFile = cachedVideo,
                    destDir = dir,
                    hash = hash,
                    url = resolvedUrl,
                )
                if (finalVideo != null) {
                    // Remove duplicate temporary preview copy now that the video lives in filesDir/wallpapers.
                    WallpaperMediaCache.deleteCachedVideo(ctx, resolvedUrl)
                    ensureVideoPoster(finalVideo.absolutePath)
                    WallpaperPrefsCodec.prependToRecentOrder(ctx, finalVideo.name)
                    cleanOldWallpapers(ctx)
                    return@withContext finalVideo.absolutePath
                }
                return@withContext null
            }

            val tmpImage = File(ctx.cacheDir, "wp_dl_${hash}_${System.currentTimeMillis()}.tmp")
            val promotedFromCache = WallpaperMediaCache.tryExportCoilCachedImage(ctx, resolvedUrl, tmpImage)
            val ready = if (promotedFromCache) {
                onStageChanged?.invoke(false)
                true
            } else {
                onStageChanged?.invoke(true)
                val ok = WallpaperMediaCache.downloadToFile(resolvedUrl, tmpImage)
                onStageChanged?.invoke(false)
                ok
            }

            if (!ready || !tmpImage.exists() || tmpImage.length() < 64L) {
                tmpImage.delete()
                return@withContext null
            }

            if (WallpaperMediaProcessor.hasVideoMagicBytes(tmpImage)) {
                val finalVideo = WallpaperMediaProcessor.finalizeRemoteVideoVerbatim(
                    srcFile = tmpImage,
                    destDir = dir,
                    hash = hash,
                    url = resolvedUrl,
                )
                tmpImage.delete()
                if (finalVideo != null) {
                    ensureVideoPoster(finalVideo.absolutePath)
                    WallpaperPrefsCodec.prependToRecentOrder(ctx, finalVideo.name)
                    cleanOldWallpapers(ctx)
                    return@withContext finalVideo.absolutePath
                }
                return@withContext null
            }

            val finalImg = WallpaperMediaProcessor.finalizeRemoteImageLossless(
                srcFile = tmpImage,
                destDir = dir,
                hash = hash,
                url = resolvedUrl,
            )
            tmpImage.delete()
            if (finalImg != null) {
                WallpaperPrefsCodec.prependToRecentOrder(ctx, finalImg.name)
                cleanOldWallpapers(ctx)
                finalImg.absolutePath
            } else {
                null
            }
        } catch (e: Exception) {
            UHLog.e("wallpaper_error", "downloadAndPrepareWallpaper failed: ${e.message}")
            null
        }
    }

    fun hasSavedRemoteWallpaper(ctx: Context, rawUrl: String): Boolean {
        val hash = WallpaperMediaCache.urlHash(rawUrl)
        return findExistingByHash(getWallpaperDir(ctx), hash) != null
    }

    fun findExistingByHash(dir: File, hash: String): File? {
        return dir.listFiles { f ->
            f.isFile &&
                (f.name.startsWith("motion_$hash.") || f.name.startsWith("wall_$hash.")) &&
                !f.name.endsWith(".poster.webp") &&
                f.length() > 128L
        }?.firstOrNull()
    }

    fun ensureVideoPoster(videoPath: String, timeMs: Long = 0L, forceRegenerate: Boolean = false) {
        val poster = posterFileFor(videoPath)
        if (!forceRegenerate && poster.exists() && poster.length() > 256L) return
        val thumb = WallpaperMediaProcessor.generateVideoPosterBitmap(videoPath, timeMs) ?: return
        try {
            poster.outputStream().use { out ->
                thumb.compress(WallpaperMediaProcessor.webpPosterFormat(), 95, out)
            }
        } catch (_: Exception) {
        } finally {
            thumb.recycle()
        }
    }

    fun getRecent(ctx: Context): List<String> {
        val dir = getWallpaperDir(ctx)
        val files = dir.listFiles { file ->
            file.isFile &&
                (file.name.startsWith("wall_") || file.name.startsWith("motion_")) &&
                !file.name.endsWith(".poster.webp")
        }?.toList() ?: return emptyList()

        return orderWallpaperFiles(ctx, files)
            .map { it.absolutePath }
            .take(WallpaperStore.MAX_RECENT_ITEMS)
    }

    private fun dedupeWallpapers(ctx: Context, newest: File, prefix: String): File {
        val hash = getFastContentFingerprint(newest)
        if (hash.isEmpty()) return newest
        val duplicate = getWallpaperDir(ctx).listFiles { f ->
            f.isFile &&
                f.name.startsWith(prefix) &&
                !f.name.endsWith(".poster.webp") &&
                f.absolutePath != newest.absolutePath
        }?.firstOrNull { existing ->
            getFastContentFingerprint(existing) == hash
        }

        if (duplicate != null) {
            duplicate.setLastModified(System.currentTimeMillis())
            newest.delete()
            posterFileFor(newest.absolutePath).delete()
            return duplicate
        }
        return newest
    }

    private fun getFastContentFingerprint(file: File): String {
        return try {
            if (!file.exists() || file.length() == 0L) return ""
            val len = file.length()
            val md = MessageDigest.getInstance("MD5")
            md.update(len.toString().toByteArray())
            RandomAccessFile(file, "r").use { raf ->
                val chunk = ByteArray(4096)
                val headRead = raf.read(chunk)
                if (headRead > 0) md.update(chunk, 0, headRead)
                if (len > 8192L) {
                    raf.seek(len / 2L)
                    val midRead = raf.read(chunk)
                    if (midRead > 0) md.update(chunk, 0, midRead)
                    raf.seek((len - 4096L).coerceAtLeast(0L))
                    val tailRead = raf.read(chunk)
                    if (tailRead > 0) md.update(chunk, 0, tailRead)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) {
            ""
        }
    }

    private fun cleanOldWallpapers(ctx: Context) {
        val dir = getWallpaperDir(ctx)
        val currentPath = WallpaperStore.getCurrentWallpaper(ctx)
        val files = dir.listFiles { f ->
            f.isFile &&
                (f.name.startsWith("wall_") || f.name.startsWith("motion_")) &&
                !f.name.endsWith(".poster.webp")
        } ?: return

        val ordered = orderWallpaperFiles(ctx, files.toList())
        val nonActiveTailFirst = ordered.reversed().filter { it.absolutePath != currentPath }.toMutableList()

        var currentCount = files.size
        val iter = nonActiveTailFirst.iterator()
        while (currentCount > WallpaperStore.MAX_RECENT_ITEMS && iter.hasNext()) {
            val victim = iter.next()
            victim.delete()
            posterFileFor(victim.absolutePath).delete()
            WallpaperStore.setVideoClipBounds(ctx, victim.absolutePath, null)
            WallpaperPrefsCodec.removeFromRecentOrder(ctx, victim.name)
            iter.remove()
            currentCount--
        }

        var nonActiveBytes = nonActiveTailFirst.sumOf { it.length() }
        val sizeIter = nonActiveTailFirst.iterator()
        while (nonActiveBytes > MAX_NON_ACTIVE_STORAGE_BYTES && sizeIter.hasNext()) {
            val victim = sizeIter.next()
            val size = victim.length()
            victim.delete()
            posterFileFor(victim.absolutePath).delete()
            WallpaperStore.setVideoClipBounds(ctx, victim.absolutePath, null)
            WallpaperPrefsCodec.removeFromRecentOrder(ctx, victim.name)
            nonActiveBytes -= size
            sizeIter.remove()
        }

        dir.listFiles { f -> f.isFile && f.name.endsWith(".poster.webp") }?.forEach { poster ->
            val parentVideo = File(poster.absolutePath.removeSuffix(".poster.webp"))
            if (!parentVideo.exists()) poster.delete()
        }
    }

    private fun orderWallpaperFiles(ctx: Context, files: List<File>): List<File> {
        val savedOrder = WallpaperPrefsCodec.readSavedOrder(ctx)
        if (savedOrder.isEmpty()) {
            return files.sortedByDescending { it.lastModified() }
        }
        val orderRank = savedOrder.withIndex().associate { (index, name) -> name to index }
        val (tracked, untracked) = files.partition { orderRank.containsKey(it.name) }
        val sortedUntracked = untracked.sortedByDescending { it.lastModified() }
        val sortedTracked = tracked.sortedBy { orderRank[it.name] ?: Int.MAX_VALUE }
        return sortedUntracked + sortedTracked
    }
}
