package app.harvester.companion.browser

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.harvester.companion.R
import app.harvester.companion.UHLog
import app.harvester.companion.core.downloads.DownloadLocationResolver
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.downloads.RenameAndChangeLocationDialogContent
import app.harvester.companion.downloads.RenameAndChangeLocationDialogState
import app.harvester.companion.settings.downloads.DefaultAndroidFileUtils
import app.harvester.companion.settings.downloads.DefaultDownloadLocationFormatter

// --- Section: BrowserDownloadDialogs ---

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

// --- Section: BrowserDownloadRenameDialog ---

@Composable
fun BrowserRenameDownloadDialog(
    state: BrowserRenameDownloadState?,
    onDismiss: () -> Unit,
) {
    if (state == null) return

    val context = LocalContext.current
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val formatter = remember(context) { DefaultDownloadLocationFormatter(DefaultAndroidFileUtils(context)) }
    val sizeFormatter = remember(context) { UhDefaultFileSizeFormatter(context) }

    var dialogState by remember(state) {
        val initialDir = state.directoryPath.ifBlank { DownloadLocationResolver.resolveTargetDirectory(context) }
        mutableStateOf(
            RenameAndChangeLocationDialogState(
                fileName = state.fileName,
                directoryPath = initialDir,
                rememberAsDefault = false,
            ),
        )
    }
    var actionHandled by remember(state) { mutableStateOf(false) }

    val directoryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val safeUri = uri ?: return@rememberLauncherForActivityResult
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            context.applicationContext.contentResolver.takePersistableUriPermission(safeUri, flags)
        } catch (e: SecurityException) {
            UHLog.throwable("download_error", "Failed to take persistable URI permission in download prompt", e)
        }
        dialogState = dialogState.copy(directoryPath = safeUri.toString())
    }

    val friendlyPath = remember(dialogState.directoryPath) {
        try {
            formatter.getFriendlyPath(dialogState.directoryPath)
        } catch (_: Exception) {
            if (dialogState.directoryPath.startsWith("content://")) {
                val seg = Uri.parse(dialogState.directoryPath).lastPathSegment?.substringAfterLast(':')
                if (!seg.isNullOrBlank()) seg else "Selected folder"
            } else {
                dialogState.directoryPath.substringAfterLast('/').ifBlank { "Downloads" }
            }
        }
    }

    val title = if (state.contentSize > 0L) {
        stringResource(
            R.string.download_rename_and_change_location_dialog_title,
            sizeFormatter.formatSizeInBytes(state.contentSize),
        )
    } else {
        stringResource(R.string.download_rename_and_change_location_dialog_title_with_unknown_size)
    }

    Dialog(
        onDismissRequest = {
            if (actionHandled) return@Dialog
            actionHandled = true
            onDismiss()
            state.onCancel()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(if (isLandscape) 0.72f else 0.90f)
                .widthIn(max = if (isLandscape) 420.dp else 360.dp),
        ) {
            key(state) {
                RenameAndChangeLocationDialogContent(
                    dialogState = dialogState,
                    friendlyPath = friendlyPath,
                    title = title,
                    onFileNameChange = { newFileName ->
                        dialogState = dialogState.copy(fileName = newFileName)
                    },
                    onRememberChange = { rememberDefault ->
                        dialogState = dialogState.copy(rememberAsDefault = rememberDefault)
                    },
                    onDirectorySelect = {
                        try {
                            directoryLauncher.launch(null)
                        } catch (e: ActivityNotFoundException) {
                            UHLog.throwable("download_error", "No folder picker available", e)
                            Toast.makeText(
                                context,
                                R.string.preferences_downloads_no_folder_picker_available,
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    },
                    onConfirm = {
                        if (actionHandled) return@RenameAndChangeLocationDialogContent
                        actionHandled = true
                        val finalName = dialogState.fileName
                        val finalDir = dialogState.directoryPath
                        val rememberDefault = dialogState.rememberAsDefault
                        onDismiss()
                        state.onConfirm(finalName, finalDir, rememberDefault)
                    },
                    onCancel = {
                        if (actionHandled) return@RenameAndChangeLocationDialogContent
                        actionHandled = true
                        onDismiss()
                        state.onCancel()
                    },
                )
            }
        }
    }
}
