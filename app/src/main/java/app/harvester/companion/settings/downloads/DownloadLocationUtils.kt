package app.harvester.companion.settings.downloads

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.net.URLDecoder

// --- Section: AndroidFileUtils ---

interface AndroidFileUtils {
    val externalStorageDirectory: File
    val externalStoragePublicDownloadsDirectory: File
    fun isTreeUri(uri: Uri): Boolean
    fun getTreeDocumentId(uri: Uri): String?
    fun getTreeUriName(uri: Uri): String?
    fun hasUriPermission(uri: Uri): Boolean
    fun getExternalStorageVolumeName(volumeId: String): String?
}

// --- Section: DefaultAndroidFileUtils ---

class DefaultAndroidFileUtils(private val context: Context) : AndroidFileUtils {
    override val externalStorageDirectory: File
        get() = Environment.getExternalStorageDirectory()

    override val externalStoragePublicDownloadsDirectory: File
        get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

    override fun isTreeUri(uri: Uri): Boolean = DocumentsContract.isTreeUri(uri)

    override fun getTreeDocumentId(uri: Uri): String? = DocumentsContract.getTreeDocumentId(uri)

    override fun getTreeUriName(uri: Uri): String? = DocumentFile.fromTreeUri(context, uri)?.name

    override fun hasUriPermission(uri: Uri): Boolean {
        val persistedPermissions = context.contentResolver.persistedUriPermissions
        return persistedPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
    }

    override fun getExternalStorageVolumeName(volumeId: String): String? {
        val storageManager = context.getSystemService(StorageManager::class.java)
        return storageManager.storageVolumes
            .firstOrNull { it.uuid?.equals(volumeId, ignoreCase = true) == true }
            ?.getDescription(context)
    }
}

// --- Section: DefaultDownloadLocationFormatter ---

private const val EXTERNAL_STORAGE_PROVIDER_AUTHORITY = "com.android.externalstorage.documents"
private const val PRIMARY_VOLUME_ID = "primary"
private const val DELIMITER = ":"

class DefaultDownloadLocationFormatter(private val fileUtils: AndroidFileUtils) : DownloadLocationFormatter {
    override fun getFriendlyPath(uriString: String): String {
        val uri = uriString.toUri()

        return when (uri.scheme) {
            null,
            ContentResolver.SCHEME_FILE -> formatFilePath(uri)
            ContentResolver.SCHEME_CONTENT -> formatContentUri(uri)
            else -> uriString
        }
    }

    private fun formatContentUri(uri: Uri): String {
        if (!fileUtils.hasUriPermission(uri)) {
            throw MissingUriPermission("Missing permissions for URI: $uri")
        }

        if (uri.authority == EXTERNAL_STORAGE_PROVIDER_AUTHORITY && fileUtils.isTreeUri(uri)) {
            return formatExternalStorageTreeUri(uri)
        }

        val displayName = fileUtils.getTreeUriName(uri)

        val descriptiveName = displayName?.takeIf {
            it.isNotBlank() && it != "/" && !it.all { char -> char.isDigit() }
        }

        val providerName = getProviderName(uri)

        val finalName =
            if (providerName.isNullOrBlank()) {
                descriptiveName ?: ""
            } else {
                descriptiveName?.let { "$providerName/$it" } ?: providerName
            }

        return if (finalName.isBlank()) "/" else "/$finalName"
    }

    private fun getProviderName(uri: Uri): String? {
        return when (uri.authority) {
            "org.nextcloud.documents" -> "Nextcloud"
            "com.google.android.apps.docs.storage" -> "Google Drive"
            "com.microsoft.skydrive.content.external" -> "OneDrive"
            "com.dropbox.android.dataprovider" -> "Dropbox"
            else -> uri.authority
        }
    }

    private fun formatFilePath(uri: Uri): String {
        val basePath = fileUtils.externalStorageDirectory.path
        val filePath = uri.path ?: return uri.toString()

        return if (filePath.startsWith(basePath)) {
            "~${filePath.substring(basePath.length)}"
        } else {
            "~/${File(filePath).name}"
        }
    }

    private fun formatExternalStorageTreeUri(uri: Uri): String {
        val documentId = fileUtils.getTreeDocumentId(uri) ?: return uri.toString()
        val decodedId = URLDecoder.decode(documentId, "UTF-8")
        val volumeId = decodedId.substringBefore(DELIMITER, "")
        val path = decodedId.substringAfter(DELIMITER, decodedId)

        val volumeName = fileUtils.getExternalStorageVolumeName(volumeId)
        return if (volumeName.isNullOrBlank() && path.isBlank()) {
            "~/"
        } else if (volumeName.isNullOrBlank() || volumeId.equals(PRIMARY_VOLUME_ID, ignoreCase = true)) {
            "~/$path"
        } else {
            "/$volumeName/$path"
        }
    }
}

// --- Section: DownloadLocationFormatter ---

interface DownloadLocationFormatter {
    fun getFriendlyPath(uriString: String): String
}

// --- Section: MissingUriPermission ---

class MissingUriPermission(message: String) : IOException(message)
