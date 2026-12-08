package app.harvester.companion.browser

import androidx.compose.runtime.Composable

data class BrowserRenameDownloadState(
    val fileName: String,
    val directoryPath: String,
    val contentSize: Long,
    val onConfirm: (newFileName: String, directoryPath: String, rememberAsDefault: Boolean) -> Unit,
    val onCancel: () -> Unit,
)

sealed class BrowserDownloadAlertState {
    data class AlreadyExists(
        val fileName: String,
        val onOpenExisting: () -> Unit,
        val onDownloadAgain: () -> Unit,
        val onCancel: () -> Unit,
    ) : BrowserDownloadAlertState()

    data class PartialFound(
        val fileName: String,
        val existingBytes: Long,
        val totalBytes: Long?,
        val onResume: () -> Unit,
        val onStartNew: () -> Unit,
        val onCancel: () -> Unit,
    ) : BrowserDownloadAlertState()

    data class InsufficientStorage(
        val fileName: String,
    ) : BrowserDownloadAlertState()
}

@Composable
fun BrowserDownloadAlertDialog(
    state: BrowserDownloadAlertState?,
    onDismiss: () -> Unit,
) {
    if (state == null) return

    when (state) {
        is BrowserDownloadAlertState.AlreadyExists -> {
            BrowserDownloadAlreadyExistsDialog(state = state, onDismiss = onDismiss)
        }
        is BrowserDownloadAlertState.PartialFound -> {
            BrowserDownloadPartialFoundDialog(state = state, onDismiss = onDismiss)
        }
        is BrowserDownloadAlertState.InsufficientStorage -> {
            BrowserDownloadInsufficientStorageDialog(state = state, onDismiss = onDismiss)
        }
    }
}
