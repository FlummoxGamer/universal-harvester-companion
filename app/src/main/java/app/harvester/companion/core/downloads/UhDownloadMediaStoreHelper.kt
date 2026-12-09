package app.harvester.companion.core.downloads

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.UHLog
import kotlinx.coroutines.CancellationException
import mozilla.components.browser.state.state.content.DownloadState
import java.io.IOException
import java.io.OutputStream

internal data class ExistingMediaEntry(
    val uri: Uri,
    val sizeBytes: Long,
    val isPending: Boolean,
)

internal object UhDownloadMediaStoreHelper {

    fun resolveDirPath(directoryPath: String): String {
        return if (directoryPath.startsWith("content://") || directoryPath.isBlank()) {
            DownloadLocationResolver.defaultPublicDownloadsPath()
        } else {
            directoryPath
        }
    }

    fun resolveRelativePath(directoryPath: String): String {
        return resolveDirPath(directoryPath)
            .removePrefix("/storage/emulated/0/")
            .trimEnd('/')
            .ifBlank { Environment.DIRECTORY_DOWNLOADS }
    }

    fun getUriByteSize(context: Context, uri: Uri): Long {
        var byteSize = 0L
        try {
            byteSize = context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                pfd.statSize.coerceAtLeast(0L)
            } ?: 0L
        } catch (_: Exception) {
            byteSize = 0L
        }
        return byteSize
    }

    fun isUriWritable(context: Context, uri: Uri): Boolean {
        var writable = false
        try {
            writable = context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            writable = false
        }
        return writable
    }

    fun deleteSafPartialFiles(
        context: Context,
        directoryPath: String,
        fileName: String,
    ) {
        runCatching {
            val treeUri = Uri.parse(directoryPath)
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return
            val names = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial", "$fileName.tmp")
            names.forEach { name -> treeDoc.findFile(name)?.delete() }
        }
    }

    fun inspectSafPartialBytes(
        context: Context,
        directoryPath: String,
        fileName: String,
        expectedTotal: Long?,
    ): Long {
        var foundBytes = 0L
        try {
            val treeUri = Uri.parse(directoryPath)
            val treeDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return 0L
            val candidateNames = listOf(fileName, "$fileName.part", "$fileName.crdownload", "$fileName.partial")
            for (cName in candidateNames) {
                val doc = treeDoc.findFile(cName) ?: continue
                val len = doc.length()
                if (len > 0L && (expectedTotal == null || len < expectedTotal)) {
                    foundBytes = len
                    break
                }
            }
        } catch (_: Exception) {
            foundBytes = 0L
        }
        return foundBytes
    }

    fun useSafTreeStream(
        context: Context,
        download: DownloadState,
        append: Boolean,
        block: (OutputStream) -> Unit,
    ): Boolean {
        var success = false
        try {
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
            success = true
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            throw io
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Failed writing download to SAF tree URI", e)
            success = false
        }
        return success
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun findExistingMediaEntry(
        context: Context,
        collection: Uri,
        fileName: String,
        relativePath: String,
    ): ExistingMediaEntry? {
        val relNoSlash = relativePath.trimEnd('/')
        val relWithSlash = "$relNoSlash/"
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.IS_PENDING,
        )
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
            "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf(fileName, relNoSlash, relWithSlash)

        queryMediaEntries(context, collection, projection, selection, selectionArgs)?.let { return it }

        val nameOnlySelection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        return queryMediaEntries(context, collection, projection, nameOnlySelection, arrayOf(fileName))
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryMediaEntries(
        context: Context,
        collection: Uri,
        projection: Array<String>,
        selection: String,
        selectionArgs: Array<String>,
    ): ExistingMediaEntry? {
        var result: ExistingMediaEntry? = null
        try {
            val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val queryArgs = Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns._ID} DESC")
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                }
                context.contentResolver.query(collection, projection, queryArgs, null)
            } else {
                val qSelection = "($selection) AND (${MediaStore.MediaColumns.IS_PENDING} = 1 OR ${MediaStore.MediaColumns.IS_PENDING} = 0)"
                context.contentResolver.query(
                    collection,
                    projection,
                    qSelection,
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
                    if (isPending) {
                        result = entry
                        break
                    }
                    if (fallbackEntry == null) fallbackEntry = entry
                }
                if (result == null) {
                    result = fallbackEntry
                }
            }
        } catch (_: Exception) {}
        return result
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    fun cleanupZeroBytePendingEntries(
        context: Context,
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
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 1 AND " +
                        "${MediaStore.MediaColumns.SIZE} = 0 AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
                )
                putStringArray(
                    ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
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
