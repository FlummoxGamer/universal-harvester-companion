package app.harvester.companion.core.downloads

import android.content.ContentResolver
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
import mozilla.components.browser.state.state.content.DownloadState

/**
 * High-performance partial and cross-browser download scanner.
 * Scans configured target folders, standard system Downloads, and MediaStore
 * for unfinished download segments (.part, .crdownload, .partial, .tmp, or pending files)
 * from this app or external browsers, and seamlessly adopts and transfers them
 * into the chosen download destination to resume downloads without re-downloading from 0%.
 */
object PartialDownloadScanner {

    private val PARTIAL_EXTENSIONS = listOf(
        ".part",        // Firefox / Gecko
        ".crdownload",  // Chrome / Chromium / Edge / Brave
        ".partial",     // Generic download managers
        ".tmp",         // Quetta / Opera / legacy downloaders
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
     * both the target folder and the system public Downloads directory.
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

        // 2. Check system public Downloads folder (/storage/emulated/0/Download)
        val publicDir = DownloadLocationResolver.defaultPublicDownloadsPath()
        if (!targetDir.equals(publicDir, ignoreCase = true) && !targetDir.startsWith("content://")) {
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
                val candidateNames = listOf(baseName) + PARTIAL_EXTENSIONS.map { "$baseName$it" }
                for (name in candidateNames) {
                    val doc = treeDoc.findFile(name) ?: continue
                    val len = doc.length()
                    if (len > 0L && (expectedLength == null || len < expectedLength)) {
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

        val candidateNames = listOf(baseName) + PARTIAL_EXTENSIONS.map { "$baseName$it" }
        for (name in candidateNames) {
            val file = File(dir, name)
            if (file.exists() && file.isFile) {
                val len = file.length()
                if (len > 0L && (expectedLength == null || len < expectedLength)) {
                    val isDifferent = !dir.absolutePath.equals(File(targetDir).absolutePath, ignoreCase = true)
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

    private fun findInMediaStore(
        context: Context,
        baseName: String,
        targetDir: String,
        expectedLength: Long?,
    ): PartialCandidate? {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val names = listOf(baseName) + PARTIAL_EXTENSIONS.map { "$baseName$it" }

        for (name in names) {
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
                    if (c.moveToFirst()) {
                        val idIdx = c.getColumnIndex(MediaStore.MediaColumns._ID)
                        val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        val isPendingIdx = c.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                        val id = if (idIdx >= 0) c.getLong(idIdx) else return@use
                        val size = if (sizeIdx >= 0) c.getLong(sizeIdx) else 0L
                        val isPending = if (isPendingIdx >= 0) c.getInt(isPendingIdx) == 1 else false

                        if (size > 0L && (isPending || expectedLength == null || size < expectedLength)) {
                            val uri = Uri.withAppendedPath(collection, id.toString())
                            return PartialCandidate(
                                mediaUri = uri,
                                fileName = name,
                                baseFileName = baseName,
                                bytesAvailable = size,
                                sourceDirectory = targetDir,
                                isDifferentLocation = false,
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
     * If the partial file is already located in the target destination, returns its byte count directly.
     * If located in another location (e.g. system Downloads folder from another browser),
     * streams and copies the existing bytes into the chosen folder before resuming.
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
        if (srcFile == null || !srcFile.exists()) {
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
                    FileInputStream(srcFile).use { inStream ->
                        inStream.copyTo(outStream, bufferSize = 64 * 1024)
                    }
                }
                UHLog.i("download_scan", "Transferred ${candidate.bytesAvailable} partial bytes into SAF tree: $targetFileName")
                return targetDoc.length().coerceAtLeast(candidate.bytesAvailable)
            } else {
                val targetDirFile = File(targetDirectory)
                if (!targetDirFile.exists()) targetDirFile.mkdirs()
                val destFile = File(targetDirFile, targetFileName)

                // Attempt fast atomic rename first if on same physical volume
                if (srcFile.renameTo(destFile)) {
                    UHLog.i("download_scan", "Atomically moved partial file to chosen location: ${destFile.absolutePath}")
                    return destFile.length()
                }

                // Otherwise stream copy across mount points
                FileOutputStream(destFile, false).use { outStream ->
                    FileInputStream(srcFile).use { inStream ->
                        inStream.copyTo(outStream, bufferSize = 64 * 1024)
                    }
                }
                UHLog.i("download_scan", "Copied ${candidate.bytesAvailable} partial bytes to chosen location: ${destFile.absolutePath}")
                return destFile.length()
            }
        } catch (e: Exception) {
            UHLog.throwable("download_scan", "Failed transferring partial file to chosen location", e)
            return candidate.bytesAvailable
        }
    }
}
