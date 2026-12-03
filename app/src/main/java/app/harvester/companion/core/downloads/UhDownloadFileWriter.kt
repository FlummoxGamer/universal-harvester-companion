package app.harvester.companion.core.downloads

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.UHLog
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.filewriter.DownloadFileWriter

class UhDownloadFileWriter(private val context: Context) : DownloadFileWriter {

    private data class ExistingMediaEntry(
        val uri: Uri,
        val sizeBytes: Long,
        val isPending: Boolean,
    )

    /**
     * Inspects whether an incomplete/partial file already exists for [download] on disk
     * (either an active MediaStore pending row, an incomplete file smaller than [DownloadState.contentLength],
     * or a `.part` sibling file from this or another browser) and returns its existing byte count so
     * both retries and fresh downloads can continue seamlessly from the partial file.
     */
    fun inspectExistingPartialBytes(
        download: DownloadState,
        shouldUseScopedStorage: Boolean,
    ): Long {
        val fileName = download.fileName ?: return 0L
        val expectedTotal = download.contentLength?.takeIf { it > 0L }

        // Fast-path: Check PartialDownloadScanner for existing segments across target and public folders
        val scanned = PartialDownloadScanner.scan(context, download)
        if (scanned != null && scanned.bytesAvailable > 0L) {
            val targetDir = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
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

        if (download.directoryPath.startsWith("content://")) {
            return try {
                val treeUri = Uri.parse(download.directoryPath)
                val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return 0L
                val candidateNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial")
                for (cName in candidateNames) {
                    val doc = treeDoc.findFile(cName) ?: continue
                    val len = doc.length()
                    if (len > 0L && (expectedTotal == null || len < expectedTotal)) return len
                }
                0L
            } catch (_: Exception) {
                0L
            }
        }

        if (shouldUseScopedStorage) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val fallbackDir = DownloadLocationResolver.defaultPublicDownloadsPath()
            val effectiveDir = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
                fallbackDir
            } else {
                download.directoryPath
            }
            val relativePath = effectiveDir
                .removePrefix("/storage/emulated/0/")
                .trimEnd('/')
                .ifBlank { Environment.DIRECTORY_DOWNLOADS }

            val candidateNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial")
            for (cName in candidateNames) {
                val existing = findExistingMediaEntry(collection, cName, relativePath)
                if (existing != null && existing.sizeBytes > 0L) {
                    if (existing.isPending || (expectedTotal != null && existing.sizeBytes < expectedTotal)) {
                        return existing.sizeBytes
                    }
                }
            }
        }

        val dirPath = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
            DownloadLocationResolver.defaultPublicDownloadsPath()
        } else {
            download.directoryPath
        }
        val dir = File(dirPath)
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
            val wroteSaf = useSafTreeStream(download, append, onUpdateState, block)
            if (wroteSaf) return
            UHLog.w(
                "download_warn",
                "Falling back to default download writer because SAF tree URI could not be opened: ${download.directoryPath}"
            )
        }

        if (shouldUseScopedStorage) {
            useScopedStorageStream(download, append, onUpdateState, block)
        } else {
            useLegacyStorageStream(download, append, onUpdateState, block)
        }
    }

    private fun useSafTreeStream(
        download: DownloadState,
        append: Boolean,
        onUpdateState: (DownloadState) -> Unit,
        block: (OutputStream) -> Unit,
    ): Boolean {
        return try {
            val treeUri = Uri.parse(download.directoryPath)
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri)
            if (treeDoc == null || !treeDoc.canWrite()) {
                UHLog.w("download_warn", "SAF download directory not writable: ${download.directoryPath}")
                return false
            }
            val fileName = download.fileName ?: "download"
            val mimeType = download.contentType ?: "application/octet-stream"
            val existing = treeDoc.findFile(fileName)
            val targetDoc = existing ?: treeDoc.createFile(mimeType, fileName)
            if (targetDoc == null) {
                UHLog.e("download_error", "Failed to create SAF document for $fileName in ${download.directoryPath}")
                return false
            }
            val mode = if (append) "wa" else "wt"
            val out = context.contentResolver.openOutputStream(targetDoc.uri, mode)
                ?: if (!append) context.contentResolver.openOutputStream(targetDoc.uri, "w") else null
            if (out == null) {
                UHLog.e("download_error", "ContentResolver returned null stream for ${targetDoc.uri}")
                return false
            }
            out.use { outStream ->
                block(outStream)
            }
            true
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Failed writing download to SAF tree URI", e)
            false
        }
    }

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
        val fallbackDir = DownloadLocationResolver.defaultPublicDownloadsPath()
        val effectiveDir = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
            fallbackDir
        } else {
            download.directoryPath
        }
        val relativePath = effectiveDir
            .removePrefix("/storage/emulated/0/")
            .trimEnd('/')
            .ifBlank { Environment.DIRECTORY_DOWNLOADS }

        val existing = findExistingMediaEntry(collection, fileName, relativePath)
        val expectedTotal = download.contentLength?.takeIf { it > 0L }
        val isExistingPartial = existing != null && (
            existing.isPending ||
                existing.sizeBytes == 0L ||
                (expectedTotal != null && existing.sizeBytes < expectedTotal)
            )
        var uri: Uri? = null
        var uriNewlyInserted = false
        var effectiveAppend = append

        if (existing != null) {
            when {
                append -> {
                    uri = existing.uri
                }
                // Reuse existing incomplete/pending entry or retry slot in-place so MediaStore never renames to (1) (2)
                isExistingPartial || download.currentBytesCopied > 0L -> {
                    uri = existing.uri
                    effectiveAppend = false
                }
                else -> {
                    cleanupZeroBytePendingEntries(collection, fileName, relativePath)
                }
            }
        }

        if (uri == null) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativePath/")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            uri = resolver.insert(collection, values)
            uriNewlyInserted = uri != null
            effectiveAppend = false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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

        // Only update download.fileName if this was a brand-new download that collided with a COMPLETED file.
        // Never mutate fileName during a retry or resume.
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
            // Retain IS_PENDING = 1 across pause / network wait so MediaStore doesn't rename or corrupt the partial row.
            // Only finalizeCompletedFile() will set IS_PENDING = 0 when the download truly completes!
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Scoped storage download write interrupted for $fileName", e)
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
        if (!shouldUseScopedStorage || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val fileName = download.fileName ?: return
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val fallbackDir = DownloadLocationResolver.defaultPublicDownloadsPath()
        val effectiveDir = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
            fallbackDir
        } else {
            download.directoryPath
        }
        val relativePath = effectiveDir
            .removePrefix("/storage/emulated/0/")
            .trimEnd('/')
            .ifBlank { Environment.DIRECTORY_DOWNLOADS }

        val existing = findExistingMediaEntry(collection, fileName, relativePath)
        if (existing != null) {
            try {
                val done = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                context.contentResolver.update(existing.uri, done, null, null)
                UHLog.i("download", "Finalized completed file in MediaStore: $fileName")
            } catch (e: Exception) {
                UHLog.w("download_warn", "Failed to clear IS_PENDING on completed file: ${e.message}")
            }
        }
    }

    private fun useLegacyStorageStream(
        download: DownloadState,
        append: Boolean,
        @Suppress("UNUSED_PARAMETER") onUpdateState: (DownloadState) -> Unit,
        block: (OutputStream) -> Unit,
    ) {
        val dirPath = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
            DownloadLocationResolver.defaultPublicDownloadsPath()
        } else {
            download.directoryPath
        }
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

    private fun findExistingMediaEntry(
        collection: Uri,
        fileName: String,
        relativePath: String,
    ): ExistingMediaEntry? {
        val relNoSlash = relativePath.trimEnd('/')
        val relWithSlash = "$relNoSlash/"
        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.IS_PENDING,
            )
        } else {
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.SIZE,
            )
        }
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
            "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf(fileName, relNoSlash, relWithSlash)

        queryMediaEntries(collection, projection, selection, selectionArgs)?.let { return it }

        // Fallback to name-only match (including pending rows) in case folder string differed slightly.
        val nameOnlySelection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        return queryMediaEntries(collection, projection, nameOnlySelection, arrayOf(fileName))
    }

    private fun queryMediaEntries(
        collection: Uri,
        projection: Array<String>,
        selection: String,
        selectionArgs: Array<String>,
    ): ExistingMediaEntry? {
        try {
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val queryArgs = Bundle().apply {
                    putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    putString(
                        android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                        "${MediaStore.MediaColumns._ID} DESC"
                    )
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(collection, projection, queryArgs, null)
            } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                // On Android 10 (SDK 29), QUERY_ARG_MATCH_PENDING does not exist.
                // Explicitly include IS_PENDING in the SQL selection to avoid excluding active downloads.
                val qSelection = "($selection) AND (${MediaStore.MediaColumns.IS_PENDING} = 1 OR ${MediaStore.MediaColumns.IS_PENDING} = 0)"
                context.contentResolver.query(
                    collection,
                    projection,
                    qSelection,
                    selectionArgs,
                    "${MediaStore.MediaColumns._ID} DESC"
                )
            } else {
                context.contentResolver.query(
                    collection,
                    projection,
                    selection,
                    selectionArgs,
                    "${MediaStore.MediaColumns._ID} DESC"
                )
            }
            cursor?.use { c ->
                val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val pendingIdx = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                // Prefer any matching pending row first so partial transfers always resume into the pending slot.
                var fallbackEntry: ExistingMediaEntry? = null
                while (c.moveToNext()) {
                    val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                    val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                    val isPending = if (pendingIdx >= 0) c.getInt(pendingIdx) == 1 else false
                    val entry = ExistingMediaEntry(
                        uri = Uri.withAppendedPath(collection, id.toString()),
                        sizeBytes = size,
                        isPending = isPending,
                    )
                    if (isPending) return entry
                    if (fallbackEntry == null) fallbackEntry = entry
                }
                return fallbackEntry
            }
        } catch (_: Exception) {}
        return null
    }

    private fun cleanupZeroBytePendingEntries(
        collection: Uri,
        fileName: String,
        relativePath: String,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val relNoSlash = relativePath.trimEnd('/')
        val relWithSlash = "$relNoSlash/"
        try {
            val queryArgs = Bundle().apply {
                putString(
                    android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 1 AND " +
                        "${MediaStore.MediaColumns.SIZE} = 0 AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
                )
                putStringArray(
                    android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    arrayOf(fileName, relNoSlash, relWithSlash)
                )
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                queryArgs,
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    context.contentResolver.delete(Uri.withAppendedPath(collection, id.toString()), null, null)
                }
            }
        } catch (_: Exception) {}
    }
}
