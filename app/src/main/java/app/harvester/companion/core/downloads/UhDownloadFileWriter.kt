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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.feature.downloads.filewriter.DownloadFileWriter

class UhDownloadFileWriter(private val context: Context) : DownloadFileWriter {

    data class ExistingDiskFile(
        val fileName: String,
        val sizeBytes: Long,
        val uri: Uri? = null,
        val file: File? = null,
    )

    data class CommitResult(
        val finalFileName: String,
        val contentUri: Uri? = null,
        val absolutePath: String? = null,
    )

    private data class ExistingMediaEntry(
        val uri: Uri,
        val sizeBytes: Long,
        val isPending: Boolean,
    )

    fun stagingDirectory(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "uh_staging").apply { if (!exists()) mkdirs() }
    }

    fun stagingFileFor(downloadId: String): File {
        val safeId = sanitizeId(downloadId)
        return File(stagingDirectory(), "$safeId.uhpart")
    }

    fun partFileFor(downloadId: String, partIndex: Int): File {
        val safeId = sanitizeId(downloadId)
        return File(stagingDirectory(), "$safeId.part$partIndex")
    }

    fun deleteStagingFiles(downloadId: String) {
        try {
            val safeId = sanitizeId(downloadId)
            val dir = stagingDirectory()
            dir.listFiles()?.forEach { f ->
                if (f.name == "$safeId.uhpart" || f.name.startsWith("$safeId.part")) {
                    f.delete()
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Checks whether a partial file with the exact same name already exists in the target
     * folder so a fresh download can safely continue from its existing byte offset.
     */
    fun probeExistingFileOnDisk(directoryPath: String, fileName: String): ExistingDiskFile? {
        if (fileName.isBlank()) return null
        if (directoryPath.startsWith("content://")) {
            return try {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(directoryPath)) ?: return null
                val existing = tree.findFile(fileName) ?: return null
                val size = existing.length()
                if (size > 0L) {
                    ExistingDiskFile(fileName = fileName, sizeBytes = size, uri = existing.uri)
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }

        val effectiveDir = directoryPath.ifBlank { DownloadLocationResolver.defaultPublicDownloadsPath() }
        val directFile = File(effectiveDir, fileName)
        if (directFile.exists() && directFile.isFile && directFile.canRead() && directFile.length() > 0L) {
            return ExistingDiskFile(fileName = fileName, sizeBytes = directFile.length(), file = directFile)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val relativePath = toRelativeDownloadsPath(effectiveDir)
            val entry = findExistingMediaEntry(collection, fileName, relativePath)
            if (entry != null && entry.sizeBytes > 0L) {
                return ExistingDiskFile(fileName = fileName, sizeBytes = entry.sizeBytes, uri = entry.uri)
            }
        }
        return null
    }

    /**
     * Copies an existing partial file from disk into our staging `.uhpart` file so Range
     * continuation works reliably even when Android Scoped Storage restricts cross-app writes.
     */
    fun seedStagingFromExisting(existing: ExistingDiskFile, stagingFile: File): Long {
        return try {
            val input: InputStream? = when {
                existing.file != null && existing.file.canRead() -> FileInputStream(existing.file)
                existing.uri != null -> context.contentResolver.openInputStream(existing.uri)
                else -> null
            }
            if (input == null) return 0L
            stagingFile.parentFile?.mkdirs()
            var copied = 0L
            input.use { src ->
                FileOutputStream(stagingFile, false).use { dst ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = src.read(buf)
                        if (read <= 0) break
                        dst.write(buf, 0, read)
                        copied += read
                    }
                    dst.flush()
                }
            }
            copied
        } catch (e: Exception) {
            UHLog.w("download_warn", "Could not seed staging from existing partial file: ${e.message}")
            try { stagingFile.delete() } catch (_: Exception) {}
            0L
        }
    }

    /**
     * Atomically commits a verified complete staging file to the user's target destination
     * (SAF tree, Android 10+ MediaStore Downloads, or direct filesystem).
     */
    fun commitStagingToDestination(
        download: DownloadState,
        stagingFile: File,
        replaceExistingSameName: Boolean,
    ): CommitResult {
        val requestedName = (download.fileName ?: "download").trim().ifBlank { "download" }
        val mimeType = download.contentType?.ifBlank { null } ?: "application/octet-stream"

        if (download.directoryPath.startsWith("content://")) {
            commitToSafTree(download.directoryPath, requestedName, mimeType, stagingFile, replaceExistingSameName)?.let {
                return it
            }
            UHLog.w("download_warn", "SAF commit failed; falling back to default Downloads folder for $requestedName")
        }

        val effectiveDir = if (download.directoryPath.startsWith("content://") || download.directoryPath.isBlank()) {
            DownloadLocationResolver.defaultPublicDownloadsPath()
        } else {
            download.directoryPath
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            commitToMediaStore(effectiveDir, requestedName, mimeType, stagingFile, replaceExistingSameName)
        } else {
            commitToLegacyDir(effectiveDir, requestedName, stagingFile, replaceExistingSameName)
        }
    }

    private fun commitToSafTree(
        treeUriStr: String,
        requestedName: String,
        mimeType: String,
        stagingFile: File,
        replaceExistingSameName: Boolean,
    ): CommitResult? {
        return try {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr)) ?: return null
            if (!tree.canWrite()) return null

            val targetDoc: DocumentFile? = if (replaceExistingSameName) {
                val existing = tree.findFile(requestedName)
                existing?.delete()
                tree.createFile(mimeType, requestedName)
            } else {
                val uniqueName = allocateUniqueSafName(tree, requestedName)
                tree.createFile(mimeType, uniqueName)
            }
            if (targetDoc == null) return null

            val out = context.contentResolver.openOutputStream(targetDoc.uri, "wt")
                ?: context.contentResolver.openOutputStream(targetDoc.uri, "w")
                ?: return null
            FileInputStream(stagingFile).use { src ->
                out.use { dst -> copyStream(src, dst) }
            }
            CommitResult(
                finalFileName = targetDoc.name?.ifBlank { null } ?: requestedName,
                contentUri = targetDoc.uri,
            )
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Failed committing SAF download $requestedName", e)
            null
        }
    }

    private fun commitToMediaStore(
        effectiveDir: String,
        requestedName: String,
        mimeType: String,
        stagingFile: File,
        replaceExistingSameName: Boolean,
    ): CommitResult {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = toRelativeDownloadsPath(effectiveDir)

        cleanupZeroBytePendingEntries(collection, requestedName, relativePath)

        var targetUri: Uri? = null
        var finalName = requestedName

        if (replaceExistingSameName) {
            val existing = findExistingMediaEntry(collection, requestedName, relativePath)
            if (existing != null) {
                // Try deleting or overwriting the app-owned existing partial entry in place.
                val deleted = try {
                    resolver.delete(existing.uri, null, null) > 0
                } catch (_: Exception) {
                    false
                }
                if (!deleted) {
                    // Existing partial belonged to another app; allocate a clean non-colliding file.
                    finalName = allocateUniqueMediaName(collection, requestedName, relativePath)
                }
            }
        } else {
            finalName = allocateUniqueMediaName(collection, requestedName, relativePath)
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$relativePath/")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        targetUri = resolver.insert(collection, values)
            ?: throw IllegalStateException("MediaStore failed to allocate entry for $finalName")

        try {
            val out = resolver.openOutputStream(targetUri, "w")
                ?: throw IllegalStateException("MediaStore returned null output stream for $targetUri")
            FileInputStream(stagingFile).use { src ->
                out.use { dst -> copyStream(src, dst) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(targetUri, done, null, null)
            }
            val resolvedName = try {
                resolver.query(targetUri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            } catch (_: Exception) {
                null
            } ?: finalName

            return CommitResult(
                finalFileName = resolvedName,
                contentUri = targetUri,
                absolutePath = File(effectiveDir, resolvedName).absolutePath,
            )
        } catch (e: Exception) {
            try { resolver.delete(targetUri, null, null) } catch (_: Exception) {}
            throw e
        }
    }

    private fun commitToLegacyDir(
        effectiveDir: String,
        requestedName: String,
        stagingFile: File,
        replaceExistingSameName: Boolean,
    ): CommitResult {
        val dir = File(effectiveDir)
        if (!dir.exists()) dir.mkdirs()

        val destFile = if (replaceExistingSameName) {
            File(dir, requestedName).also { if (it.exists()) it.delete() }
        } else {
            allocateUniqueLegacyFile(dir, requestedName)
        }

        if (!stagingFile.renameTo(destFile)) {
            FileInputStream(stagingFile).use { src ->
                FileOutputStream(destFile, false).use { dst -> copyStream(src, dst) }
            }
        }
        return CommitResult(
            finalFileName = destFile.name,
            absolutePath = destFile.absolutePath,
        )
    }

    private fun allocateUniqueSafName(tree: DocumentFile, requestedName: String): String {
        if (tree.findFile(requestedName) == null) return requestedName
        val (stem, ext) = splitNameAndExtension(requestedName)
        for (i in 1..999) {
            val candidate = "$stem ($i)$ext"
            if (tree.findFile(candidate) == null) return candidate
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    private fun allocateUniqueMediaName(collection: Uri, requestedName: String, relativePath: String): String {
        if (findExistingMediaEntry(collection, requestedName, relativePath) == null) return requestedName
        val (stem, ext) = splitNameAndExtension(requestedName)
        for (i in 1..999) {
            val candidate = "$stem ($i)$ext"
            if (findExistingMediaEntry(collection, candidate, relativePath) == null) return candidate
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    private fun allocateUniqueLegacyFile(dir: File, requestedName: String): File {
        val initial = File(dir, requestedName)
        if (!initial.exists()) return initial
        val (stem, ext) = splitNameAndExtension(requestedName)
        for (i in 1..999) {
            val candidate = File(dir, "$stem ($i)$ext")
            if (!candidate.exists()) return candidate
        }
        return File(dir, "${stem}_${System.currentTimeMillis()}$ext")
    }

    private fun splitNameAndExtension(fileName: String): Pair<String, String> {
        val dot = fileName.lastIndexOf('.')
        return if (dot > 0 && dot < fileName.length - 1) {
            fileName.substring(0, dot) to fileName.substring(dot)
        } else {
            fileName to ""
        }
    }

    private fun sanitizeId(id: String): String =
        id.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80).ifBlank { "dl" }

    private fun toRelativeDownloadsPath(effectiveDir: String): String =
        effectiveDir
            .removePrefix("/storage/emulated/0/")
            .trimEnd('/')
            .ifBlank { Environment.DIRECTORY_DOWNLOADS }

    private fun copyStream(src: InputStream, dst: OutputStream) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = src.read(buf)
            if (n <= 0) break
            dst.write(buf, 0, n)
        }
        dst.flush()
    }

    // Legacy DownloadFileWriter contract preserved for superclass compatibility.
    override fun useFileStream(
        download: DownloadState,
        append: Boolean,
        shouldUseScopedStorage: Boolean,
        onUpdateState: (DownloadState) -> Unit,
        block: (OutputStream) -> Unit,
    ) {
        val staging = stagingFileFor(download.id)
        staging.parentFile?.mkdirs()
        FileOutputStream(staging, append).use { out ->
            block(out)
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
        return queryMediaEntries(collection, projection, selection, selectionArgs)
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
