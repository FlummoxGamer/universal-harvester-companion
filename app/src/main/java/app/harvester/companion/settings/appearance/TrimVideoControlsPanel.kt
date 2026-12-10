package app.harvester.companion.settings.appearance

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.wallpaper.WallpaperLoopMode
import kotlin.math.abs
import kotlin.math.min
import app.harvester.companion.theme.UhIconId

@Composable
internal fun TrimControlsPanel(
    localRange: ClosedFloatingPointRange<Float>,
    windowStartSec: Float,
    windowSpanSec: Float,
    totalDurationSec: Float,
    maxWindowStartSec: Float,
    isLongVideo: Boolean,
    currentPlayheadSec: Float,
    frames: List<Bitmap>,
    isPlaying: Boolean,
    selectedLoopMode: WallpaperLoopMode,
    onLoopModeChange: (WallpaperLoopMode) -> Unit,
    onTogglePlay: () -> Unit,
    onWindowStartChange: (Float) -> Unit,
    onLocalRangeChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onPresetDuration: (Float) -> Unit,
    onUseFullVideo: () -> Unit,
    isProcessing: Boolean,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val absStart = windowStartSec + localRange.start
    val absEnd = (windowStartSec + localRange.endInclusive).coerceAtMost(totalDurationSec)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = Color(0xFF15151E),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = uhIconPainter(
                                    id = if (isPlaying) UhIconId.UH_IC_PAUSE_24 else UhIconId.UH_IC_PLAY_24,
                                ),
                                contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "${formatTrimTime(absStart)}  —  ${formatTrimTime(absEnd)}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when (selectedLoopMode) {
                                WallpaperLoopMode.STANDARD -> "Saves trimmed clip • Lossless original quality"
                                WallpaperLoopMode.SEAMLESS_FADE -> "Bakes smooth dissolve at loop point once"
                                WallpaperLoopMode.BOOMERANG -> "Bakes forward + reverse loop (up to 10s half)"
                            },
                            color = Color.White.copy(alpha = 0.58f),
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            if (isLongVideo && maxWindowStartSec > 0.1f) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "30s Window: ${formatTrimTime(windowStartSec, showTenths = false)} – ${formatTrimTime(windowStartSec + windowSpanSec, showTenths = false)}",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Total ${formatTrimTime(totalDurationSec, showTenths = false)}",
                            color = Color.White.copy(alpha = 0.52f),
                            fontSize = 11.sp,
                        )
                    }
                    Slider(
                        value = windowStartSec.coerceIn(0f, maxWindowStartSec),
                        onValueChange = onWindowStartChange,
                        valueRange = 0f..maxWindowStartSec,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White.copy(alpha = 0.55f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.18f),
                        ),
                        modifier = Modifier.height(28.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF232330)),
            ) {
                if (frames.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        frames.forEach { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val safeSpan = windowSpanSec.coerceAtLeast(1f)
                    val startFrac = (localRange.start / safeSpan).coerceIn(0f, 1f)
                    val endFrac = (localRange.endInclusive / safeSpan).coerceIn(startFrac, 1f)
                    val playFrac = ((currentPlayheadSec - windowStartSec) / safeSpan).coerceIn(0f, 1f)

                    val startX = size.width * startFrac
                    val endX = size.width * endFrac
                    val playX = size.width * playFrac

                    if (startX > 0f) {
                        drawRect(Color.Black.copy(alpha = 0.62f), Offset.Zero, Size(startX, size.height))
                    }
                    if (endX < size.width) {
                        drawRect(
                            Color.Black.copy(alpha = 0.62f),
                            Offset(endX, 0f),
                            Size(size.width - endX, size.height),
                        )
                    }

                    drawRect(
                        color = primary,
                        topLeft = Offset(startX, 0f),
                        size = Size((endX - startX).coerceAtLeast(4f), size.height),
                        style = Stroke(width = 3.dp.toPx()),
                    )

                    drawLine(
                        color = Color.White,
                        start = Offset(playX, 0f),
                        end = Offset(playX, size.height),
                        strokeWidth = 2.dp.toPx(),
                    )
                }
            }

            RangeSlider(
                value = localRange,
                onValueChange = { updated ->
                    var s = updated.start.coerceIn(0f, windowSpanSec)
                    var e = updated.endInclusive.coerceIn(0f, windowSpanSec)
                    if (e - s < 1f) {
                        e = min(windowSpanSec, s + 1f)
                        s = (e - 1f).coerceAtLeast(0f)
                    }
                    onLocalRangeChange(s..e)
                },
                valueRange = 0f..windowSpanSec,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = primary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(5f to "5s", 10f to "10s", 15f to "15s", 30f to "30s").forEach { (sec, label) ->
                    val enabled = windowSpanSec >= sec - 0.5f || label == "5s"
                    val isSelected = abs((localRange.endInclusive - localRange.start) - min(windowSpanSec, sec)) < 0.8f
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) primary.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.08f),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = enabled) { onPresetDuration(sec) },
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) primary else Color.White.copy(alpha = if (enabled) 0.9f else 0.35f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    WallpaperLoopMode.STANDARD to "Original",
                    WallpaperLoopMode.SEAMLESS_FADE to "Seamless Fade",
                    WallpaperLoopMode.BOOMERANG to "Boomerang",
                ).forEach { (mode, label) ->
                    val isSelected = selectedLoopMode == mode
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) primary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f),
                        border = if (isSelected) BorderStroke(1.dp, primary.copy(alpha = 0.72f)) else null,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !isProcessing) { onLoopModeChange(mode) },
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) primary else Color.White.copy(alpha = 0.86f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            if (!isLongVideo) {
                OutlinedButton(
                    enabled = !isProcessing,
                    onClick = onUseFullVideo,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val modeTag = when (selectedLoopMode) {
                        WallpaperLoopMode.STANDARD -> "Instant"
                        WallpaperLoopMode.SEAMLESS_FADE -> "Seamless Fade"
                        WallpaperLoopMode.BOOMERANG -> "Boomerang"
                    }
                    Text(
                        text = "Use Full Video (${formatTrimTime(totalDurationSec)} • $modeTag)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
