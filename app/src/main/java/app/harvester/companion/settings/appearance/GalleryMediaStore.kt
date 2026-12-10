package app.harvester.companion.settings.appearance

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.util.Locale

internal data class GalleryMediaItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val bucketName: String,
    val isVideo: Boolean,
    val durationMs: Long,
    val dateAddedSec: Long,
)

internal sealed class GalleryFilter {
    data object All : GalleryFilter()
    data object Photos : GalleryFilter()
    data object Videos : GalleryFilter()
    data class Album(val name: String) : GalleryFilter()
}

internal enum class MediaAccessLevel {
    NONE,
    PARTIAL,
    FULL,
}

internal fun requiredMediaPermissions(): Array<String> {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

internal fun checkMediaAccess(context: Context): MediaAccessLevel {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            val hasImages = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES,
            ) == PackageManager.PERMISSION_GRANTED
            val hasVideos = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO,
            ) == PackageManager.PERMISSION_GRANTED
            if (hasImages || hasVideos) {
                MediaAccessLevel.FULL
            } else if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                MediaAccessLevel.PARTIAL
            } else {
                MediaAccessLevel.NONE
            }
        }
        else -> {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) MediaAccessLevel.FULL else MediaAccessLevel.NONE
        }
    }
}

internal fun queryDeviceMedia(context: Context): List<GalleryMediaItem> {
    val result = ArrayList<GalleryMediaItem>(256)
    val collection = MediaStore.Files.getContentUri("external")
    val projection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
        MediaStore.MediaColumns.DURATION,
        MediaStore.MediaColumns.DATE_ADDED,
    )
    val selection =
        "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
    val selectionArgs = arrayOf(
        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
    )
    val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

    try {
        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val bucketCol = cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            val durationCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
            val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)

            val maxItems = 1500
            while (cursor.moveToNext() && result.size < maxItems) {
                val id = cursor.getLong(idCol)
                val mediaType = cursor.getInt(typeCol)
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val baseUri = if (isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val contentUri = ContentUris.withAppendedId(baseUri, id)
                val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                val bucket = if (bucketCol >= 0) {
                    cursor.getString(bucketCol)?.takeIf { it.isNotBlank() } ?: "Other"
                } else {
                    "Other"
                }
                val duration = if (isVideo && durationCol >= 0) cursor.getLong(durationCol).coerceAtLeast(0L) else 0L
                val dateAdded = if (dateCol >= 0) cursor.getLong(dateCol) else 0L

                result.add(
                    GalleryMediaItem(
                        id = id,
                        uri = contentUri,
                        displayName = name,
                        bucketName = bucket,
                        isVideo = isVideo,
                        durationMs = duration,
                        dateAddedSec = dateAdded,
                    ),
                )
            }
        }
    } catch (_: Exception) {
    }
    return result
}

internal fun formatMediaDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}

// --- Section: LocalVideoThumbLoader ---

/**
 * Loads local gallery video thumbnails near-instantly via Android's pre-cached MediaStore
 * thumbnail provider with an in-memory LRU cache and bounded MediaMetadataRetriever fallback.
 */
internal object LocalVideoThumbLoader {
    private const val TARGET_PX = 360

    private val memoryCache = object : android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    private val decodeSemaphore = kotlinx.coroutines.sync.Semaphore(4)

    fun peek(uri: Uri): android.graphics.Bitmap? {
        val bmp = memoryCache.get(uri.toString())
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    suspend fun load(
        context: Context,
        item: GalleryMediaItem,
        signal: android.os.CancellationSignal,
    ): android.graphics.Bitmap? {
        peek(item.uri)?.let { return it }
        val appCtx = context.applicationContext
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            decodeSemaphore.acquire()
            try {
                if (signal.isCanceled) return@withContext null
                peek(item.uri)?.let { return@withContext it }

                val decoded = loadFromMediaStore(appCtx, item, signal)
                    ?: if (!signal.isCanceled) loadFromRetrieverFallback(appCtx, item.uri) else null

                if (signal.isCanceled) {
                    if (decoded != null && !decoded.isRecycled) decoded.recycle()
                    return@withContext null
                }
                if (decoded != null && !decoded.isRecycled) {
                    memoryCache.put(item.uri.toString(), decoded)
                }
                decoded
            } finally {
                decodeSemaphore.release()
            }
        }
    }

    private fun loadFromMediaStore(
        context: Context,
        item: GalleryMediaItem,
        signal: android.os.CancellationSignal,
    ): android.graphics.Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(
                    item.uri,
                    android.util.Size(TARGET_PX, TARGET_PX),
                    signal,
                )
            } else {
                @Suppress("DEPRECATION")
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver,
                    item.id,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null,
                )
            }
        } catch (_: android.os.OperationCanceledException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun loadFromRetrieverFallback(context: Context, uri: Uri): android.graphics.Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    0L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    TARGET_PX,
                    TARGET_PX,
                ) ?: retriever.getFrameAtTime()
            } else {
                retriever.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime()
            } ?: return null
            val largest = maxOf(raw.width, raw.height)
            if (largest <= TARGET_PX) return raw
            val scale = TARGET_PX.toFloat() / largest.toFloat()
            val w = (raw.width * scale).toInt().coerceAtLeast(1)
            val h = (raw.height * scale).toInt().coerceAtLeast(1)
            val scaled = android.graphics.Bitmap.createScaledBitmap(raw, w, h, true)
            if (scaled !== raw) raw.recycle()
            scaled
        } catch (_: Exception) {
            null
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}
