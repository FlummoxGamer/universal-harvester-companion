package app.harvester.companion.settings.update

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.harvester.companion.BuildConfig
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.core.downloads.formatShortEta
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.update.ChangelogSection
import app.harvester.companion.update.UpdateChangelogParser
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateManifestInfo
import app.harvester.companion.theme.UhIconId

// --- Section: SystemUpdateInfoCards ---

@Composable
internal fun ExpandableChangelogCard(manifest: UpdateManifestInfo?) {
    var expanded by remember { mutableStateOf(true) }
    val titleVer = manifest?.let { "What's New • v${it.versionName}" } ?: "What's New"

    UhSettingsCardGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = titleVer,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = uhIconPainter(UhIconId.IC_TRIANGLE_DOWN),
                contentDescription = if (expanded) "Collapse changelog" else "Expand changelog",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 180f else 0f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 14.dp)) {
                ScrollableChangelogBox(
                    rawNotes = manifest?.changelog,
                    maxHeight = 280.dp,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                )
            }
        }
    }
}

@Composable
internal fun BuildDetailsCard(channel: UpdateChannel) {
    val engineVersion = remember { resolveBrowserEngineVersion() }

    UhSettingsCardGroup {
        DetailKeyValueRow("Version", "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
        UhSettingsDivider()
        DetailKeyValueRow("Channel", channel.label)
        UhSettingsDivider()
        DetailKeyValueRow("Engine", engineVersion)
    }
}

@Composable
internal fun DetailKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// --- Section: UpdateUiFormatters ---

@Composable
internal fun rememberAppIconBitmap(): ImageBitmap? {
    val context = LocalContext.current
    return remember(context.packageName) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            drawable.toBitmap(width = 144, height = 144).asImageBitmap()
        }.getOrNull()
    }
}

internal fun formatUpdateBytes(context: Context, bytes: Long): String {
    if (bytes <= 0L) return "Unknown size"
    return UhDefaultFileSizeFormatter(context).formatSizeInBytes(bytes)
}

internal fun formatUpdateSpeed(context: Context, bps: Long?): String? {
    val valid = bps?.takeIf { it > 0L } ?: return null
    return "${UhDefaultFileSizeFormatter(context).formatSizeInBytes(valid)}/s"
}

internal fun formatUpdateEta(seconds: Long?): String? {
    val valid = seconds?.takeIf { it > 0L } ?: return null
    return formatShortEta(valid)
}

internal fun formatRelativeTimestamp(tsMs: Long): String {
    if (tsMs <= 0L) return "Never checked"
    return DateUtils.getRelativeTimeSpanString(
        tsMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()
}

internal fun resolveBrowserEngineVersion(): String {
    val engineVer = runCatching {
        Class.forName("org.mozilla.geckoview.BuildConfig")
            .getField("MOZILLA_APP_VERSION")
            .get(null) as? String
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "154.0"
    return "Core $engineVer"
}

internal fun formatShortFingerprint(fingerprint: String): String {
    val clean = fingerprint.trim().uppercase()
    if (clean.length <= 16) return clean
    val parts = clean.split(":").filter { it.isNotBlank() }
    return if (parts.size >= 6) {
        "${parts.take(3).joinToString(":")}…${parts.takeLast(2).joinToString(":")}"
    } else {
        "${clean.take(8)}…${clean.takeLast(4)}"
    }
}

@Composable
internal fun UpdateChannelChip(
    channel: UpdateChannel,
    modifier: Modifier = Modifier,
) {
    val isDev = channel == UpdateChannel.DEV
    val bgColor = if (isDev) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val fgColor = if (isDev) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = channel.label.uppercase(),
            color = fgColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
        )
    }
}

@Composable
internal fun UpdateBadgePill(
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

// --- Section: ChangelogUiComponents ---

@Composable
internal fun ScrollableChangelogBox(
    rawNotes: String?,
    modifier: Modifier = Modifier,
    minHeight: Dp = 64.dp,
    maxHeight: Dp = 260.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    fallbackText: String = "Includes performance improvements, stability fixes, and core updates.",
) {
    val scrollState = rememberScrollState()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight, max = maxHeight)
            .clip(RoundedCornerShape(16.dp))
            .background(containerColor)
            .testTag("update_scrollable_changelog"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(14.dp),
        ) {
            CategorizedChangelogView(
                rawNotes = rawNotes,
                fallbackText = fallbackText,
            )
        }
        if (scrollState.canScrollForward) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, containerColor),
                        ),
                    ),
            )
        }
    }
}

@Composable
internal fun CategorizedChangelogView(
    rawNotes: String?,
    fallbackText: String = "Includes performance improvements, stability fixes, and core updates.",
    modifier: Modifier = Modifier,
) {
    val parsed = remember(rawNotes) { UpdateChangelogParser.parse(rawNotes) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (parsed.bannerNote.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    text = parsed.bannerNote,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (parsed.sections.isEmpty()) {
            Text(
                text = fallbackText,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        } else {
            parsed.sections.forEach { section ->
                ChangelogSectionBlock(section = section)
            }
        }
    }
}

@Composable
private fun ChangelogSectionBlock(section: ChangelogSection) {
    val (pillBg, pillFg) = when {
        section.title.contains("Fix", ignoreCase = true) ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        section.title.contains("Perf", ignoreCase = true) || section.title.contains("Stabil", ignoreCase = true) ->
            MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurface
        else ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(pillBg)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = section.title,
                color = pillFg,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            section.items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 7.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = item,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
    }
}
