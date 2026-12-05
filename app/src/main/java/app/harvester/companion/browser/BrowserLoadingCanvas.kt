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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.theme.UH_Amoled_Bg
import app.harvester.companion.theme.UH_Amoled_Surface2
import app.harvester.companion.theme.UH_Dark_Bg
import app.harvester.companion.theme.UH_Dark_Surface2
import app.harvester.companion.theme.UH_Light_Bg
import app.harvester.companion.theme.UH_Light_Surface2
import kotlinx.coroutines.delay
import java.net.URI
import java.util.Locale

private enum class SkeletonArchetype {
    SEARCH,
    VIDEO,
    ARTICLE,
    DEFAULT,
}

private fun classifyUrlArchetype(rawUrl: String): Pair<String, SkeletonArchetype> {
    if (rawUrl.isBlank()) return "" to SkeletonArchetype.DEFAULT
    return try {
        val uri = URI(rawUrl)
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")?.removePrefix("m.").orEmpty()
        val path = uri.path?.lowercase(Locale.ROOT).orEmpty()
        val query = uri.rawQuery?.lowercase(Locale.ROOT).orEmpty()

        val isSearch = (
            host.startsWith("google.") ||
                host == "bing.com" ||
                host == "duckduckgo.com" ||
                host == "search.brave.com" ||
                host == "search.yahoo.com" ||
                host == "yandex.com" ||
                host == "yandex.ru" ||
                host == "startpage.com" ||
                host == "kagi.com" ||
                host == "ecosia.org"
            ) && (
            path.contains("/search") ||
                path == "/results" ||
                query.contains("q=") ||
                query.contains("p=") ||
                query.contains("text=")
            )
        if (isSearch) return host to SkeletonArchetype.SEARCH

        val isVideo = host == "youtube.com" ||
            host == "youtu.be" ||
            host == "vimeo.com" ||
            host == "twitch.tv" ||
            host == "dailymotion.com" ||
            host == "kick.com" ||
            host == "rumble.com" ||
            host == "bilibili.com" ||
            host == "tiktok.com" ||
            host == "netflix.com" ||
            host == "primevideo.com" ||
            host == "hotstar.com" ||
            path.contains("/watch") ||
            path.contains("/video") ||
            path.contains("/movie") ||
            path.contains("/film") ||
            path.contains("/episode") ||
            path.contains("/stream") ||
            host.contains("movie") ||
            host.contains("cinema") ||
            host.contains("mlsbd") ||
            host.contains("tube")
        if (isVideo) return host to SkeletonArchetype.VIDEO

        val isArticle = host.endsWith("wikipedia.org") ||
            host.endsWith("medium.com") ||
            host.endsWith("substack.com") ||
            host == "github.com" ||
            host == "stackoverflow.com" ||
            host == "reddit.com" ||
            host == "news.ycombinator.com" ||
            host == "dev.to" ||
            host.startsWith("docs.") ||
            host.startsWith("developer.") ||
            host.contains("news") ||
            host.contains("bbc.") ||
            host.contains("nytimes.") ||
            host.contains("theguardian.") ||
            host.contains("reuters.") ||
            host.contains("arstechnica.") ||
            host.contains("theverge.") ||
            host.contains("techcrunch.") ||
            path.contains("/wiki/") ||
            path.contains("/article/") ||
            path.contains("/blog/") ||
            path.contains("/news/") ||
            path.contains("/post/") ||
            path.contains("/story/") ||
            path.contains("/docs/") ||
            path.contains("/guide/") ||
            Regex("""/20\d{2}/""").containsMatchIn(path)
        if (isArticle) return host to SkeletonArchetype.ARTICLE

        host to SkeletonArchetype.DEFAULT
    } catch (_: Exception) {
        "" to SkeletonArchetype.DEFAULT
    }
}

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
    val (displayHost, archetype) = remember(url) { classifyUrlArchetype(url) }
    val context = LocalContext.current
    val themeMode by ThemePrefs.modeFlow(context).collectAsState()
    val amoledEnabled by SettingsPrefs.enhanceDarkFlow(context).collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemePrefs.MODE_DARK -> true
        ThemePrefs.MODE_LIGHT -> false
        else -> systemDark
    }
    val isAmoled = isDark && amoledEnabled

    AnimatedVisibility(
        visible = visible,
        enter = EnterTransition.None,
        exit = fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)),
        modifier = modifier.fillMaxSize(),
    ) {
        key(isDark, isAmoled) {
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

            val bgColor = when {
                isAmoled -> UH_Amoled_Bg
                isDark -> UH_Dark_Bg
                else -> UH_Light_Bg
            }
            val surfaceVariantColor = when {
                isAmoled -> UH_Amoled_Surface2
                isDark -> UH_Dark_Surface2
                else -> UH_Light_Surface2
            }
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
}

@Composable
private fun SearchSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
    accentSubtle: Color,
) {
    // Search bar pill + filter tabs
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(subtleBlockColor),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(54.dp, 68.dp, 60.dp, 52.dp).forEach { w ->
            Box(
                modifier = Modifier
                    .width(w)
                    .height(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    Spacer(modifier = Modifier.height(2.dp))
    // Result cards
    repeat(3) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.44f)
                    .height(11.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(subtleBlockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.82f)
                    .height(18.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(accentSubtle),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(blockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(subtleBlockColor),
            )
        }
    }
}

@Composable
private fun VideoSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
) {
    // Wide 16:9 media player stage
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(16.dp))
            .background(blockColor),
    )
    // Title + channel avatar
    Box(
        modifier = Modifier
            .fillMaxWidth(0.90f)
            .height(20.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(blockColor),
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(subtleBlockColor),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.48f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(blockColor),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.30f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    // Action chips
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(4) {
            Box(
                modifier = Modifier
                    .width(66.dp)
                    .height(28.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(subtleBlockColor),
            )
        }
    }
    // Related cards
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(92.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(subtleBlockColor),
            )
        }
    }
}

@Composable
private fun ArticleSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
    accentSubtle: Color,
) {
    // Section kicker pill
    Box(
        modifier = Modifier
            .width(88.dp)
            .height(14.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(accentSubtle),
    )
    // Headline
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(blockColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .height(22.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(blockColor),
        )
    }
    // Byline
    Box(
        modifier = Modifier
            .fillMaxWidth(0.45f)
            .height(12.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(subtleBlockColor),
    )
    // Inline editorial figure
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(subtleBlockColor),
    )
    // Editorial paragraphs
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(1f, 0.95f, 0.91f, 0.72f, 0.96f, 0.84f).forEach { w ->
            Box(
                modifier = Modifier
                    .fillMaxWidth(w)
                    .height(13.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (w == 1f) blockColor else subtleBlockColor),
            )
        }
    }
}

@Composable
private fun DefaultSkeletonBody(
    blockColor: Color,
    subtleBlockColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth(0.72f)
            .height(22.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(blockColor),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(subtleBlockColor),
    )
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
