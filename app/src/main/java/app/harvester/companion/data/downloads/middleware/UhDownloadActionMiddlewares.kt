package app.harvester.companion.data.downloads.middleware

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import app.harvester.companion.R
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.core.downloads.UhDownloadService
import app.harvester.companion.data.downloads.UhDownloadUIAction
import app.harvester.companion.data.downloads.UhDownloadUIState
import app.harvester.companion.data.downloads.UhFileItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.feature.downloads.AbstractFetchDownloadService
import mozilla.components.feature.downloads.DownloadsUseCases
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.support.utils.DefaultDownloadFileUtils
import mozilla.components.support.utils.DownloadFileUtils

// --- Section: UhDownloadDeleteMiddleware ---

enum class UhDeleteDownloadBehavior {
    ASK_WHEN_DELETING,
    DELETE_FROM_DEVICE,
    DELETE_FROM_HISTORY
}

class UhDownloadDeleteMiddleware(
    private val undoDelay: Long = 5000L,
    private val removeDownloadUseCase: DownloadsUseCases.RemoveDownloadUseCase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val deleteBehaviorProvider: () -> UhDeleteDownloadBehavior,
) : Middleware<UhDownloadUIState, UhDownloadUIAction> {
    private var lastDeleteOperation: DeleteOperation? = null
    private val coroutineScope = CoroutineScope(dispatcher)

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)
        when (action) {
            is UhDownloadUIAction.RequestDeleteMultiple -> handleCompletedDownloadDeleteRequest(store, action.items)
            is UhDownloadUIAction.RequestDelete -> {
                when (action.item.status) {
                    is UhFileItem.Status.Completed -> handleCompletedDownloadDeleteRequest(store, setOf(action.item))
                    else -> removeDownload(store, action.item.id, removeFromDisk = true)
                }
            }
            is UhDownloadUIAction.ConfirmMultiSelectDelete -> {
                val removeFromDisk = deleteBehaviorProvider() == UhDeleteDownloadBehavior.DELETE_FROM_DEVICE
                store.dispatch(UhDownloadUIAction.AddPendingDeletionSet(removeFromDisk = removeFromDisk, items = action.items))
            }
            is UhDownloadUIAction.AddPendingDeletionSet -> startDelayedRemoval(store, action.items, action.removeFromDisk, undoDelay)
            is UhDownloadUIAction.UndoPendingDeletion -> lastDeleteOperation?.cancel()
            else -> {}
        }
    }

    private fun handleCompletedDownloadDeleteRequest(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        items: Set<UhFileItem>,
    ) {
        val deleteBehavior = deleteBehaviorProvider()
        if (deleteBehavior == UhDeleteDownloadBehavior.ASK_WHEN_DELETING) {
            store.dispatch(UhDownloadUIAction.ShowDeleteDialog(items))
        } else {
            if (items.size > 1) {
                store.dispatch(UhDownloadUIAction.ShowMultiSelectDeleteDialog(items))
            } else {
                val removeFromDisk = deleteBehavior == UhDeleteDownloadBehavior.DELETE_FROM_DEVICE
                store.dispatch(UhDownloadUIAction.AddPendingDeletionSet(removeFromDisk = removeFromDisk, items = items))
            }
        }
    }

    private fun startDelayedRemoval(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        items: Set<UhFileItem>,
        removeFromDisk: Boolean,
        delay: Long,
    ) {
        val itemIds = items.map { it.id }.toSet()
        val job = coroutineScope.launch {
            try {
                delay(delay)
                itemIds.forEach { removeDownload(store, it, removeFromDisk) }
                store.dispatch(UhDownloadUIAction.FileItemDeletedSuccessfully)
            } catch (e: CancellationException) {
                store.dispatch(UhDownloadUIAction.UndoPendingDeletionSet(itemIds))
            } finally {
                if (lastDeleteOperation?.items == itemIds) lastDeleteOperation = null
            }
        }
        lastDeleteOperation = DeleteOperation(job, itemIds)
    }

    private fun removeDownload(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        id: String,
        removeFromDisk: Boolean,
    ) {
        removeDownloadUseCase(id, removeFromDisk)
        store.dispatch(UhDownloadUIAction.CancelDownload(id))
    }

    private data class DeleteOperation(
        private val deleteJob: Job,
        val items: Set<String>,
    ) {
        fun cancel() {
            deleteJob.cancel(CancellationException("Undo deletion"))
        }
    }
}

// --- Section: UhDownloadNavigationMiddleware ---

class UhDownloadNavigationMiddleware(private val navControllerProvider: () -> NavController?) :
    Middleware<UhDownloadUIState, UhDownloadUIAction> {

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)
        val navController = navControllerProvider()
        if (navController == null && (action is UhDownloadUIAction.NavigationIconClicked || action is UhDownloadUIAction.SettingsIconClicked)) {
            UHLog.w("ui_warn", "Download navigation ignored because NavController is unavailable.")
            return
        }
        when (action) {
            is UhDownloadUIAction.NavigationIconClicked -> {
                try {
                    navController?.popBackStack()
                } catch (e: Exception) {
                    UHLog.throwable("ui_error", "Failed popping downloads backstack", e)
                }
            }
            is UhDownloadUIAction.SettingsIconClicked -> {
                try {
                    navController?.navigate(R.id.action_downloadsFragment_to_settingsFragment)
                } catch (e: Exception) {
                    UHLog.throwable("ui_error", "Failed navigating to download settings", e)
                }
            }
            else -> {}
        }
    }
}

// --- Section: UhDownloadUIShareMiddleware ---

class UhDownloadUIShareMiddleware(
    private val applicationContext: Context,
    private val downloadFileUtils: DownloadFileUtils = DefaultDownloadFileUtils(applicationContext) {
        DownloadLocationResolver.resolveTargetDirectory(applicationContext)
    },
) : Middleware<UhDownloadUIState, UhDownloadUIAction> {

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)
        when (action) {
            is UhDownloadUIAction.ShareUrlClicked -> {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, action.url)
                }
                applicationContext.startActivity(Intent.createChooser(intent, "Share URL").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            is UhDownloadUIAction.ShareFileClicked -> {
                val uri = if (action.directoryPath.startsWith("content://")) {
                    DownloadLocationResolver.findSafFileUri(applicationContext, action.directoryPath, action.fileName)
                } else {
                    downloadFileUtils.findShareableDownloadFileUri(
                        fileName = action.fileName,
                        directoryPath = action.directoryPath,
                    )
                }
                if (uri == null) {
                    UHLog.w("download_warn", "Cannot share download file; URI not found for ${action.fileName}")
                } else {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = action.contentType ?: "*/*"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    applicationContext.startActivity(Intent.createChooser(intent, "Share File").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            else -> {}
        }
    }
}

// --- Section: UhDownloadsServiceCommunicationMiddleware ---

class UhDownloadsServiceCommunicationMiddleware(private val context: Context) : Middleware<UhDownloadUIState, UhDownloadUIAction> {

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)
        val components = (context.applicationContext as? UHApp)?.components
        when (action) {
            is UhDownloadUIAction.PauseDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                startServiceAction(action.downloadId, AbstractFetchDownloadService.ACTION_PAUSE, foreground = false)
            }
            is UhDownloadUIAction.ResumeDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                startServiceAction(action.downloadId, AbstractFetchDownloadService.ACTION_RESUME, foreground = true)
            }
            is UhDownloadUIAction.CancelDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                startServiceAction(action.downloadId, AbstractFetchDownloadService.ACTION_CANCEL, foreground = false)
            }
            is UhDownloadUIAction.RetryDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                startServiceAction(action.downloadId, AbstractFetchDownloadService.ACTION_TRY_AGAIN, foreground = true)
            }
            else -> {}
        }
    }

    private fun startServiceAction(downloadId: String, action: String, foreground: Boolean) {
        val intent = Intent(context, UhDownloadService::class.java).apply {
            this.action = action
            putExtra("downloadId", downloadId)
            putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, downloadId)
            putExtra("INTENT_EXTRA_DOWNLOAD_ID", downloadId)
        }
        try {
            if (foreground) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {}
        }
    }
}
