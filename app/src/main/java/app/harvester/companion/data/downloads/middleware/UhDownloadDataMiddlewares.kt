package app.harvester.companion.data.downloads.middleware

import android.content.Context
import androidx.annotation.FloatRange
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.core.downloads.UhDownloadEstimator
import app.harvester.companion.core.downloads.UhFileSizeFormatter
import app.harvester.companion.data.downloads.TimeCategory
import app.harvester.companion.data.downloads.UhDownloadUIAction
import app.harvester.companion.data.downloads.UhDownloadUIState
import app.harvester.companion.data.downloads.UhFileItem
import app.harvester.companion.data.downloads.UhRenameFileError
import java.io.File
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mozilla.components.browser.state.action.DownloadAction
import mozilla.components.browser.state.state.content.DownloadState
import mozilla.components.browser.state.store.BrowserStore
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.Store
import mozilla.components.lib.state.ext.flow
import mozilla.components.support.utils.DateTimeProvider
import mozilla.components.support.utils.DefaultDateTimeProvider
import mozilla.components.support.utils.DownloadFileUtils

// --- Section: UhDownloadUIMapperMiddleware ---

class UhDownloadUIMapperMiddleware(
    private val browserStore: BrowserStore,
    private val waitingForNetworkIdsFlow: StateFlow<Set<String>>,
    private val fileItemDescriptionProvider: UhFileItemDescriptionProvider,
    private val scope: CoroutineScope,
    private val dateTimeProvider: DateTimeProvider = DefaultDateTimeProvider(),
) : Middleware<UhDownloadUIState, UhDownloadUIAction> {

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)
        when (action) {
            is UhDownloadUIAction.Init -> {
                browserStore.dispatch(DownloadAction.RemoveDeletedDownloads)
                update(store)
            }
            else -> {}
        }
    }

    private fun update(store: Store<UhDownloadUIState, UhDownloadUIAction>) {
        scope.launch {
            combine(
                browserStore.flow().map { it.downloads }.distinctUntilChanged(),
                waitingForNetworkIdsFlow,
            ) { downloads, waitingIds ->
                downloads.toFileItemsList(waitingIds)
            }.collect { store.dispatch(UhDownloadUIAction.UpdateFileItems(it)) }
        }
    }

    private suspend fun Map<String, DownloadState>.toFileItemsList(waitingIds: Set<String>): List<UhFileItem> =
        values
            .filter { isDisplayableItem(it.status) }
            .sortedByDescending { it.createdTime }
            .distinctBy { Triple(it.fileName, it.status, it.directoryPath) }
            .map { it.toFileItem(it.id in waitingIds) }

    private fun isDisplayableItem(status: DownloadState.Status) = status != DownloadState.Status.CANCELLED

    private suspend fun DownloadState.toFileItem(isWaitingForNetwork: Boolean): UhFileItem {
        val mappedStatus = if (
            isWaitingForNetwork &&
            (status == DownloadState.Status.PAUSED ||
                status == DownloadState.Status.FAILED ||
                status == DownloadState.Status.INITIATED)
        ) {
            UhFileItem.Status.WaitingForNetwork(progress = progress)
        } else {
            status.toFileItemStatus(progress = progress)
        }
        return UhFileItem(
            id = id,
            url = url,
            fileName = fileName,
            filePath = filePath,
            directoryPath = directoryPath,
            displayedShortUrl = try {
                android.net.Uri.parse(url).host ?: ""
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                ""
            },
            contentType = contentType,
            status = mappedStatus,
            timeCategory = categorizeGroup(epochMillis = createdTime, status = status),
            description = fileItemDescriptionProvider.getDescription(downloadState = this),
        )
    }

    private fun DownloadState.Status.toFileItemStatus(
        @FloatRange(from = 0.0, to = 1.0) progress: Float?
    ): UhFileItem.Status =
        when (this) {
            DownloadState.Status.INITIATED -> UhFileItem.Status.Initiated
            DownloadState.Status.DOWNLOADING -> UhFileItem.Status.Downloading(progress = progress)
            DownloadState.Status.PAUSED -> UhFileItem.Status.Paused(progress = progress)
            DownloadState.Status.CANCELLED -> UhFileItem.Status.Cancelled
            DownloadState.Status.FAILED -> UhFileItem.Status.Failed
            DownloadState.Status.COMPLETED -> UhFileItem.Status.Completed
        }

    private fun categorizeGroup(epochMillis: Long, status: DownloadState.Status): TimeCategory {
        if (isDisplayableItem(status) && status != DownloadState.Status.COMPLETED) {
            return TimeCategory.IN_PROGRESS
        }

        val currentDate = dateTimeProvider.currentLocalDate()
        val inputDate = Instant.ofEpochMilli(epochMillis).atZone(dateTimeProvider.currentZoneId()).toLocalDate()

        return when {
            inputDate.isEqual(currentDate) -> TimeCategory.TODAY
            inputDate.isEqual(currentDate.minusDays(1)) -> TimeCategory.YESTERDAY
            inputDate.isAfter(currentDate.minusDays(NUM_DAYS_IN_LAST_7_DAYS_PERIOD)) -> TimeCategory.LAST_7_DAYS
            inputDate.isAfter(currentDate.minusDays(NUM_DAYS_IN_LAST_30_DAYS_PERIOD)) -> TimeCategory.LAST_30_DAYS
            else -> TimeCategory.OLDER
        }
    }

    companion object {
        private const val NUM_DAYS_IN_LAST_7_DAYS_PERIOD = 7L
        private const val NUM_DAYS_IN_LAST_30_DAYS_PERIOD = 30L
    }
}

// --- Section: UhDownloadUIRenameMiddleware ---

class UhDownloadUIRenameMiddleware(
    private val applicationContext: Context,
    private val browserStore: BrowserStore,
    private val scope: CoroutineScope,
    private val downloadFileUtils: DownloadFileUtils,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) : Middleware<UhDownloadUIState, UhDownloadUIAction> {

    override fun invoke(
        store: Store<UhDownloadUIState, UhDownloadUIAction>,
        next: (UhDownloadUIAction) -> Unit,
        action: UhDownloadUIAction,
    ) {
        next(action)

        when (action) {
            is UhDownloadUIAction.RenameFileConfirmed -> processFileRenaming(store, action.item, action.newName)
            is UhDownloadUIAction.FileExtensionChangedByUser -> {
                val previousName = action.item.fileName ?: return
                val originalExtension = File(previousName.trim()).extension.lowercase()
                val proposedExtension = File(action.newName.trim()).extension.lowercase()

                if (proposedExtension != originalExtension && store.state.itemToChangeExtension?.fileName == null) {
                    store.dispatch(UhDownloadUIAction.ShowChangeFileExtensionDialog(action.item))
                } else {
                    store.dispatch(UhDownloadUIAction.CloseChangeFileExtensionDialog)
                    store.dispatch(UhDownloadUIAction.RenameFileConfirmed(action.item, action.newName))
                }
            }
            else -> {}
        }
    }

    private suspend fun dispatchAction(
        uiStore: Store<UhDownloadUIState, UhDownloadUIAction>,
        action: UhDownloadUIAction,
    ) = withContext(mainDispatcher) { uiStore.dispatch(action) }

    private fun processFileRenaming(
        uiStore: Store<UhDownloadUIState, UhDownloadUIAction>,
        item: UhFileItem,
        newName: String,
    ) {
        scope.launch {
            val download = browserStore.state.downloads[item.id]
            val currentName = download?.fileName

            if (download == null || currentName.isNullOrBlank()) {
                dispatchAction(uiStore, UhDownloadUIAction.RenameFileFailed(UhRenameFileError.CannotRename))
                return@launch
            }

            val newNameTrimmed = newName.trim()
            getRenameConflictError(download.directoryPath, currentName, newNameTrimmed)?.let { error ->
                dispatchAction(uiStore, UhDownloadUIAction.RenameFileFailed(error))
                return@launch
            }

            val attemptFileRename = if (download.directoryPath.startsWith("content://")) {
                DownloadLocationResolver.renameSafFile(applicationContext, download.directoryPath, download.fileName, newNameTrimmed)
            } else {
                downloadFileUtils.renameFile(
                    directoryPath = download.directoryPath,
                    oldName = download.fileName,
                    newName = newNameTrimmed,
                )
            }

            if (!attemptFileRename) {
                UHLog.w("download_warn", "Rename failed for ${download.fileName} -> $newNameTrimmed")
                dispatchAction(uiStore, UhDownloadUIAction.RenameFileFailed(UhRenameFileError.CannotRename))
                return@launch
            } else {
                dispatchAction(uiStore, UhDownloadUIAction.RenameFileDismissed)
            }

            withContext(mainDispatcher) {
                val updated = download.copy(fileName = newNameTrimmed)
                browserStore.dispatch(DownloadAction.UpdateDownloadAction(updated))
            }
        }
    }

    private fun getRenameConflictError(
        directoryPath: String,
        currentName: String,
        newName: String,
    ): UhRenameFileError? {
        val exists = if (directoryPath.startsWith("content://")) {
            DownloadLocationResolver.safFileExists(applicationContext, directoryPath, newName)
        } else {
            downloadFileUtils.fileExists(directoryPath, newName)
        }
        if (exists) {
            return if (newName.equals(currentName, ignoreCase = true)) {
                UhRenameFileError.CaseOnlyNameChange(newName)
            } else {
                UhRenameFileError.NameAlreadyExists(newName)
            }
        }
        return null
    }
}

// --- Section: UhFileItemDescriptionProvider ---

interface UhFileItemDescriptionProvider {
    suspend fun getDescription(downloadState: DownloadState): String
}

class UhDefaultFileItemDescriptionProvider(
    private val context: Context,
    private val fileSizeFormatter: UhFileSizeFormatter,
    private val downloadEstimator: UhDownloadEstimator,
    private val isWaitingForNetwork: (String) -> Boolean = { false },
) : UhFileItemDescriptionProvider {

    override suspend fun getDescription(downloadState: DownloadState): String {
        if (isWaitingForNetwork(downloadState.id) &&
            (downloadState.status == DownloadState.Status.PAUSED ||
                downloadState.status == DownloadState.Status.FAILED ||
                downloadState.status == DownloadState.Status.INITIATED)
        ) {
            val contentLength = downloadState.contentLength?.takeIf { it > 0 }
            val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
            return if (contentLength == null) {
                context.getString(R.string.download_item_waiting_for_network_unknown_size, copied)
            } else {
                context.getString(
                    R.string.download_item_waiting_for_network_description,
                    copied,
                    fileSizeFormatter.formatSizeInBytes(contentLength)
                )
            }
        }

        return when (downloadState.status) {
            DownloadState.Status.COMPLETED -> {
                val formattedContentLength = fileSizeFormatter.formatSizeInBytes(downloadState.contentLength ?: 0)
                val shortenedUrl = try { android.net.Uri.parse(downloadState.url).host ?: "" } catch (_: Exception) { "" }
                listOf(formattedContentLength, shortenedUrl).filter { it.isNotEmpty() }.joinToString(" • ")
            }
            DownloadState.Status.FAILED -> context.getString(R.string.download_item_status_failed)
            DownloadState.Status.CANCELLED -> ""
            DownloadState.Status.PAUSED -> {
                val contentLength = downloadState.contentLength?.takeIf { it > 0 }
                val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
                if (contentLength == null) {
                    context.getString(R.string.download_item_paused_description_unknown_total_size, copied)
                } else {
                    context.getString(
                        R.string.download_item_paused_description,
                        copied,
                        fileSizeFormatter.formatSizeInBytes(contentLength)
                    )
                }
            }
            DownloadState.Status.INITIATED -> context.getString(R.string.download_item_in_progress_description_preparing)
            DownloadState.Status.DOWNLOADING -> {
                val contentLength = downloadState.contentLength?.takeIf { it > 0 }
                val copied = fileSizeFormatter.formatSizeInBytes(downloadState.currentBytesCopied)
                val speedBps = downloadEstimator.currentSpeedBytesPerSec(
                    downloadId = downloadState.id,
                    startTime = downloadState.createdTime,
                    bytesDownloaded = downloadState.currentBytesCopied,
                )
                val speedText = speedBps?.takeIf { it > 0L }?.let { "${fileSizeFormatter.formatSizeInBytes(it)}/s" }
                if (contentLength == null) {
                    listOfNotNull(copied, speedText).joinToString(" • ")
                } else {
                    val total = fileSizeFormatter.formatSizeInBytes(contentLength)
                    val estimatedSecsRemaining = downloadEstimator.estimatedRemainingTime(
                        downloadId = downloadState.id,
                        startTime = downloadState.createdTime,
                        bytesDownloaded = downloadState.currentBytesCopied,
                        totalBytes = contentLength,
                    )
                    val etaText = estimatedSecsRemaining?.let { "${it.seconds} left" }
                    listOfNotNull("$copied / $total", speedText, etaText).joinToString(" • ")
                }
            }
        }
    }
}
