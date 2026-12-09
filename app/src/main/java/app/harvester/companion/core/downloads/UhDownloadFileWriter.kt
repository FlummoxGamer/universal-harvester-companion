package app.harvester.companion.core.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.filewriter.DownloadFileWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

class UhDownloadFileWriter(private val context: Context) : DownloadFileWriter {

    // Tracks active MediaStore pending URIs per download ID so Android 10 (SDK 29)
    // always reopens and finalizes the exact same row across pause/network-drop/resume.
    private val activeMediaUris = ConcurrentHashMap<String, Uri>()

    fun clearTrackedUri(downloadId: String) {
        activeMediaUris.remove(downloadId)
    }

    /**
     * Deletes any existing partial/pending target for [download] when the user chooses
     * "Start Over (From 0%)" so the transfer starts cleanly from byte 0.
     */
    fun deleteExistingPartial(
        download: DownloadState,
        shouldUseScopedStorage: Boolean,
    ) {
        val fileName = download.fileName ?: return
        val tracked = activeMediaUris.remove(download.id)
        if (tracked != null) {
            runCatching { context.contentResolver.delete(tracked, null, null) }
        }

        if (download.directoryPath.startsWith("content://")) {
            UhDownloadMediaStoreHelper.deleteSafPartialFiles(context, download.directoryPath, fileName)
            return
        }

        if (shouldUseScopedStorage && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = UhDownloadMediaStoreHelper.resolveRelativePath(download.directoryPath)
            val expectedTotal = download.contentLength?.takeIf { it > 0L }
            val names = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial")
            for (cName in names) {
                val existing = UhDownloadMediaStoreHelper.findExistingMediaEntry(
                    context, collection, cName, relativePath
                ) ?: continue
                val actualSize = maxOf(
                    existing.sizeBytes,
                    UhDownloadMediaStoreHelper.getUriByteSize(context, existing.uri)
                )
                if (existing.isPending || (expectedTotal != null && actualSize < expectedTotal) || cName != fileName) {
                    runCatching { context.contentResolver.delete(existing.uri, null, null) }
                }
            }
        }

        val dir = File(UhDownloadMediaStoreHelper.resolveDirPath(download.directoryPath))
        val expectedTotal = download.contentLength?.takeIf { it > 0L }
        val extNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial", "$fileName.tmp")
        for (eName in extNames) {
            val f = File(dir, eName)
            if (f.exists() && f.isFile) {
                if (eName != fileName || expectedTotal == null || f.length() < expectedTotal) {
                    runCatching { f.delete() }
                }
            }
        }
    }

    /**
     * Inspects whether an incomplete/partial file already exists for [download] on disk
     * and returns its existing byte count so resumes continue seamlessly from the exact offset.
     */
    fun inspectExistingPartialBytes(
        download: DownloadState,
        shouldUseScopedStorage: Boolean,
        adoptExternalPartials: Boolean = false,
    ): Long {
        val fileName = download.fileName ?: return 0L
        val expectedTotal = download.contentLength?.takeIf { it > 0L }

        // Check tracked pending MediaStore row first (accurate on Android 10 before SIZE flushes)
        activeMediaUris[download.id]?.let { trackedUri ->
            val trackedSize = UhDownloadMediaStoreHelper.getUriByteSize(context, trackedUri)
            if (trackedSize > 0L && (expectedTotal == null || trackedSize < expectedTotal)) {
                return trackedSize
            }
        }

        if (adoptExternalPartials) {
            val scanned = PartialDownloadScanner.scan(context, download)
            if (scanned != null && scanned.bytesAvailable > 0L) {
                val targetDir = if (download.directoryPath.isBlank()) {
                    DownloadLocationResolver.resolveTargetDirectory(context)
                } else {
                    download.directoryPath
                }
                val adoptedBytes = PartialDownloadScanner.adoptAndTransfer(
                    context = context,
                    candidate = scanned,
                    targetDirectory = targetDir,
                    targetFileName = fileName,
                )
                if (adoptedBytes > 0L) {
                    return adoptedBytes
                }
            }
        }

        if (download.directoryPath.startsWith("content://")) {
            return UhDownloadMediaStoreHelper.inspectSafPartialBytes(
                context, download.directoryPath, fileName, expectedTotal
            )
        }

        if (shouldUseScopedStorage && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = UhDownloadMediaStoreHelper.resolveRelativePath(download.directoryPath)
            val candidateNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial")
            for (cName in candidateNames) {
                val existing = UhDownloadMediaStoreHelper.findExistingMediaEntry(
                    context, collection, cName, relativePath
                ) ?: continue
                val actualSize = maxOf(
                    existing.sizeBytes,
                    UhDownloadMediaStoreHelper.getUriByteSize(context, existing.uri)
                )
                if (actualSize > 0L) {
                    if (existing.isPending || (expectedTotal != null && actualSize < expectedTotal)) {
                        activeMediaUris[download.id] = existing.uri
                        return actualSize
                    }
                }
            }
        }

        val dir = File(UhDownloadMediaStoreHelper.resolveDirPath(download.directoryPath))
        val extNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial", "$fileName.tmp")
        for (eName in extNames) {
            val f = File(dir, eName)
            if (f.exists() && f.length() > 0L && (expectedTotal == null || f.length() < expectedTotal)) {
                return f.length()
            }
        }
        return 0L
    }

    override fun useFileStream(
        download: DownloadState,
        append: Boolean,
        shouldUseScopedStorage: Boolean,
        onUpdateState: (DownloadState) -> Unit,
        block: (OutputStream) -> Unit,
    ) {
        if (download.directoryPath.startsWith("content://")) {
            val wroteSaf = UhDownloadMediaStoreHelper.useSafTreeStream(context, download, append, block)
            if (wroteSaf) return
            UHLog.w(
                "download_warn",
                "Falling back to default download writer because SAF tree URI could not be opened: ${download.directoryPath}"
            )
        }

        if (shouldUseScopedStorage && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            useScopedStorageStream(download, append, onUpdateState, block)
        } else {
            useLegacyStorageStream(download, append, block)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun useScopedStorageStream(
        download: DownloadState,
        append: Boolean,
        onUpdateState: (DownloadState) -> Unit,
        block: (OutputStream) -> Unit,
    ) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val mimeType = download.contentType ?: "application/octet-stream"
        val fileName = download.fileName ?: "download"
        val relativePath = UhDownloadMediaStoreHelper.resolveRelativePath(download.directoryPath)

        var uri: Uri? = null
        var uriNewlyInserted = false
        var effectiveAppend = append
        val existing = UhDownloadMediaStoreHelper.findExistingMediaEntry(context, collection, fileName, relativePath)
        val expectedTotal = download.contentLength?.takeIf { it > 0L }
        val existingSize = existing?.let {
            maxOf(it.sizeBytes, UhDownloadMediaStoreHelper.getUriByteSize(context, it.uri))
        } ?: 0L
        val isExistingPartial = existing != null && (
            existing.isPending ||
                existingSize == 0L ||
                (expectedTotal != null && existingSize < expectedTotal)
            )

        // Reuse tracked MediaStore pending URI first so Android 10 never creates duplicate rows
        val trackedUri = activeMediaUris[download.id]
        if (trackedUri != null && UhDownloadMediaStoreHelper.isUriWritable(context, trackedUri)) {
            uri = trackedUri
        } else if (existing != null) {
            when {
                append -> uri = existing.uri
                isExistingPartial || download.currentBytesCopied > 0L -> {
                    uri = existing.uri
                    effectiveAppend = false
                }
                else -> {
                    UhDownloadMediaStoreHelper.cleanupZeroBytePendingEntries(
                        context, collection, fileName, relativePath
                    )
                }
            }
        }

        if (uri == null) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativePath/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = resolver.insert(collection, values)
            uriNewlyInserted = uri != null
            effectiveAppend = false
        } else {
            try {
                val pendingValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                resolver.update(uri, pendingValues, null, null)
            } catch (_: Exception) {}
        }

        if (uri == null) {
            UHLog.e("download_error", "Failed to open MediaStore entry for $fileName")
            return
        }
        activeMediaUris[download.id] = uri

        // Only update download.fileName if a brand-new download collided with an already completed file
        if (uriNewlyInserted && !append && download.currentBytesCopied == 0L && existing != null && !isExistingPartial) {
            try {
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val actualName = c.getString(0)
                        if (!actualName.isNullOrBlank() && actualName != download.fileName) {
                            onUpdateState(download.copy(fileName = actualName))
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        try {
            val mode = if (effectiveAppend) "wa" else "rwt"
            val stream = try {
                resolver.openOutputStream(uri, mode)
            } catch (_: Exception) {
                resolver.openOutputStream(uri, if (effectiveAppend) "wa" else "w")
            }
            if (stream == null) {
                UHLog.e("download_error", "Failed to open MediaStore output stream for $uri")
                return
            }
            stream.use { outStream ->
                block(outStream)
            }
            // Keep IS_PENDING = 1 across pause / network wait; finalizeCompletedFile() clears it on completion.
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            // Propagate stream/network interruption cleanly to worker without flooding download_error logs
            throw io
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Scoped storage download write failed for $fileName", e)
            throw e
        }
    }

    /**
     * Finalizes the MediaStore file row once the download status has reached COMPLETED,
     * publishing it cleanly to the system by flipping IS_PENDING to 0.
     */
    fun finalizeCompletedFile(
        download: DownloadState,
        shouldUseScopedStorage: Boolean,
    ) {
        val trackedUri = activeMediaUris.remove(download.id)
        if (!shouldUseScopedStorage || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val fileName = download.fileName ?: return

        val targetUri = trackedUri ?: run {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = UhDownloadMediaStoreHelper.resolveRelativePath(download.directoryPath)
            UhDownloadMediaStoreHelper.findExistingMediaEntry(
                context, collection, fileName, relativePath
            )?.uri
        }

        if (targetUri != null) {
            try {
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(targetUri, done, null, null)
            } catch (e: Exception) {
                UHLog.w("download_warn", "Failed to clear IS_PENDING on completed file: ${e.message}")
            }
        }
    }

    private fun useLegacyStorageStream(
        download: DownloadState,
        append: Boolean,
        block: (OutputStream) -> Unit,
    ) {
        val dirPath = UhDownloadMediaStoreHelper.resolveDirPath(download.directoryPath)
        val directory = File(dirPath)
        if (!directory.exists() && !directory.mkdirs()) {
            UHLog.e("download_error", "Failed to create download directory: $dirPath")
        }

        val fileName = download.fileName ?: "download"
        val file = File(directory, fileName)
        val partFile = File(directory, "$fileName.part")
        if (append && !file.exists() && partFile.exists()) {
            partFile.renameTo(file)
        }
        FileOutputStream(file, append).use { outStream ->
            block(outStream)
        }
    }
}
