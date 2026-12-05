package app.harvester.companion.settings.update

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import app.harvester.companion.core.downloads.UhDefaultFileSizeFormatter
import app.harvester.companion.core.downloads.formatShortEta
import app.harvester.companion.update.UpdateChannel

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
