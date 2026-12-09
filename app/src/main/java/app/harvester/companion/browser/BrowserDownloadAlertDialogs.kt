package app.harvester.companion.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.harvester.companion.R
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter

@Composable
internal fun BrowserDownloadAlreadyExistsDialog(
    state: BrowserDownloadAlertState.AlreadyExists,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = {
            onDismiss()
            state.onCancel()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.90f)
                .widthIn(max = 380.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text(
                    text = stringResource(R.string.mozac_feature_downloads_again_dialog_title_with_unknown_size),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.mozac_feature_downloads_already_exists_dialog_title, state.fileName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Button(
                        onClick = {
                            onDismiss()
                            state.onOpenExisting()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.mozac_feature_downloads_open_existing_file))
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            state.onDownloadAgain()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.mozac_feature_downloads_dialog_download_again))
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            state.onCancel()
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(text = stringResource(R.string.mozac_feature_downloads_dialog_cancel))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserDownloadPartialFoundDialog(
    state: BrowserDownloadAlertState.PartialFound,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val formatter = remember(context) { UhDefaultFileSizeFormatter(context) }
    val partialText = formatter.formatSizeInBytes(state.existingBytes)
    val totalText = state.totalBytes?.let { formatter.formatSizeInBytes(it) }
    val subtitle = if (totalText != null) {
        "Found an existing partial file for ${state.fileName} ($partialText of $totalText saved). Would you like to resume where you left off or start over from the beginning?"
    } else {
        "Found an existing partial file for ${state.fileName} ($partialText saved). Would you like to resume where you left off or start over from the beginning?"
    }

    Dialog(
        onDismissRequest = {
            onDismiss()
            state.onCancel()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.90f)
                .widthIn(max = 380.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text(
                    text = "Resume Partial Download",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(18.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    Button(
                        onClick = {
                            onDismiss()
                            state.onResume()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Resume Download")
                    }
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            state.onStartNew()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = "Start Over (From 0%)")
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            state.onCancel()
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text(text = stringResource(R.string.mozac_feature_downloads_dialog_cancel))
                    }
                }
            }
        }
    }
}

@Composable
internal fun BrowserDownloadInsufficientStorageDialog(
    state: BrowserDownloadAlertState.InsufficientStorage,
    onDismiss: () -> Unit,
) {
    val rawMessage = stringResource(
        R.string.download_file_has_not_enough_storage_dialog_message,
        state.fileName,
    )
    val cleanPrefix = rawMessage.substringBefore("<b>").replace("</b>", "")
    val cleanSuffix = rawMessage.substringAfter("</b>", "")
    val annotatedMessage = if (rawMessage.contains("<b>") && rawMessage.contains("</b>")) {
        buildAnnotatedString {
            append(cleanPrefix)
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(state.fileName) }
            append(cleanSuffix)
        }
    } else {
        buildAnnotatedString { append(rawMessage.replace("<b>", "").replace("</b>", "")) }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .safeDrawingPadding()
                .fillMaxWidth(0.90f)
                .widthIn(max = 380.dp),
        ) {
            Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                Text(
                    text = stringResource(R.string.download_file_has_not_enough_storage_dialog_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = annotatedMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(text = stringResource(R.string.download_file_has_not_enough_storage_dialog_cancel_button_text))
                    }
                    Spacer(modifier = Modifier.widthIn(min = 8.dp))
                    Button(onClick = onDismiss) {
                        Text(text = stringResource(R.string.download_file_has_not_enough_storage_dialog_confirm_button_text))
                    }
                }
            }
        }
    }
}
