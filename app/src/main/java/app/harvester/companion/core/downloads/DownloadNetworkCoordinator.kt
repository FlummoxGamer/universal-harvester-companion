package app.harvester.companion.core.downloads

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import app.harvester.companion.UHLog
import kotlinx.coroutines.flow.MutableStateFlow
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.feature.downloads.AbstractFetchDownloadService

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
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (connectivityManager == null) {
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
                        UHLog.w("download_warn", "Network lost; paused ${activeDownloads.size} download(s) in Waiting for Network state.")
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
            } catch (e: Exception) {
                synchronized(lock) {
                    deferredNetworkResumeIds.add(download.id)
                }
                UHLog.w("download_warn", "Deferred network resume for download ${download.id} until app is foregrounded: ${e.message}")
            }
        }
    }
}
