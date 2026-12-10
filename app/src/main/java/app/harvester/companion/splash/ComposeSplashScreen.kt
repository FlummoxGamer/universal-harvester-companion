package app.harvester.companion.splash

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import kotlinx.coroutines.delay

/**
 * Single custom cold-start Compose splash featuring a fluid geometric emblem bloom
 * with spring reveal and immediate crossfade dismissal once Home is ready.
 */
@Composable
fun ComposeSplashScreen(
    isReadyToDismiss: Boolean,
    onSplashFinished: () -> Unit,
) {
    val context = LocalContext.current
    val isAmoled = remember(context) { ThemePrefs.isAmoled(context) }

    var entered by remember { mutableStateOf(false) }
    var minSettleElapsed by remember { mutableStateOf(false) }
    var failsafeElapsed by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var dismissedSent by remember { mutableStateOf(false) }
    val currentOnFinished by rememberUpdatedState(onSplashFinished)

    val ambient = rememberInfiniteTransition(label = "splash_bloom_ambient")
    val breathScale by ambient.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breath_scale",
    )
    val outerDrift by ambient.animateFloat(
        initialValue = -10f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "outer_drift",
    )

    val emblemScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.84f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "emblem_spring_scale",
    )
    val emblemAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = LinearOutSlowInEasing),
        label = "emblem_alpha",
    )
    val innerBloomScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.70f,
        animationSpec = spring(
            dampingRatio = 0.76f,
            stiffness = Spring.StiffnessLow,
        ),
        label = "inner_bloom_scale",
    )
    val outerBloomScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.58f,
        animationSpec = spring(
            dampingRatio = 0.80f,
            stiffness = Spring.StiffnessLow,
        ),
        label = "outer_bloom_scale",
    )

    val wordmarkAlpha by animateFloatAsState(
        targetValue = if (entered && !isExiting) 1f else 0f,
        animationSpec = tween(durationMillis = 220, delayMillis = if (isExiting) 0 else 60, easing = FastOutSlowInEasing),
        label = "wordmark_alpha",
    )
    val wordmarkOffsetY by animateDpAsState(
        targetValue = if (entered) 0.dp else 8.dp,
        animationSpec = tween(durationMillis = 240, delayMillis = 60, easing = FastOutSlowInEasing),
        label = "wordmark_offset_y",
    )

    val exitScale by animateFloatAsState(
        targetValue = if (isExiting) 1.04f else 1f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "exit_bloom_scale",
    )
    val screenAlpha by animateFloatAsState(
        targetValue = if (isExiting) 0f else 1f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "screen_alpha",
    )

    LaunchedEffect(Unit) {
        entered = true
        delay(180L)
        minSettleElapsed = true
        delay(1020L)
        failsafeElapsed = true
    }

    LaunchedEffect(isReadyToDismiss, minSettleElapsed, failsafeElapsed) {
        if (!isExiting && ((isReadyToDismiss && minSettleElapsed) || failsafeElapsed)) {
            isExiting = true
            delay(185L)
            if (!dismissedSent) {
                dismissedSent = true
                currentOnFinished()
            }
        }
    }

    val bgColor = if (isAmoled) Color.Black else colorResource(id = R.color.bg)
    val accentColor = colorResource(id = R.color.accent)
    val subtextColor = colorResource(id = R.color.subtext)
    val textColor = colorResource(id = R.color.text)
    val flummoxFamily = remember { FontFamily(Font(R.font.app_font)) }

    if (screenAlpha > 0.001f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .alpha(screenAlpha)
                .background(bgColor)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // Soft ambient radial bloom
            Box(
                modifier = Modifier
                    .size(260.dp)
                    .scale(outerBloomScale * breathScale * exitScale)
                    .alpha(emblemAlpha)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.20f),
                                accentColor.copy(alpha = 0.07f),
                                Color.Transparent,
                            )
                        )
                    )
            )

            // Layered fluid geometric bloom geometry (concentric soft squircle + halo)
            Canvas(
                modifier = Modifier
                    .size(196.dp)
                    .alpha(emblemAlpha)
                    .scale(exitScale)
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f

                // Outer soft circle halo
                val outerRadius = (size.minDimension * 0.46f) * outerBloomScale * breathScale
                drawCircle(
                    color = accentColor.copy(alpha = 0.08f),
                    radius = outerRadius,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.2.dp.toPx()),
                )

                // Counter-rotated soft rounded geometric bloom petal (layer 1)
                val squircleSize1 = (size.minDimension * 0.66f) * innerBloomScale
                val half1 = squircleSize1 / 2f
                rotate(degrees = 15f + outerDrift, pivot = Offset(cx, cy)) {
                    drawRoundRect(
                        color = accentColor.copy(alpha = 0.10f),
                        topLeft = Offset(cx - half1, cy - half1),
                        size = Size(squircleSize1, squircleSize1),
                        cornerRadius = CornerRadius(squircleSize1 * 0.34f, squircleSize1 * 0.34f),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }

                // Counter-rotated soft rounded geometric bloom petal (layer 2)
                val squircleSize2 = (size.minDimension * 0.62f) * innerBloomScale
                val half2 = squircleSize2 / 2f
                rotate(degrees = -15f - outerDrift * 0.7f, pivot = Offset(cx, cy)) {
                    drawRoundRect(
                        color = accentColor.copy(alpha = 0.06f),
                        topLeft = Offset(cx - half2, cy - half2),
                        size = Size(squircleSize2, squircleSize2),
                        cornerRadius = CornerRadius(squircleSize2 * 0.36f, squircleSize2 * 0.36f),
                    )
                }
            }

            Image(
                painter = uhIconPainter(id = R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier
                    .size(112.dp)
                    .alpha(emblemAlpha)
                    .scale(emblemScale * exitScale),
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 36.dp)
                    .offset(y = wordmarkOffsetY)
                    .alpha(wordmarkAlpha),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "from",
                    color = subtextColor.copy(alpha = 0.78f),
                    fontSize = 11.5.sp,
                    letterSpacing = 0.6.sp,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "FLUMMOX",
                    color = textColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = flummoxFamily,
                    letterSpacing = 2.2.sp,
                )
            }
        }
    }
}
