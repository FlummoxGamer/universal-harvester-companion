package app.harvester.companion.search.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.UhSearchListItem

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
                        painter = painterResource(id = R.drawable.uh_ic_delete_24),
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
 * Long-press context action sheet for Search Window history & recent search items.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchItemActionSheet(
    item: UhSearchListItem,
    onDismiss: () -> Unit,
    onOpenNewTab: (target: String, isPrivate: Boolean) -> Unit,
    onEditQuery: (String) -> Unit,
    onDelete: (UhSearchListItem) -> Unit,
) {
    val context = LocalContext.current
    val (title, subtitle, target, isUrl) = when (item) {
        is UhSearchListItem.History -> Quad(item.title, item.url, item.url, true)
        is UhSearchListItem.Suggestion -> Quad(item.title, "Recent search", item.title, false)
        else -> return
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )

            SheetActionRow(
                iconRes = R.drawable.uh_ic_plus_24,
                label = "Open in new tab",
                onClick = {
                    onDismiss()
                    onOpenNewTab(target, false)
                },
            )
            SheetActionRow(
                iconRes = R.drawable.uh_ic_private_mode_24,
                label = "Open in private tab",
                onClick = {
                    onDismiss()
                    onOpenNewTab(target, true)
                },
            )
            SheetActionRow(
                iconRes = R.drawable.uh_ic_edit_24,
                label = if (isUrl) "Edit URL in search bar" else "Edit in search bar",
                onClick = {
                    onDismiss()
                    onEditQuery(target)
                },
            )
            SheetActionRow(
                iconRes = R.drawable.uh_ic_copy_24,
                label = if (isUrl) "Copy clean link" else "Copy search term",
                onClick = {
                    val textToCopy = if (isUrl) {
                        UhShieldEngine.cleanTrackingUrl(target, stripTrackers = true, deAmp = true)
                    } else target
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
            SheetActionRow(
                iconRes = R.drawable.uh_ic_share_24,
                label = "Share",
                onClick = {
                    val shareText = if (isUrl) {
                        UhShieldEngine.cleanTrackingUrl(target, stripTrackers = true, deAmp = true)
                    } else target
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
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )

            SheetActionRow(
                iconRes = R.drawable.uh_ic_delete_24,
                label = "Delete from history",
                tint = MaterialTheme.colorScheme.error,
                onClick = {
                    onDismiss()
                    onDelete(item)
                },
            )
            SheetActionRow(
                iconRes = R.drawable.uh_ic_close_24,
                label = "Cancel",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onDismiss,
            )
        }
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

@Composable
private fun SheetActionRow(
    iconRes: Int,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private data class Quad(val first: String, val second: String, val third: String, val fourth: Boolean)
