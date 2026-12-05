package app.harvester.companion.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Theme-matched pre-paint loading canvas with smart URL-archetype skeleton layouts
 * (Search, Video, Article, Default) so newly opened tabs never flash a dead solid screen
 * and never duplicate the address bar's own loading progress indicator.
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

    var timedOut by remember(tabId, url) { mutableStateOf(false) }
    LaunchedEffect(tabId, url, rawShouldShow) {
        if (rawShouldShow) {
            timedOut = false
            delay(4_500L)
            timedOut = true
        }
    }

    val visible = rawShouldShow && !timedOut
    val (displayHost, archetype) = remember(url) { classifyUrlArchetype(url) }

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

        val bgColor = MaterialTheme.colorScheme.background
        val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
        val blockColor = surfaceVariantColor.copy(alpha = shimmerAlpha)
        val subtleBlockColor = surfaceVariantColor.copy(alpha = shimmerAlpha * 0.72f)
        val accentSubtle = MaterialTheme.colorScheme.primary.copy(alpha = shimmerAlpha * 0.42f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 28.dp),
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

                when (archetype) {
                    SkeletonArchetype.SEARCH -> SearchSkeletonBody(blockColor, subtleBlockColor, accentSubtle)
                    SkeletonArchetype.VIDEO -> VideoSkeletonBody(blockColor, subtleBlockColor)
                    SkeletonArchetype.ARTICLE -> ArticleSkeletonBody(blockColor, subtleBlockColor, accentSubtle)
                    SkeletonArchetype.DEFAULT -> DefaultSkeletonBody(blockColor, subtleBlockColor)
                }
            }
        }
    }
}
