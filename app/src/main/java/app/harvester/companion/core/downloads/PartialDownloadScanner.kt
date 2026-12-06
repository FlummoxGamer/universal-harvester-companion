package app.harvester.companion.core.downloads

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.UHLog
import mozilla.components.browser.state.state.content.DownloadState
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Partial and cross-browser download scanner.
 * Scans configured target folders, standard system Downloads, and MediaStore
 * for unfinished download segments (.part, .crdownload, .partial, .tmp, or pending files)
 * and adopts them into the chosen download destination before resuming.
 */
object PartialDownloadScanner {

    private val PARTIAL_EXTENSIONS = listOf(
        ".part",        // Standard partial segments
        ".crdownload",  // Alternate browser partial segments
        ".partial",     // Generic download managers
        ".tmp",         // Temporary download segments
    )

    data class PartialCandidate(
        val sourceFile: File? = null,
        val mediaUri: Uri? = null,
        val safDocument: DocumentFile? = null,
        val fileName: String,
        val baseFileName: String,
        val bytesAvailable: Long,
        val sourceDirectory: String,
        val isDifferentLocation: Boolean,
    )

    /**
     * Inspects whether an existing partial file exists for [download] across
     * the target folder, the system public Downloads directory (even when target is SAF),
     * and MediaStore pending rows.
     */
    fun scan(context: Context, download: DownloadState): PartialCandidate? {
        val targetName = download.fileName?.trim().orEmpty().ifBlank { return null }
        val targetDir = download.directoryPath.ifBlank {
            DownloadLocationResolver.resolveTargetDirectory(context)
        }
        val expectedLength = download.contentLength?.takeIf { it > 0L }

        // 1. Check target directory first (exact match, .part, .crdownload, etc.)
        findInTargetLocation(context, targetDir, targetName, expectedLength)?.let {
            return it
        }

        // 2. Check system public Downloads folder even when targetDir is a custom SAF folder
        val publicDir = DownloadLocationResolver.defaultPublicDownloadsPath()
        if (!targetDir.equals(publicDir, ignoreCase = true)) {
            findInDirectory(File(publicDir), targetName, targetDir, expectedLength)?.let {
                return it
            }
        }

        // 3. Check MediaStore for pending rows (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            findInMediaStore(context, targetName, targetDir, expectedLength)?.let {
                return it
            }
        }

        return null
    }

    private fun buildCandidateNames(baseName: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>(16)
        // Explicit partial suffixes first (unambiguously partial even when expectedLength is unknown)
        PARTIAL_EXTENSIONS.forEach { ext -> out.add("$baseName$ext" to true) }
        // Exact filename match (partial if IS_PENDING or len < expectedLength)
        out.add(baseName to false)

        // Also match numbered sibling partials like "video (1).mp4.part" or "video (1).mp4"
        val dot = baseName.lastIndexOf('.')
        val stem = if (dot > 0) baseName.substring(0, dot) else baseName
        val extSuffix = if (dot > 0) baseName.substring(dot) else ""
        for (idx in 1..5) {
            val numbered = "$stem ($idx)$extSuffix"
            PARTIAL_EXTENSIONS.forEach { pExt -> out.add("$numbered$pExt" to true) }
            out.add(numbered to false)
        }
        return out
    }

    private fun isEligiblePartial(
        lengthBytes: Long,
        expectedLength: Long?,
        hasPartialExtension: Boolean,
        isPendingRow: Boolean = false,
    ): Boolean {
        if (lengthBytes <= 0L) return false
        if (expectedLength != null) {
            return lengthBytes < expectedLength
        }
        // Without a known Content-Length, only match explicit partial extensions or pending rows
        return hasPartialExtension || isPendingRow
    }

    private fun findInTargetLocation(
        context: Context,
        targetDir: String,
        baseName: String,
        expectedLength: Long?,
    ): PartialCandidate? {
        if (targetDir.startsWith("content://")) {
            try {
                val treeUri = Uri.parse(targetDir)
                val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
                for ((name, isPartialExt) in buildCandidateNames(baseName)) {
                    val doc = treeDoc.findFile(name) ?: continue
                    val len = doc.length()
                    if (isEligiblePartial(len, expectedLength, isPartialExt)) {
                        return PartialCandidate(
                            safDocument = doc,
                            fileName = name,
                            baseFileName = baseName,
                            bytesAvailable = len,
                            sourceDirectory = targetDir,
                            isDifferentLocation = false,
                        )
                    }
                }
            } catch (e: Exception) {
                UHLog.w("download_scan", "Error inspecting SAF tree for partial files: ${e.message}")
            }
            return null
        }

        val dir = File(targetDir)
        return findInDirectory(dir, baseName, targetDir, expectedLength)
    }

    private fun findInDirectory(
        dir: File,
        baseName: String,
        targetDir: String,
        expectedLength: Long?,
    ): PartialCandidate? {
        if (!dir.exists() || !dir.isDirectory) return null

        for ((name, isPartialExt) in buildCandidateNames(baseName)) {
            val file = File(dir, name)
            if (file.exists() && file.isFile) {
                val len = file.length()
                if (isEligiblePartial(len, expectedLength, isPartialExt)) {
                    val isDifferent = targetDir.startsWith("content://") ||
                        !dir.absolutePath.equals(File(targetDir).absolutePath, ignoreCase = true) ||
                        !name.equals(baseName, ignoreCase = true)
                    return PartialCandidate(
                        sourceFile = file,
                        fileName = name,
                        baseFileName = baseName,
                        bytesAvailable = len,
                        sourceDirectory = dir.absolutePath,
                        isDifferentLocation = isDifferent,
                    )
                }
            }
        }
        return null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun findInMediaStore(
        context: Context,
        baseName: String,
        targetDir: String,
        expectedLength: Long?,
    ): PartialCandidate? {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

        for ((name, isPartialExt) in buildCandidateNames(baseName)) {
            try {
                val projection = arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.IS_PENDING,
                )
                val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
                val selectionArgs = arrayOf(name)

                val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val queryArgs = Bundle().apply {
                        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                    }
                    resolver.query(collection, projection, queryArgs, null)
                } else {
                    val qSelection = "$selection AND (${MediaStore.MediaColumns.IS_PENDING} = 1 OR ${MediaStore.MediaColumns.IS_PENDING} = 0)"
                    resolver.query(collection, projection, qSelection, selectionArgs, null)
                }

                cursor?.use { c ->
                    while (c.moveToNext()) {
                        val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                        val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        val isPendingIdx = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                        val id = if (idIdx >= 0) c.getLong(idIdx) else continue
                        val rawSize = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                        val isPending = if (isPendingIdx >= 0) c.getInt(isPendingIdx) == 1 else false
                        val uri = Uri.withAppendedPath(collection, id.toString())
                        val statSize = try {
                            resolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0L) } ?: 0L
                        } catch (_: Exception) {
                            0L
                        }
                        val size = maxOf(rawSize, statSize)

                        if (isEligiblePartial(size, expectedLength, isPartialExt, isPendingRow = isPending)) {
                            return PartialCandidate(
                                mediaUri = uri,
                                fileName = name,
                                baseFileName = baseName,
                                bytesAvailable = size,
                                sourceDirectory = DownloadLocationResolver.defaultPublicDownloadsPath(),
                                isDifferentLocation = targetDir.startsWith("content://") || !name.equals(baseName, ignoreCase = true),
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                UHLog.w("download_scan", "Error checking MediaStore candidate for $name: ${e.message}")
            }
        }
        return null
    }

    /**
     * Adopts and transfers partial bytes into the user-configured download directory.
     * Must be invoked on a background IO dispatcher.
     */
    fun adoptAndTransfer(
        context: Context,
        candidate: PartialCandidate,
        targetDirectory: String,
        targetFileName: String,
    ): Long {
        if (!candidate.isDifferentLocation) {
            return candidate.bytesAvailable
        }

        val srcFile = candidate.sourceFile
        val srcMediaUri = candidate.mediaUri
        if ((srcFile == null || !srcFile.exists()) && srcMediaUri == null) {
            return candidate.bytesAvailable
        }

        try {
            if (targetDirectory.startsWith("content://")) {
                val treeUri = Uri.parse(targetDirectory)
                val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return candidate.bytesAvailable
                val targetDoc = treeDoc.findFile(targetFileName)
                    ?: treeDoc.createFile("application/octet-stream", targetFileName)
                    ?: return candidate.bytesAvailable

                context.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { outStream ->
                    if (srcFile != null && srcFile.exists()) {
                        FileInputStream(srcFile).use { inStream ->
                            inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        }
                    } else if (srcMediaUri != null) {
                        context.contentResolver.openInputStream(srcMediaUri)?.use { inStream ->
                            inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        }
                    }
                }
                return targetDoc.length().coerceAtLeast(candidate.bytesAvailable)
            } else {
                val targetDirFile = File(targetDirectory)
                if (!targetDirFile.exists()) targetDirFile.mkdirs()
                val destFile = File(targetDirFile, targetFileName)

                if (srcFile != null && srcFile.exists()) {
                    if (srcFile.absolutePath.equals(destFile.absolutePath, ignoreCase = true)) {
                        return destFile.length()
                    }
                    if (srcFile.renameTo(destFile)) {
                        return destFile.length()
                    }
                    FileOutputStream(destFile, false).use { outStream ->
                        FileInputStream(srcFile).use { inStream ->
                            inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        }
                    }
                    return destFile.length()
                } else if (srcMediaUri != null) {
                    FileOutputStream(destFile, false).use { outStream ->
                        context.contentResolver.openInputStream(srcMediaUri)?.use { inStream ->
                            inStream.copyTo(outStream, bufferSize = 64 * 1024)
                        }
                    }
                    return destFile.length().coerceAtLeast(candidate.bytesAvailable)
                }
                return candidate.bytesAvailable
            }
        } catch (e: Exception) {
            UHLog.throwable("download_scan", "Failed transferring partial file to chosen location", e)
            return candidate.bytesAvailable
        }
    }
}
