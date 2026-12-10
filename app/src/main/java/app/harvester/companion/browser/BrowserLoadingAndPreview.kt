package app.harvester.companion.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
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
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.TabPreviewCache
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineView

// --- Section: BrowserSkeletonArchetype ---

internal enum class SkeletonArchetype {
    SEARCH,
    VIDEO,
    ARTICLE,
    DEFAULT,
}

internal fun classifyUrlArchetype(rawUrl: String): Pair<String, SkeletonArchetype> {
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

// --- Section: BrowserLoadingCanvas ---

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

// --- Section: BrowserPreviewCapture ---

/**
 * Captures hardware-composited tab thumbnails with SurfaceView PixelCopy and Canvas fallbacks.
 */
internal object BrowserPreviewCapture {

    fun schedulePreviewCapture(
        scope: CoroutineScope,
        existingJob: Job?,
        delayMs: Long,
        tabProvider: () -> TabSessionState?,
        engineViewProvider: () -> EngineView?,
    ): Job = existingJob?.cancel().let {
        scope.launch {
            delay(delayMs)
            captureCurrentTabPreview(
                tab = tabProvider(),
                engineView = engineViewProvider(),
                onComplete = null,
            )
        }
    }

    fun captureCurrentTabPreview(
        tab: TabSessionState?,
        engineView: EngineView?,
        onComplete: ((Bitmap?) -> Unit)? = null,
    ) {
        if (tab == null) {
            onComplete?.invoke(null)
            return
        }
        val tabUrl = tab.content.url
        if (tabUrl.isBlank() || tabUrl == "about:blank") {
            onComplete?.invoke(null)
            return
        }

        if (engineView != null) {
            try {
                engineView.captureThumbnail { bmp ->
                    if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
                        TabPreviewCache.put(
                            tabId = tab.id,
                            bitmap = bmp,
                            isPrivate = tab.content.private,
                        )
                        onComplete?.invoke(bmp)
                    } else {
                        captureFallbackSurfaceOrView(
                            tabId = tab.id,
                            isPrivate = tab.content.private,
                            engineView = engineView.asView(),
                            onComplete = onComplete,
                        )
                    }
                }
                return
            } catch (e: Exception) {
                UHLog.w("preview_warn", "Native captureThumbnail failed: ${e.message}")
            }
        }

        captureFallbackSurfaceOrView(
            tabId = tab.id,
            isPrivate = tab.content.private,
            engineView = engineView?.asView(),
            onComplete = onComplete,
        )
    }

    private fun captureFallbackSurfaceOrView(
        tabId: String,
        isPrivate: Boolean,
        engineView: View?,
        onComplete: ((Bitmap?) -> Unit)? = null,
    ) {
        if (engineView == null) {
            onComplete?.invoke(null)
            return
        }
        val surfaceView = findSurfaceView(engineView)
        val holderSurface = try { surfaceView?.holder?.surface } catch (_: Exception) { null }
        if (surfaceView != null &&
            surfaceView.isAttachedToWindow &&
            surfaceView.width > 0 &&
            surfaceView.height > 0 &&
            holderSurface != null &&
            holderSurface.isValid
        ) {
            try {
                val bitmap = Bitmap.createBitmap(
                    surfaceView.width,
                    surfaceView.height,
                    Bitmap.Config.ARGB_8888,
                )
                PixelCopy.request(surfaceView, bitmap, { result ->
                    if (result == PixelCopy.SUCCESS) {
                        TabPreviewCache.put(
                            tabId = tabId,
                            bitmap = bitmap,
                            isPrivate = isPrivate,
                        )
                        onComplete?.invoke(bitmap)
                    } else {
                        onComplete?.invoke(null)
                    }
                }, Handler(Looper.getMainLooper()))
                return
            } catch (e: Exception) {
                if (e !is IllegalArgumentException) {
                    UHLog.w("preview_warn", "Surface PixelCopy failed: ${e.message}")
                }
            }
        }

        try {
            if (engineView.width > 0 && engineView.height > 0) {
                val bmp = Bitmap.createBitmap(
                    engineView.width,
                    engineView.height,
                    Bitmap.Config.ARGB_8888,
                )
                val canvas = Canvas(bmp)
                engineView.draw(canvas)
                TabPreviewCache.put(
                    tabId = tabId,
                    bitmap = bmp,
                    isPrivate = isPrivate,
                )
                onComplete?.invoke(bmp)
                return
            }
        } catch (_: Exception) {}
        onComplete?.invoke(null)
    }

    private fun findSurfaceView(view: View): SurfaceView? {
        if (view is SurfaceView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findSurfaceView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
