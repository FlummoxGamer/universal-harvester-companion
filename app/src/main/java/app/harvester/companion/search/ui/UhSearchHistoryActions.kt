package app.harvester.companion.search.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.UhSearchListItem
import app.harvester.companion.theme.UhIconId

/**
 * Wraps deletable history and recent-search rows with Material 3 swipe-left-to-delete gesture.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeToDeleteSearchRow(
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    val dismissState = rememberSwipeToDismissBoxState()

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            onDelete()
            dismissState.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.errorContainer)
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Delete",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_DELETE_24),
                        contentDescription = "Delete",
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        content = {
            Box(modifier = Modifier.background(MaterialTheme.colorScheme.background)) {
                content()
            }
        },
    )
}

/**
 * Compact anchored popup menu for Search Window history & recent search items.
 */
@Composable
internal fun SearchItemActionPopupMenu(
    item: UhSearchListItem,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onOpenNewTab: (target: String, isPrivate: Boolean) -> Unit,
    onEditQuery: (String) -> Unit,
    onDelete: (UhSearchListItem) -> Unit,
) {
    val context = LocalContext.current
    val (title, target, isUrl) = when (item) {
        is UhSearchListItem.History -> Triple(item.title.ifBlank { item.url }, item.url, true)
        is UhSearchListItem.Suggestion -> Triple(item.title, item.title, false)
        else -> return
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(16.dp, (-6).dp),
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.widthIn(min = 216.dp, max = 272.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(bottom = 4.dp),
        )
        DropdownMenuItem(
            text = { Text("Open in new tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_PLUS_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onOpenNewTab(target, false)
            },
        )
        DropdownMenuItem(
            text = { Text("Open in private tab", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_PRIVATE_MODE_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onOpenNewTab(target, true)
            },
        )
        DropdownMenuItem(
            text = { Text(if (isUrl) "Edit URL" else "Edit in search bar", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_EDIT_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onEditQuery(target)
            },
        )
        DropdownMenuItem(
            text = { Text(if (isUrl) "Copy link" else "Copy query", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_COPY_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                val textToCopy = if (isUrl) {
                    UhShieldEngine.cleanTrackingUrl(target, stripTrackers = true, deAmp = true)
                } else {
                    target
                }
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("Search item", textToCopy))
                    Toast.makeText(
                        context,
                        if (isUrl && textToCopy != target) "Clean link copied" else "Copied",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text("Share", fontSize = 14.sp, fontWeight = FontWeight.Medium) },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_SHARE_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                val shareText = if (isUrl) {
                    UhShieldEngine.cleanTrackingUrl(target, stripTrackers = true, deAmp = true)
                } else {
                    target
                }
                runCatching {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share"))
                }
                onDismiss()
            },
        )
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(vertical = 4.dp),
        )
        DropdownMenuItem(
            text = {
                Text(
                    "Delete",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.error,
                )
            },
            leadingIcon = {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_DELETE_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onDelete(item)
            },
        )
    }
}

@Composable
internal fun ClearHistorySectionDialog(
    clearKind: SearchHeaderClearKind,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val (title, body) = when (clearKind) {
        SearchHeaderClearKind.RECENT_SEARCHES ->
            "Clear recent searches?" to "All recent search queries will be removed from your search history."
        SearchHeaderClearKind.HISTORY ->
            "Clear browsing history?" to "All saved browsing history entries will be permanently cleared."
        SearchHeaderClearKind.PRIVATE_SESSION ->
            "Clear private searches?" to "Recent queries from this private session will be cleared."
        SearchHeaderClearKind.NONE -> return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("Clear", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
