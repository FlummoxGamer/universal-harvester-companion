package app.harvester.companion.splash

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.ThemePrefs
import kotlinx.coroutines.delay

@Composable
fun ComposeSplashScreen(
    isReadyToDismiss: Boolean,
    onSplashFinished: () -> Unit,
) {
    val context = LocalContext.current
    val isAmoled = remember(context) { ThemePrefs.isAmoled(context) }

    var entered by remember { mutableStateOf(false) }
    var minBeatElapsed by remember { mutableStateOf(false) }
    var hardCapElapsed by remember { mutableStateOf(false) }
    var isExiting by remember { mutableStateOf(false) }
    var dismissedSent by remember { mutableStateOf(false) }
    val currentOnFinished by rememberUpdatedState(onSplashFinished)

    val infiniteTransition = rememberInfiniteTransition(label = "splash_ambient")
    val glowScale by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_scale"
    )
    val orbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbit_angle"
    )

    val logoEnterScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.84f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "logo_enter_scale"
    )

    val exitScale by animateFloatAsState(
        targetValue = if (isExiting) 1.06f else 1f,
        animationSpec = tween(190, easing = FastOutSlowInEasing),
        label = "logo_exit_scale"
    )

    val textAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(240, delayMillis = 70, easing = FastOutSlowInEasing),
        label = "text_alpha"
    )

    val screenAlpha by animateFloatAsState(
        targetValue = if (isExiting) 0f else 1f,
        animationSpec = tween(175, easing = FastOutSlowInEasing),
        label = "screen_alpha"
    )

    LaunchedEffect(Unit) {
        entered = true
        delay(480L)
        minBeatElapsed = true
        delay(920L)
        hardCapElapsed = true
    }

    LaunchedEffect(isReadyToDismiss, minBeatElapsed, hardCapElapsed) {
        if (!isExiting && ((isReadyToDismiss && minBeatElapsed) || hardCapElapsed)) {
            isExiting = true
            delay(180L)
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
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(216.dp)
                    .scale(glowScale)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.22f),
                                accentColor.copy(alpha = 0.05f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Canvas(
                modifier = Modifier
                    .size(144.dp)
                    .scale(logoEnterScale * exitScale)
            ) {
                val strokeWidth = 2.4.dp.toPx()
                drawArc(
                    color = accentColor.copy(alpha = 0.14f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth)
                )
                rotate(orbitAngle) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.55f to accentColor.copy(alpha = 0.85f),
                            0.85f to Color.Transparent,
                            1.0f to Color.Transparent
                        ),
                        startAngle = 0f,
                        sweepAngle = 220f,
                        useCenter = false,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }
            }

            Image(
                painter = painterResource(id = R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier
                    .size(116.dp)
                    .scale(logoEnterScale * exitScale)
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 36.dp)
                    .alpha(textAlpha),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "from",
                    color = subtextColor.copy(alpha = 0.82f),
                    fontSize = 11.5.sp,
                    letterSpacing = 0.4.sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "FLUMMOX",
                    color = textColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = flummoxFamily,
                    letterSpacing = 1.8.sp
                )
            }
        }
    }
}
