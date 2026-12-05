package app.harvester.companion.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.net.URI

/**
 * Theme-matched pre-paint loading canvas with a crisp top progress bar and subtle skeleton blocks
 * so newly opened tabs never flash a dead solid black or white screen before GeckoView paints.
 */
@Composable
internal fun BrowserLoadingCanvas(
    tabId: String,
    url: String,
    isLoading: Boolean,
    progress: Int,
    readerActive: Boolean,
    modifier: Modifier = Modifier,
) {
    val isRealNavigation = url.isNotBlank() && url != "about:blank"
    val rawShouldShow = !readerActive && isRealNavigation && isLoading && progress < 32

    // Safety cap so slow streaming sites reveal GeckoView even if progress stalls below 32%.
    var timedOut by remember(tabId, url) { mutableStateOf(false) }
    LaunchedEffect(tabId, url, rawShouldShow) {
        if (rawShouldShow) {
            timedOut = false
            delay(4_500L)
            timedOut = true
        }
    }

    val visible = rawShouldShow && !timedOut
    val displayHost = remember(url) {
        try {
            URI(url).host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)),
        modifier = modifier.fillMaxSize(),
    ) {
        val infinite = rememberInfiniteTransition(label = "browser_skeleton")
        val shimmerAlpha by infinite.animateFloat(
            initialValue = 0.24f,
            targetValue = 0.56f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "skeleton_alpha",
        )
        val indeterminateSweep by infinite.animateFloat(
            initialValue = 0.14f,
            targetValue = 0.42f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_050, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "progress_pulse",
        )

        val targetFraction = if (progress <= 8) {
            indeterminateSweep
        } else {
            (progress.coerceIn(10, 95) / 100f)
        }
        val animatedProgress by animateFloatAsState(
            targetValue = targetFraction,
            animationSpec = tween(durationMillis = 180),
            label = "progress_fraction",
        )

        val bgColor = MaterialTheme.colorScheme.background
        val blockColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha)
        val subtleBlockColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = shimmerAlpha * 0.72f)
        val accentColor = MaterialTheme.colorScheme.primary

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor),
        ) {
            // Crisp top loading bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(accentColor.copy(alpha = 0.14f))
                    .align(Alignment.TopCenter),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .fillMaxHeight()
                        .background(accentColor),
                )
            }

            // Minimal editorial skeleton matching theme surface
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (displayHost.isNotBlank()) {
                    Text(
                        text = displayHost,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // Header block
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(22.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(blockColor),
                )

                // Hero card placeholder
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(subtleBlockColor),
                )

                // Text lines
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(13.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(blockColor),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.88f)
                            .height(13.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(subtleBlockColor),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.64f)
                            .height(13.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(subtleBlockColor),
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Two compact secondary rows
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(subtleBlockColor),
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(subtleBlockColor),
                    )
                }
            }
        }
    }
}
