package app.harvester.companion.data.downloads.middleware

import android.content.Context
import app.harvester.companion.UHApp
import app.harvester.companion.core.downloads.UhDownloadService
import app.harvester.companion.data.downloads.UhDownloadUIAction
import app.harvester.companion.data.downloads.UhDownloadUIState
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store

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
                UhDownloadService.dispatchAction(context, UhDownloadService.ACTION_UH_PAUSE, action.downloadId)
            }
            is UhDownloadUIAction.ResumeDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                UhDownloadService.dispatchAction(
                    context,
                    UhDownloadService.ACTION_UH_RESUME,
                    action.downloadId,
                    useForeground = true,
                )
            }
            is UhDownloadUIAction.CancelDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                UhDownloadService.dispatchAction(context, UhDownloadService.ACTION_UH_CANCEL, action.downloadId)
            }
            is UhDownloadUIAction.RetryDownload -> {
                components?.clearWaitingForNetwork(action.downloadId)
                UhDownloadService.dispatchAction(
                    context,
                    UhDownloadService.ACTION_UH_RETRY,
                    action.downloadId,
                    useForeground = true,
                )
            }
            is UhDownloadUIAction.PauseAllDownloads -> {
                UhDownloadService.dispatchAction(context, UhDownloadService.ACTION_UH_PAUSE_ALL)
            }
            is UhDownloadUIAction.ResumeAllDownloads -> {
                UhDownloadService.dispatchAction(
                    context,
                    UhDownloadService.ACTION_UH_RESUME_ALL,
                    useForeground = true,
                )
            }
            else -> {}
        }
    }
}
