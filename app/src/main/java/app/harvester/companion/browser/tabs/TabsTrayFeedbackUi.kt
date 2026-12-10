package app.harvester.companion.browser.tabs

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import app.harvester.companion.theme.UhIconId

// --- Section: TabsTrayFloatingJumpPill ---

/**
 * Compact, unobtrusive quick-return pill shown when the active tab is scrolled out of view.
 */
@Composable
internal fun TabsTrayFloatingJumpPill(
    visible: Boolean,
    direction: JumpDirection,
    palette: TabsTrayPalette,
    onJumpToActive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.9f),
        modifier = modifier,
    ) {
        Surface(
            shape = CircleShape,
            color = palette.chromeBg,
            shadowElevation = if (palette.isDark) 8.dp else 4.dp,
            modifier = Modifier
                .height(34.dp)
                .border(
                    width = 1.dp,
                    color = palette.accent.copy(alpha = 0.50f),
                    shape = CircleShape,
                )
                .clip(CircleShape)
                .clickable(onClick = onJumpToActive),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_CHEVRON_RIGHT_24),
                    contentDescription = if (direction == JumpDirection.UP) {
                        "Scroll up to active tab"
                    } else {
                        "Scroll down to active tab"
                    },
                    tint = palette.accent,
                    modifier = Modifier
                        .size(13.dp)
                        .graphicsLayer {
                            rotationZ = if (direction == JumpDirection.UP) -90f else 90f
                        },
                )
                Text(
                    text = "Active",
                    color = palette.onSurface,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

// --- Section: TabsTrayUndoSnackbar ---

@Composable
internal fun TabsUndoSnackbar(
    batch: UndoTabBatch?,
    palette: TabsTrayPalette,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = batch != null,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier,
    ) {
        if (batch != null) {
            val scope = rememberCoroutineScope()
            val density = LocalDensity.current
            val swipeDismissPx = with(density) { 88.dp.toPx() }
            val dragOffsetX = remember(batch.batchId) { Animatable(0f) }
            val accentTint = if (batch.wasPrivate) PrivateAccentColor else Color(0xFF7DD3FC)
            val glassTint = if (palette.isDark) {
                Color(0xFF191528).copy(alpha = 0.78f)
            } else {
                Color(0xFF181C24).copy(alpha = 0.80f)
            }
            val capsuleShape = RoundedCornerShape(26.dp)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = capsuleShape,
                    color = glassTint,
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .wrapContentWidth()
                        .widthIn(min = 210.dp, max = 328.dp)
                        .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
                        .graphicsLayer {
                            val ratio = (abs(dragOffsetX.value) / (swipeDismissPx * 1.4f)).coerceIn(0f, 0.82f)
                            alpha = 1f - ratio
                        }
                        .pointerInput(batch.batchId) {
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    scope.launch { dragOffsetX.snapTo(dragOffsetX.value + dragAmount) }
                                },
                                onDragEnd = {
                                    if (abs(dragOffsetX.value) >= swipeDismissPx) {
                                        onDismiss()
                                    } else {
                                        scope.launch {
                                            dragOffsetX.animateTo(
                                                0f,
                                                spring(stiffness = Spring.StiffnessMediumLow),
                                            )
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        dragOffsetX.animateTo(
                                            0f,
                                            spring(stiffness = Spring.StiffnessMediumLow),
                                        )
                                    }
                                },
                            )
                        }
                        .border(1.dp, Color.White.copy(alpha = 0.16f), capsuleShape),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = batch.label,
                            color = Color.White.copy(alpha = 0.94f),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(accentTint.copy(alpha = 0.18f))
                                .clickable(onClick = onUndo)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "UNDO",
                                color = accentTint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.3.sp,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = uhIconPainter(id = R.drawable.uh_ic_close_24),
                                contentDescription = "Dismiss",
                                tint = Color.White.copy(alpha = 0.62f),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

// --- Section: TabDropTargetPreview ---

@Composable
internal fun TabDropTargetCollageOverlay(
    tab: TabSessionState,
    previewBitmap: Bitmap?,
    palette: TabsTrayPalette,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.accent.copy(alpha = if (palette.isDark) 0.14f else 0.08f))
                .padding(7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.cardBg)
                        .border(1.dp, palette.subtleBorder, RoundedCornerShape(10.dp)),
                ) {
                    if (previewBitmap != null && !previewBitmap.isRecycled) {
                        Image(
                            bitmap = previewBitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            TabFaviconBox(tab = tab, accentColor = palette.accent, sizeDp = 18)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.accent.copy(alpha = 0.22f))
                        .border(1.5.dp, palette.accent, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = uhIconPainter(id = UhIconId.UH_IC_PLUS_24),
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.cardBg.copy(alpha = 0.45f)),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.cardBg.copy(alpha = 0.45f)),
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
                .clip(CircleShape)
                .background(palette.accentStrong)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "Drop to Group",
                color = palette.onAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
