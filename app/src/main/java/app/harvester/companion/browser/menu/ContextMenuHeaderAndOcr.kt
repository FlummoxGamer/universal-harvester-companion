package app.harvester.companion.browser.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.core.network.UhHttpClient
import coil.compose.AsyncImage
import coil.request.ImageRequest
import app.harvester.companion.theme.UhIconId

@Composable
internal fun ContextMenuHeader(
    imageUrl: String?,
    linkUrl: String?,
    videoUrl: String?,
    audioUrl: String?,
    emailValue: String?,
    phoneValue: String?,
    geoValue: String?,
    titleHint: String?,
    referer: String?,
) {
    val context = LocalContext.current
    val primaryUrl = linkUrl ?: imageUrl ?: videoUrl ?: audioUrl ?: emailValue ?: phoneValue ?: geoValue ?: ""
    val headerTitle = when {
        !imageUrl.isNullOrBlank() -> ContextMenuActions.resolveDisplayFilename(imageUrl, titleHint, "image", "jpg")
        !videoUrl.isNullOrBlank() -> ContextMenuActions.resolveDisplayFilename(videoUrl, titleHint, "video", "mp4")
        !audioUrl.isNullOrBlank() -> ContextMenuActions.resolveDisplayFilename(audioUrl, titleHint, "audio", "mp3")
        !linkUrl.isNullOrBlank() -> ContextMenuActions.extractHostLabel(linkUrl)
        !emailValue.isNullOrBlank() -> emailValue.removePrefix("mailto:")
        !phoneValue.isNullOrBlank() -> phoneValue.removePrefix("tel:")
        !geoValue.isNullOrBlank() -> geoValue.removePrefix("geo:")
        else -> "Page Element"
    }
    val subtitle = when {
        !linkUrl.isNullOrBlank() -> linkUrl
        !imageUrl.isNullOrBlank() -> ContextMenuActions.extractHostLabel(imageUrl)
        !videoUrl.isNullOrBlank() -> ContextMenuActions.extractHostLabel(videoUrl)
        !audioUrl.isNullOrBlank() -> ContextMenuActions.extractHostLabel(audioUrl)
        else -> primaryUrl
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!imageUrl.isNullOrBlank()) {
            val req = remember(imageUrl, referer) {
                ImageRequest.Builder(context)
                    .data(imageUrl)
                    .addHeader("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                    .apply {
                        if (!referer.isNullOrBlank() && referer.startsWith("http")) {
                            addHeader("Referer", referer)
                        }
                    }
                    .crossfade(true)
                    .build()
            }
            AsyncImage(
                model = req,
                contentDescription = "Preview thumbnail",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        0.6.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        RoundedCornerShape(12.dp),
                    ),
            )
        } else {
            val badgeIcon = when {
                !videoUrl.isNullOrBlank() -> UhIconId.UH_IC_FILE_VIDEO_24
                !audioUrl.isNullOrBlank() -> UhIconId.UH_IC_FILE_AUDIO_24
                !geoValue.isNullOrBlank() -> UhIconId.UH_IC_LOCATION_24
                else -> UhIconId.UH_IC_GLOBE_24
            }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = uhIconPainter(id = badgeIcon),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = headerTitle,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank() && subtitle != headerTitle) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun ContextMenuSectionLabel(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 18.dp, top = 6.dp, bottom = 2.dp),
    )
}

@Composable
internal fun ContextMenuActionRow(
    iconRes: Int,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = uhIconPainter(id = iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Clean Material 3 dialog displaying text extracted via ML Kit OCR with select, copy, and web search.
 */
@Composable
fun OcrResultDialog(
    extractedText: String,
    onSearchWeb: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Extracted Text",
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = extractedText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    ContextMenuActions.copyText(context, "Extracted Text", extractedText, "Extracted text copied")
                    onDismiss()
                },
            ) {
                Text("Copy All")
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        onSearchWeb(extractedText.take(240))
                        onDismiss()
                    },
                ) {
                    Text("Search")
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(22.dp),
    )
}
