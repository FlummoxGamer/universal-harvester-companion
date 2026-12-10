package app.harvester.companion.core.downloads

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.UHLog
import app.harvester.companion.settings.downloads.DefaultAndroidFileUtils
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.feature.downloads.AbstractFetchDownloadService

// --- Section: DownloadLocationResolver ---

object DownloadLocationResolver {

    fun defaultPublicDownloadsPath(): String =
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path

    fun resolveDefaultConfiguredDirectory(context: Context): String {
        val configuredDefault = SettingsPrefs.getString(context, SettingsPrefs.K_DL_LOCATION, "").trim()
        if (configuredDefault.isNotBlank()) {
            if (configuredDefault.startsWith("content://")) {
                if (isValidSafTree(context, configuredDefault)) {
                    return configuredDefault
                }
                UHLog.w("download_warn", "Configured default SAF download URI is unavailable or unwritable: $configuredDefault")
            } else {
                val dir = File(configuredDefault)
                if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) {
                    return configuredDefault
                }
                UHLog.w("download_warn", "Configured default download directory is not writable: $configuredDefault")
            }
        }
        return defaultPublicDownloadsPath()
    }

    fun resolveTargetDirectory(context: Context): String {
        val customUriStr = SettingsPrefs.getString(context, "custom_download_uri", "").trim()
        if (customUriStr.isNotBlank()) {
            if (customUriStr.startsWith("content://")) {
                if (isValidSafTree(context, customUriStr)) {
                    return customUriStr
                }
                UHLog.w("download_warn", "Custom download folder permission missing or unwritable ($customUriStr); using default download location.")
            } else {
                val dir = File(customUriStr)
                if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) {
                    return customUriStr
                }
                UHLog.w("download_warn", "Custom download folder is not writable ($customUriStr); using default download location.")
            }
        }
        return resolveDefaultConfiguredDirectory(context)
    }

    fun resolveDirectoryOrDefault(context: Context, explicitPath: String?): String {
        val candidate = explicitPath?.trim().orEmpty()
        if (candidate.isNotBlank()) {
            if (candidate.startsWith("content://")) {
                if (isValidSafTree(context, candidate)) return candidate
            } else {
                val dir = File(candidate)
                if ((dir.exists() || dir.mkdirs()) && dir.canWrite()) return candidate
            }
        }
        return resolveTargetDirectory(context)
    }

    fun isValidSafTree(context: Context, uriString: String): Boolean {
        return try {
            val uri = Uri.parse(uriString)
            val fileUtils = DefaultAndroidFileUtils(context)
            if (!fileUtils.hasUriPermission(uri)) return false
            val tree = DocumentFile.fromTreeUri(context, uri)
            tree != null && tree.exists() && tree.canWrite()
        } catch (e: Exception) {
            UHLog.throwable("download_warn", "Failed validating SAF download URI: $uriString", e)
            false
        }
    }

    fun missingPermissionsForDownload(context: Context): Array<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return emptyArray()
        }
        val customUriStr = SettingsPrefs.getString(context, "custom_download_uri", "").trim()
        if (customUriStr.startsWith("content://") && isValidSafTree(context, customUriStr)) {
            return emptyArray()
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        return if (granted) emptyArray() else arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    fun safFileExists(context: Context, treeUriString: String, fileName: String?): Boolean {
        if (fileName.isNullOrBlank() || !treeUriString.startsWith("content://")) return false
        return try {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return false
            tree.findFile(fileName)?.exists() == true
        } catch (e: Exception) {
            UHLog.w("download_warn", "Failed checking SAF file existence: ${e.message}")
            false
        }
    }

    fun findSafFileUri(context: Context, treeUriString: String, fileName: String?): Uri? {
        if (fileName.isNullOrBlank() || !treeUriString.startsWith("content://")) return null
        return try {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return null
            tree.findFile(fileName)?.uri
        } catch (e: Exception) {
            UHLog.w("download_warn", "Failed resolving SAF file URI: ${e.message}")
            null
        }
    }

    fun deleteSafFile(context: Context, treeUriString: String, fileName: String?): Boolean {
        if (fileName.isNullOrBlank() || !treeUriString.startsWith("content://")) return false
        return try {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return false
            val target = tree.findFile(fileName) ?: return false
            target.delete()
        } catch (e: Exception) {
            UHLog.w("download_warn", "Failed deleting SAF file: ${e.message}")
            false
        }
    }

    fun renameSafFile(context: Context, treeUriString: String, oldName: String?, newName: String): Boolean {
        if (oldName.isNullOrBlank() || !treeUriString.startsWith("content://")) return false
        return try {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return false
            val target = tree.findFile(oldName) ?: return false
            target.renameTo(newName)
        } catch (e: Exception) {
            UHLog.w("download_warn", "Failed renaming SAF file: ${e.message}")
            false
        }
    }
}

// --- Section: DownloadNetworkCoordinator ---

/**
 * Monitors validated network connectivity for active downloads.
 * Automatically pauses in-flight downloads into a "Waiting for network" state when
 * connectivity drops, and resumes them after a short debounce once a validated network returns.
 */
class DownloadNetworkCoordinator(
    private val context: Context,
) {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val pendingNetworkResumeIds = mutableSetOf<String>()
    private val deferredNetworkResumeIds = mutableSetOf<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var debouncedResumeRunnable: Runnable? = null
    private val registered = AtomicBoolean(false)

    val waitingForNetworkIds = MutableStateFlow<Set<String>>(emptySet())

    fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun markWaitingForNetwork(downloadId: String) {
        synchronized(lock) {
            pendingNetworkResumeIds.add(downloadId)
            waitingForNetworkIds.value = waitingForNetworkIds.value + downloadId
        }
    }

    fun clearWaitingForNetwork(downloadId: String) {
        synchronized(lock) {
            pendingNetworkResumeIds.remove(downloadId)
            deferredNetworkResumeIds.remove(downloadId)
            waitingForNetworkIds.value = waitingForNetworkIds.value - downloadId
        }
    }

    fun register(browserStore: BrowserStore) {
        if (!registered.compareAndSet(false, true)) return
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (connectivityManager == null) {
            registered.set(false)
            UHLog.w("download_warn", "ConnectivityManager unavailable; network download auto-resume disabled.")
            return
        }
        try {
            connectivityManager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    if (isNetworkAvailable()) return
                    cancelScheduledResume()
                    val activeDownloads = browserStore.state.downloads.values.filter {
                        it.status == DownloadState.Status.DOWNLOADING ||
                            it.status == DownloadState.Status.INITIATED
                    }
                    if (activeDownloads.isNotEmpty()) {
                        activeDownloads.forEach { dl ->
                            markWaitingForNetwork(dl.id)
                            val pauseIntent = Intent(appContext, UhDownloadService::class.java).apply {
                                action = AbstractFetchDownloadService.ACTION_PAUSE
                                putExtra("downloadId", dl.id)
                                putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, dl.id)
                                putExtra("INTENT_EXTRA_DOWNLOAD_ID", dl.id)
                            }
                            runCatching { appContext.startService(pauseIntent) }
                                .onFailure {
                                    runCatching { ContextCompat.startForegroundService(appContext, pauseIntent) }
                                }
                            browserStore.dispatch(
                                DownloadAction.UpdateDownloadAction(dl.copy(status = DownloadState.Status.PAUSED))
                            )
                        }
                    }
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val isValidated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (hasInternet && isValidated) {
                        scheduleDebouncedResume(browserStore)
                    }
                }
            })
        } catch (e: Exception) {
            UHLog.throwable("download_error", "Failed to register network callback for download auto-resume", e)
        }
    }

    private fun scheduleDebouncedResume(browserStore: BrowserStore) {
        synchronized(lock) {
            debouncedResumeRunnable?.let { mainHandler.removeCallbacks(it) }
            val runnable = Runnable {
                resumePendingNetworkDownloads(browserStore)
            }
            debouncedResumeRunnable = runnable
            mainHandler.postDelayed(runnable, 600L)
        }
    }

    private fun cancelScheduledResume() {
        synchronized(lock) {
            debouncedResumeRunnable?.let { mainHandler.removeCallbacks(it) }
            debouncedResumeRunnable = null
        }
    }

    fun resumePendingNetworkDownloads(browserStore: BrowserStore) {
        if (!isNetworkAvailable()) return
        val ids = synchronized(lock) {
            val combined = (deferredNetworkResumeIds + waitingForNetworkIds.value).toSet()
            if (combined.isEmpty()) return
            deferredNetworkResumeIds.clear()
            combined
        }
        val candidates = browserStore.state.downloads.values.filter {
            it.id in ids && (
                it.status == DownloadState.Status.PAUSED ||
                    it.status == DownloadState.Status.FAILED ||
                    it.status == DownloadState.Status.INITIATED
                )
        }
        if (candidates.isNotEmpty()) {
            attemptResumeDownloads(candidates)
        }
    }

    private fun attemptResumeDownloads(downloads: List<DownloadState>) {
        downloads.forEach { download ->
            try {
                val resumeAction = if (download.status == DownloadState.Status.FAILED && download.currentBytesCopied == 0L) {
                    AbstractFetchDownloadService.ACTION_TRY_AGAIN
                } else {
                    AbstractFetchDownloadService.ACTION_RESUME
                }

                val serviceIntent = Intent(appContext, UhDownloadService::class.java).apply {
                    action = resumeAction
                    putExtra("downloadId", download.id)
                    putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, download.id)
                    putExtra("INTENT_EXTRA_DOWNLOAD_ID", download.id)
                }
                ContextCompat.startForegroundService(appContext, serviceIntent)
                clearWaitingForNetwork(download.id)
            } catch (_: Exception) {
                synchronized(lock) {
                    deferredNetworkResumeIds.add(download.id)
                }
            }
        }
    }
}
