package app.harvester.companion.search.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.search.model.SearchHeaderClearKind
import app.harvester.companion.search.model.SuggestionType
import app.harvester.companion.search.model.UhSearchListItem as Model
import coil.compose.AsyncImage
import app.harvester.companion.theme.UhIconId

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun UhSearchListItem(
    item: Model,
    onSubmit: (String) -> Unit,
    onEditUrl: (String) -> Unit,
    onLongPressHistory: ((Model) -> Unit)? = null,
    isMenuExpanded: Boolean = false,
    onDismissMenu: () -> Unit = {},
    onOpenNewTab: (target: String, isPrivate: Boolean) -> Unit = { target, _ -> onSubmit(target) },
    onDeleteHistoryItem: (Model) -> Unit = {},
    onClearHeader: ((SearchHeaderClearKind) -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current

    when (item) {
        is Model.InstantAnswer -> {
            UhInstantAnswerCard(
                item = item,
                onFillResult = onEditUrl,
            )
        }
        is Model.CurrentTab -> {
            val context = LocalContext.current
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { onSubmit(item.url) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (item.icon != null) {
                        AsyncImage(
                            model = item.icon,
                            contentDescription = null,
                            modifier = Modifier.size(32.dp)
                        )
                    } else {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.IC_GLOBE),
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                    ) {
                        Text(
                            text = item.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.url,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = {
                        try {
                            val cleanUrl = app.harvester.companion.privacy.UhShieldEngine.cleanTrackingUrl(
                                rawUrl = item.url,
                                stripTrackers = true,
                                deAmp = true,
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, cleanUrl)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share"))
                        } catch (e: Exception) {
                            app.harvester.companion.UHLog.throwable("ui_error", "Failed sharing current tab URL", e)
                        }
                    }) {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.UH_IC_SHARE_24),
                            contentDescription = "Share",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(onClick = {
                        try {
                            val cleanUrl = app.harvester.companion.privacy.UhShieldEngine.cleanTrackingUrl(
                                rawUrl = item.url,
                                stripTrackers = true,
                                deAmp = true,
                            )
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (clipboard == null) {
                                app.harvester.companion.UHLog.w("ui_warn", "ClipboardManager unavailable when copying URL.")
                            } else {
                                clipboard.setPrimaryClip(ClipData.newPlainText("URL", cleanUrl))
                                val msg = if (cleanUrl != item.url) "Clean link copied" else "Link copied"
                                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } catch (e: Exception) {
                            app.harvester.companion.UHLog.throwable("ui_error", "Failed copying URL to clipboard", e)
                        }
                    }) {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.UH_IC_COPY_24),
                            contentDescription = "Copy",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(onClick = { onEditUrl(item.url) }) {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.IC_EDIT),
                            contentDescription = "Edit",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        is Model.Header -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = item.title,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (item.clearKind != SearchHeaderClearKind.NONE && onClearHeader != null) {
                    Text(
                        text = "Clear",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onClearHeader(item.clearKind) }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
        is Model.Suggestion -> {
            val canLongPress = item.type == SuggestionType.HISTORY && onLongPressHistory != null
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onSubmit(item.title) },
                            onLongClick = if (canLongPress) {
                                {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onLongPressHistory(item)
                                }
                            } else null,
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val iconRes = when (item.type) {
                        SuggestionType.SEARCH -> UhIconId.UH_IC_SEARCH_24
                        SuggestionType.TRENDING -> UhIconId.UH_IC_TRENDING_24
                        SuggestionType.HISTORY -> UhIconId.IC_HISTORY
                    }
                    Icon(
                        painter = uhIconPainter(id = iconRes),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = item.title,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 16.dp, end = 8.dp)
                    )
                    Icon(
                        painter = uhIconPainter(id = R.drawable.ic_forward),
                        contentDescription = "Fill query",
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onEditUrl(item.title) }
                            .padding(5.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (canLongPress && isMenuExpanded) {
                    SearchItemActionPopupMenu(
                        item = item,
                        expanded = true,
                        onDismiss = onDismissMenu,
                        onOpenNewTab = onOpenNewTab,
                        onEditQuery = onEditUrl,
                        onDelete = onDeleteHistoryItem,
                    )
                }
            }
        }
        is Model.History -> {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = { onSubmit(item.url) },
                            onLongClick = onLongPressHistory?.let { cb ->
                                {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    cb(item)
                                }
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.IC_GLOBE),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 16.dp, end = 8.dp)
                    ) {
                        Text(
                            text = item.title,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = item.url,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        painter = uhIconPainter(id = R.drawable.ic_forward),
                        contentDescription = "Edit URL",
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onEditUrl(item.url) }
                            .padding(5.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (onLongPressHistory != null && isMenuExpanded) {
                    SearchItemActionPopupMenu(
                        item = item,
                        expanded = true,
                        onDismiss = onDismissMenu,
                        onOpenNewTab = onOpenNewTab,
                        onEditQuery = onEditUrl,
                        onDelete = onDeleteHistoryItem,
                    )
                }
            }
        }
    }
}
