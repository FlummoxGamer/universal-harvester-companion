package app.harvester.companion.settings.appearance

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.WallpaperStore
import app.harvester.companion.wallpaper.WallpaperTransform
import java.util.Locale
import kotlin.math.roundToInt
import app.harvester.companion.theme.UhIconId

@Composable
internal fun PreviewTopControlsBar(
    showHomeOverlay: Boolean,
    isApplying: Int,
    showDownloadPill: Boolean,
    videoDownloadProgress: Float?,
    onCloseClick: () -> Unit,
    onToggleOverlayClick: () -> Unit,
    onApplyClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onCloseClick,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.48f))
                        .border(0.6.dp, Color.White.copy(alpha = 0.16f), CircleShape),
                ) {
                    Icon(
                        painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                        contentDescription = "Close preview",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = if (showHomeOverlay) {
                        Color.Black.copy(alpha = 0.48f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .border(0.6.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                        .clickable(onClick = onToggleOverlayClick),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = uhIconPainter(id = UhIconId.IC_IMAGE_FRAME),
                            contentDescription = "Toggle Home preview overlay",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (showHomeOverlay) "Hide UI" else "Show UI",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            Button(
                enabled = isApplying == 0,
                onClick = onApplyClick,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
            ) {
                if (isApplying != 0) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isApplying == 2) "Downloading..." else "Setting up...",
                        fontSize = 13.sp,
                    )
                } else {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_CHECK_24),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Set Wallpaper", fontSize = 13.sp)
                }
            }
        }

        PreviewDownloadProgressPill(
            visible = showDownloadPill,
            videoDownloadProgress = videoDownloadProgress,
        )
    }
}

@Composable
internal fun PreviewDownloadProgressPill(
    visible: Boolean,
    videoDownloadProgress: Float?,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)),
        exit = fadeOut(tween(180)),
    ) {
        val pctText = if (videoDownloadProgress != null && videoDownloadProgress >= 0f) {
            "Downloading ${(videoDownloadProgress * 100f).roundToInt().coerceIn(0, 100)}%"
        } else {
            "Downloading..."
        }
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.62f),
            modifier = Modifier
                .padding(top = 10.dp)
                .border(0.6.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (videoDownloadProgress != null && videoDownloadProgress >= 0f) {
                    CircularProgressIndicator(
                        progress = { videoDownloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.25f),
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                }
                Text(
                    text = pctText,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
internal fun PreviewFramingAndDimDock(
    isGesturing: Boolean,
    maxFracX: Float,
    maxFracY: Float,
    currentTransform: WallpaperTransform,
    dimAlpha: Float,
    dockBottomPadding: Dp,
    onNudge: (Float, Float) -> Unit,
    onResetTransform: () -> Unit,
    onDimAlphaChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val canPanX = maxFracX > 0.02f
    val canPanY = maxFracY > 0.02f
    val showFramingPill = !isGesturing && (canPanX || canPanY || !currentTransform.isIdentity)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = dockBottomPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Directional Pan Nudge + Zoom/Reset Framing Pill (both Photos & Videos)
        AnimatedVisibility(
            visible = showFramingPill,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            val stepX = (maxFracX * 0.35f).coerceIn(0.14f, 0.45f)
            val stepY = (maxFracY * 0.35f).coerceIn(0.14f, 0.45f)
            val canGoLeft = canPanX && currentTransform.offsetXFraction < maxFracX - 0.01f
            val canGoRight = canPanX && currentTransform.offsetXFraction > -maxFracX + 0.01f
            val canGoUp = canPanY && currentTransform.offsetYFraction < maxFracY - 0.01f
            val canGoDown = canPanY && currentTransform.offsetYFraction > -maxFracY + 0.01f

            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.58f),
                modifier = Modifier.border(
                    0.6.dp,
                    Color.White.copy(alpha = 0.18f),
                    CircleShape,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (canPanX) {
                        PanNudgeButton(
                            rotationDegrees = 180f,
                            enabled = canGoLeft,
                            contentDescription = "Pan left",
                            onClick = { onNudge(stepX, 0f) },
                        )
                    }
                    if (canPanY) {
                        PanNudgeButton(
                            rotationDegrees = -90f,
                            enabled = canGoUp,
                            contentDescription = "Pan up",
                            onClick = { onNudge(0f, stepY) },
                        )
                        PanNudgeButton(
                            rotationDegrees = 90f,
                            enabled = canGoDown,
                            contentDescription = "Pan down",
                            onClick = { onNudge(0f, -stepY) },
                        )
                    }

                    if (!currentTransform.isIdentity) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClick = onResetTransform)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${"%.2f".format(Locale.US, currentTransform.scale)}x",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Icon(
                                painter = uhIconPainter(id = UhIconId.AC_IC_ARROW_COUNTER_CLOCKWISE_24),
                                contentDescription = "Reset framing",
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Reset",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    } else {
                        Text(
                            text = "Pan / Pinch",
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }

                    if (canPanX) {
                        PanNudgeButton(
                            rotationDegrees = 0f,
                            enabled = canGoRight,
                            contentDescription = "Pan right",
                            onClick = { onNudge(-stepX, 0f) },
                        )
                    }
                }
            }
        }

        // Wallpaper Dim Overlay Slider Pill
        AnimatedVisibility(
            visible = !isGesturing,
            enter = fadeIn(tween(160)),
            exit = fadeOut(tween(160)),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color.Black.copy(alpha = 0.54f),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .border(
                        0.6.dp,
                        Color.White.copy(alpha = 0.16f),
                        RoundedCornerShape(18.dp),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Dim",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Slider(
                        value = dimAlpha,
                        onValueChange = { onDimAlphaChange(it.coerceIn(0f, WallpaperStore.MAX_DIM_ALPHA)) },
                        valueRange = 0f..WallpaperStore.MAX_DIM_ALPHA,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.24f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${(dimAlpha * 100f).roundToInt()}%",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.widthIn(min = 34.dp),
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PanNudgeButton(
    rotationDegrees: Float,
    enabled: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(32.dp),
    ) {
        Icon(
            painter = uhIconPainter(id = UhIconId.UH_IC_CHEVRON_RIGHT_24),
            contentDescription = contentDescription,
            tint = Color.White.copy(alpha = if (enabled) 0.95f else 0.28f),
            modifier = Modifier
                .size(18.dp)
                .rotate(rotationDegrees),
        )
    }
}
