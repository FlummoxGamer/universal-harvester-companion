package app.harvester.companion.data.downloads

import androidx.annotation.DrawableRes
import androidx.annotation.FloatRange
import androidx.annotation.StringRes
import app.harvester.companion.R
import app.harvester.companion.data.downloads.UhDownloadUIState.Mode
import mozilla.components.lib.state.Action
import mozilla.components.lib.state.Middleware
import mozilla.components.lib.state.State
import mozilla.components.lib.state.Store

// --- Section: UhDownloadListItem ---

sealed interface UhDownloadListItem

data class UhFileItem(
    val id: String,
    val url: String,
    val fileName: String?,
    val filePath: String,
    val directoryPath: String,
    val displayedShortUrl: String,
    val contentType: String?,
    val status: Status,
    val timeCategory: TimeCategory,
    val description: String,
) : UhDownloadListItem {

    @DrawableRes val icon: Int = getIcon()

    val matchingContentTypeFilter: ContentTypeFilter
        get() = (ContentTypeFilter.interestingContentTypes).first { type -> type.predicate(contentType) }

    val stringToMatchForSearchQuery: String
        get() = "$fileName $displayedShortUrl"

    enum class ContentTypeFilter(
        @param:StringRes val stringRes: Int,
        val predicate: (String?) -> Boolean,
    ) {
        All(
            stringRes = R.string.download_content_type_filter_all,
            predicate = { true },
        ),
        Image(
            stringRes = R.string.download_content_type_filter_image,
            predicate = { it?.startsWith("image/") == true },
        ),
        Video(
            stringRes = R.string.download_content_type_filter_video,
            predicate = { it?.startsWith("video/") == true },
        ),
        Document(
            stringRes = R.string.download_content_type_filter_document,
            predicate = {
                it?.startsWith("text/") == true ||
                    it in
                        listOf(
                            "application/vnd.ms-excel",
                            "application/msword",
                            "application/vnd.ms-powerpoint",
                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                            "application/vnd.oasis.opendocument.text",
                            "application/vnd.oasis.opendocument.spreadsheet",
                            "application/vnd.oasis.opendocument.presentation",
                            "application/pdf",
                            "application/rtf",
                            "application/epub+zip",
                            "application/vnd.amazon.ebook",
                            "application/xml",
                            "application/json",
                            "application/vnd.apple.keynote",
                            "application/x-abiword",
                        )
            },
        ),
        Other(
            stringRes = R.string.download_content_type_filter_other_1,
            predicate = { !Image.predicate(it) && !Video.predicate(it) && !Document.predicate(it) },
        );

        companion object {
            val interestingContentTypes = entries - All
        }
    }

    sealed interface Status {
        data object Initiated : Status
        data class Downloading(@param:FloatRange(from = 0.0, to = 1.0) val progress: Float?) : Status
        data class Paused(@param:FloatRange(from = 0.0, to = 1.0) val progress: Float?) : Status
        data class WaitingForNetwork(@param:FloatRange(from = 0.0, to = 1.0) val progress: Float?) : Status
        data object Cancelled : Status
        data object Failed : Status
        data object Completed : Status
    }
}

data class UhHeaderItem(val timeCategory: TimeCategory) : UhDownloadListItem

enum class TimeCategory(@param:StringRes val stringRes: Int) {
    IN_PROGRESS(R.string.download_header_in_progress),
    TODAY(R.string.download_time_period_today),
    YESTERDAY(R.string.download_time_period_yesterday),
    LAST_7_DAYS(R.string.download_time_period_last_7_days),
    LAST_30_DAYS(R.string.download_time_period_last_30_days),
    OLDER(R.string.download_time_period_older),
}

// --- Section: UhFileItemToIconMapper ---

@DrawableRes
fun UhFileItem.getIcon(): Int {
    return contentType?.let { contentType ->
        getIconFromContentType(contentType)
    } ?: getIconCornerCases(fileName)
}

private fun getIconFromContentType(contentType: String): Int? {
    return when {
        contentType.contains("image/") -> R.drawable.uh_ic_file_image_24
        contentType.contains("audio/") -> R.drawable.uh_ic_file_audio_24
        contentType.contains("video/") -> R.drawable.uh_ic_file_video_24
        contentType.contains("application/") -> checkForApplicationArchiveSubtypes(contentType)
        contentType.contains("text/") -> R.drawable.uh_ic_file_document_24
        else -> null
    }
}

private fun checkForApplicationArchiveSubtypes(contentType: String): Int? {
    return when {
        contentType.contains("rar") -> R.drawable.uh_ic_file_archive_24
        contentType.contains("zip") -> R.drawable.uh_ic_file_archive_24
        contentType.contains("7z") -> R.drawable.uh_ic_file_archive_24
        contentType.contains("tar") -> R.drawable.uh_ic_file_archive_24
        contentType.contains("freearc") -> R.drawable.uh_ic_file_archive_24
        contentType.contains("octet-stream") -> null
        contentType.contains("vnd.android.package-archive") -> R.drawable.uh_ic_file_apk_24
        else -> R.drawable.uh_ic_file_document_24
    }
}

private fun getIconCornerCases(fileName: String?): Int {
    val lower = fileName?.lowercase().orEmpty()
    return when {
        lower.endsWith(".apk") -> R.drawable.uh_ic_file_apk_24
        lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z") || lower.endsWith(".tar") -> R.drawable.uh_ic_file_archive_24
        lower.endsWith(".pdf") || lower.endsWith(".doc") || lower.endsWith(".docx") || lower.endsWith(".txt") -> R.drawable.uh_ic_file_document_24
        lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm") -> R.drawable.uh_ic_file_video_24
        lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".flac") || lower.endsWith(".m4a") -> R.drawable.uh_ic_file_audio_24
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".gif") -> R.drawable.uh_ic_file_image_24
        else -> R.drawable.uh_ic_file_generic_24
    }
}

// --- Section: UhDownloadUIAction ---

sealed interface UhDownloadUIAction : Action {
    data object Init : UhDownloadUIAction
    data object ExitEditMode : UhDownloadUIAction
    data class AddItemForRemoval(val item: UhFileItem) : UhDownloadUIAction
    data object AddAllItemsForRemoval : UhDownloadUIAction
    data class RemoveItemForRemoval(val item: UhFileItem) : UhDownloadUIAction
    data class AddPendingDeletionSet(val items: Set<UhFileItem>, val removeFromDisk: Boolean) : UhDownloadUIAction
    data object UndoPendingDeletion : UhDownloadUIAction
    data class UndoPendingDeletionSet(val itemIds: Set<String>) : UhDownloadUIAction
    data object FileItemDeletedSuccessfully : UhDownloadUIAction
    data class UpdateFileItems(val items: List<UhFileItem>) : UhDownloadUIAction
    data class ContentTypeSelected(val contentTypeFilter: UhFileItem.ContentTypeFilter) : UhDownloadUIAction
    data class ShareUrlClicked(val url: String) : UhDownloadUIAction
    data class ShareFileClicked(val directoryPath: String, val fileName: String?, val contentType: String?) : UhDownloadUIAction
    data class RenameFileClicked(val item: UhFileItem) : UhDownloadUIAction
    data class RenameFileConfirmed(val item: UhFileItem, val newName: String) : UhDownloadUIAction
    data object RenameFileDismissed : UhDownloadUIAction
    data class FileExtensionChangedByUser(val item: UhFileItem, val newName: String) : UhDownloadUIAction
    data class ShowChangeFileExtensionDialog(val item: UhFileItem) : UhDownloadUIAction
    data object CloseChangeFileExtensionDialog : UhDownloadUIAction
    data class RenameFileFailed(val error: UhRenameFileError) : UhDownloadUIAction
    data object RenameFileFailureDismissed : UhDownloadUIAction
    data class SearchQueryEntered(val searchQuery: String) : UhDownloadUIAction
    data object SearchBarVisibilityRequest : UhDownloadUIAction
    data object SearchBarDismissRequest : UhDownloadUIAction
    data object ClearAllClicked : UhDownloadUIAction
    data class PauseDownload(val downloadId: String) : UhDownloadUIAction
    data class ResumeDownload(val downloadId: String) : UhDownloadUIAction
    data class RetryDownload(val downloadId: String) : UhDownloadUIAction
    object SettingsIconClicked : UhDownloadUIAction
    object NavigationIconClicked : UhDownloadUIAction
    data class RequestDeleteMultiple(val items: Set<UhFileItem>) : UhDownloadUIAction
    data class RequestDelete(val item: UhFileItem, val isSwipe: Boolean = false) : UhDownloadUIAction
    data class CancelDownload(val downloadId: String) : UhDownloadUIAction
    data class ShowDeleteDialog(val items: Set<UhFileItem>) : UhDownloadUIAction
    data object DismissDeleteDialog : UhDownloadUIAction
    data class ShowMultiSelectDeleteDialog(val items: Set<UhFileItem>) : UhDownloadUIAction
    data class ConfirmMultiSelectDelete(val items: Set<UhFileItem>) : UhDownloadUIAction
}

sealed interface UhRenameFileError {
    data class NameAlreadyExists(val proposedFileName: String) : UhRenameFileError
    data class CaseOnlyNameChange(val proposedFileName: String) : UhRenameFileError
    data object InvalidFileName : UhRenameFileError
    data object CannotRename : UhRenameFileError
}

// --- Section: UhDownloadUIState ---

data class UhDownloadUIState(
    val items: List<UhFileItem>,
    val mode: Mode,
    val pendingDeletionIds: Set<String>,
    val unconfirmedDeletionIds: Set<String> = emptySet(),
    val searchQuery: String = "",
    val fileToRename: UhFileItem? = null,
    val renameFileError: UhRenameFileError? = null,
    val isChangeFileExtensionDialogVisible: Boolean = false,
    val itemToChangeExtension: UhFileItem? = null,
    val dialogState: DialogState = DialogState.None,
    val deletionSnackbarState: SnackbarState = SnackbarState.None,
    private val isSearchFieldRequested: Boolean = false,
    private val userSelectedContentTypeFilter: UhFileItem.ContentTypeFilter = UhFileItem.ContentTypeFilter.All,
) : State {

    private val visibleItems = items.filter {
        it.id !in pendingDeletionIds && it.id !in unconfirmedDeletionIds
    }
    
    val selectedContentTypeFilter: UhFileItem.ContentTypeFilter
        get() {
            val selectedTypeContainsItems =
                visibleItems
                    .filter {
                        userSelectedContentTypeFilter == UhFileItem.ContentTypeFilter.All ||
                            it.status == UhFileItem.Status.Completed
                    }
                    .any { download -> userSelectedContentTypeFilter.predicate(download.contentType) }

            return if (selectedTypeContainsItems) userSelectedContentTypeFilter else UhFileItem.ContentTypeFilter.All
        }

    val itemsMatchingFilters =
        visibleItems
            .filter {
                selectedContentTypeFilter == UhFileItem.ContentTypeFilter.All || it.status == UhFileItem.Status.Completed
            }
            .filter { selectedContentTypeFilter.predicate(it.contentType) }
            .filter { it.stringToMatchForSearchQuery.contains(searchQuery, ignoreCase = true) }

    private val itemsToDisplay: List<UhDownloadListItem> =
        itemsMatchingFilters
            .groupBy { it.timeCategory }
            .toSortedMap()
            .flatMap { (createdTime, fileItems) ->
                listOf(UhHeaderItem(createdTime)) + fileItems
            }

    private val matchingFilters: List<UhFileItem.ContentTypeFilter> =
        visibleItems
            .filter { it.status == UhFileItem.Status.Completed }
            .map { it.matchingContentTypeFilter }
            .distinct()
            .sorted()

    val filtersToDisplay: List<UhFileItem.ContentTypeFilter> =
        if (matchingFilters.size > 1) {
            listOf(UhFileItem.ContentTypeFilter.All) + matchingFilters
        } else {
            emptyList()
        }

    val itemsState: ItemsState =
        when {
            itemsToDisplay.isEmpty() && searchQuery.isNotEmpty() -> ItemsState.NoSearchResults
            itemsToDisplay.isEmpty() -> ItemsState.NoItems
            else -> ItemsState.Items(itemsToDisplay)
        }

    val isSearchFieldVisible: Boolean get() = isSearchFieldRequested && mode is Mode.Normal
    val isSearchIconVisible: Boolean get() = visibleItems.isNotEmpty() && !isSearchFieldVisible && mode is Mode.Normal
    val isSettingsIconVisible: Boolean get() = !isSearchFieldVisible && mode is Mode.Normal
    val isBackHandlerEnabled: Boolean get() = isSearchFieldRequested || mode is Mode.Editing

    companion object {
        val INITIAL = UhDownloadUIState(
            items = emptyList(),
            mode = Mode.Normal,
            pendingDeletionIds = emptySet(),
            unconfirmedDeletionIds = emptySet(),
            userSelectedContentTypeFilter = UhFileItem.ContentTypeFilter.All,
        )
    }

    sealed interface ItemsState {
        data object NoItems : ItemsState
        data object NoSearchResults : ItemsState
        data class Items(val items: List<UhDownloadListItem>) : ItemsState
    }

    sealed class Mode {
        open val selectedItems = emptySet<UhFileItem>()
        data object Normal : Mode()
        data class Editing(override val selectedItems: Set<UhFileItem>) : Mode()
    }

    sealed interface SnackbarState {
        data object None : SnackbarState
        data class UndoDeletion(val items: Set<UhFileItem>) : SnackbarState
    }

    sealed interface DialogState {
        data object None : DialogState
        data class DeleteConfirmation(val items: Set<UhFileItem>) : DialogState
        data class MultiSelectDeleteConfirmation(val items: Set<UhFileItem>) : DialogState
    }
}

// --- Section: UhDownloadUIStore ---

class UhDownloadUIStore(
    initialState: UhDownloadUIState,
    middleware: List<Middleware<UhDownloadUIState, UhDownloadUIAction>> = emptyList(),
) : Store<UhDownloadUIState, UhDownloadUIAction>(
    initialState = initialState,
    reducer = ::downloadStateReducer,
    middleware = middleware,
) {
    init {
        dispatch(UhDownloadUIAction.Init)
    }
}

private fun downloadStateReducer(
    state: UhDownloadUIState,
    action: UhDownloadUIAction,
): UhDownloadUIState {
    return when (action) {
        is UhDownloadUIAction.AddItemForRemoval -> state.copy(mode = Mode.Editing(state.mode.selectedItems + action.item))
        is UhDownloadUIAction.AddAllItemsForRemoval -> {
            state.copy(mode = Mode.Editing(selectedItems = state.itemsMatchingFilters.filter { it.status == UhFileItem.Status.Completed }.toSet()))
        }
        is UhDownloadUIAction.RemoveItemForRemoval -> {
            val selected = state.mode.selectedItems - action.item
            state.copy(mode = if (selected.isEmpty()) Mode.Normal else Mode.Editing(selected))
        }
        is UhDownloadUIAction.ExitEditMode -> state.copy(mode = Mode.Normal)
        is UhDownloadUIAction.AddPendingDeletionSet ->
            state.copy(
                pendingDeletionIds = state.pendingDeletionIds + action.items.map { it.id }.toSet(),
                deletionSnackbarState = UhDownloadUIState.SnackbarState.UndoDeletion(action.items),
                dialogState = UhDownloadUIState.DialogState.None,
                mode = Mode.Normal,
                unconfirmedDeletionIds = state.unconfirmedDeletionIds - action.items.map { it.id }.toSet(),
            )
        is UhDownloadUIAction.UndoPendingDeletionSet ->
            state.copy(
                pendingDeletionIds = state.pendingDeletionIds - action.itemIds,
                deletionSnackbarState = UhDownloadUIState.SnackbarState.None,
            )
        is UhDownloadUIAction.UpdateFileItems -> state.copy(items = action.items)
        is UhDownloadUIAction.ContentTypeSelected -> state.copy(userSelectedContentTypeFilter = action.contentTypeFilter)
        is UhDownloadUIAction.FileItemDeletedSuccessfully -> state.copy(deletionSnackbarState = UhDownloadUIState.SnackbarState.None)
        is UhDownloadUIAction.SearchQueryEntered -> state.copy(searchQuery = action.searchQuery)
        UhDownloadUIAction.Init -> state
        is UhDownloadUIAction.ShareUrlClicked -> state
        is UhDownloadUIAction.ShareFileClicked -> state
        is UhDownloadUIAction.RenameFileClicked -> state.copy(fileToRename = action.item)
        is UhDownloadUIAction.RenameFileConfirmed -> state
        is UhDownloadUIAction.RenameFileDismissed ->
            state.copy(
                fileToRename = null,
                renameFileError = null,
                isChangeFileExtensionDialogVisible = false,
                itemToChangeExtension = null,
            )
        is UhDownloadUIAction.RenameFileFailed -> state.copy(renameFileError = action.error)
        is UhDownloadUIAction.RenameFileFailureDismissed -> state.copy(renameFileError = null)
        is UhDownloadUIAction.FileExtensionChangedByUser -> state
        is UhDownloadUIAction.ShowChangeFileExtensionDialog ->
            state.copy(
                isChangeFileExtensionDialogVisible = true,
                itemToChangeExtension = action.item,
            )
        is UhDownloadUIAction.CloseChangeFileExtensionDialog -> state.copy(isChangeFileExtensionDialogVisible = false)
        is UhDownloadUIAction.UndoPendingDeletion -> state
        is UhDownloadUIAction.PauseDownload -> state
        is UhDownloadUIAction.ResumeDownload -> state
        is UhDownloadUIAction.RetryDownload -> state
        is UhDownloadUIAction.CancelDownload ->
            state.copy(
                unconfirmedDeletionIds = state.unconfirmedDeletionIds - action.downloadId,
                pendingDeletionIds = state.pendingDeletionIds - action.downloadId,
            )
        is UhDownloadUIAction.NavigationIconClicked -> state
        is UhDownloadUIAction.SettingsIconClicked -> state
        is UhDownloadUIAction.RequestDeleteMultiple -> state
        is UhDownloadUIAction.RequestDelete ->
            if (action.isSwipe) state.copy(unconfirmedDeletionIds = state.unconfirmedDeletionIds + action.item.id) else state
        is UhDownloadUIAction.ShowDeleteDialog -> state.copy(dialogState = UhDownloadUIState.DialogState.DeleteConfirmation(action.items))
        is UhDownloadUIAction.DismissDeleteDialog -> {
            val itemsToRestore =
                when (val dialogState = state.dialogState) {
                    is UhDownloadUIState.DialogState.DeleteConfirmation -> dialogState.items
                    is UhDownloadUIState.DialogState.MultiSelectDeleteConfirmation -> dialogState.items
                    else -> emptySet()
                }.map { it.id }.toSet()
            state.copy(
                dialogState = UhDownloadUIState.DialogState.None,
                unconfirmedDeletionIds = state.unconfirmedDeletionIds - itemsToRestore,
            )
        }
        is UhDownloadUIAction.SearchBarDismissRequest ->
            state.copy(
                isSearchFieldRequested = false,
                searchQuery = "",
            )
        is UhDownloadUIAction.SearchBarVisibilityRequest -> state.copy(isSearchFieldRequested = true)
        is UhDownloadUIAction.ClearAllClicked -> state
        is UhDownloadUIAction.ShowMultiSelectDeleteDialog -> state.copy(dialogState = UhDownloadUIState.DialogState.MultiSelectDeleteConfirmation(items = action.items))
        is UhDownloadUIAction.ConfirmMultiSelectDelete ->
            state.copy(
                dialogState = UhDownloadUIState.DialogState.None,
                unconfirmedDeletionIds = state.unconfirmedDeletionIds - action.items.map { it.id }.toSet(),
            )
    }
}
