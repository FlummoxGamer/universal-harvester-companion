package app.harvester.companion.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import app.harvester.companion.UHLog
import app.harvester.companion.browser.tabs.TabPreviewCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mozilla.components.browser.state.state.TabSessionState
import mozilla.components.concept.engine.EngineView

// --- Section: BrowserPreviewCapture ---

/**
 * Captures pixel-exact hardware-composited tab snapshots for switcher cards and
 * zero-dimorph resume transitions, preferring live SurfaceView PixelCopy so
 * viewport aspect ratio matches 1:1 before falling back to GeckoView captureThumbnail.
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

        val androidView = engineView?.asView()
        if (androidView != null && trySurfacePixelCopy(
                tabId = tab.id,
                isPrivate = tab.content.private,
                engineView = androidView,
                onComplete = onComplete,
                onFailure = {
                    captureEngineThumbnailOrCanvas(
                        tab = tab,
                        engineView = engineView,
                        onComplete = onComplete,
                    )
                },
            )
        ) {
            return
        }

        captureEngineThumbnailOrCanvas(
            tab = tab,
            engineView = engineView,
            onComplete = onComplete,
        )
    }

    private fun trySurfacePixelCopy(
        tabId: String,
        isPrivate: Boolean,
        engineView: View,
        onComplete: ((Bitmap?) -> Unit)?,
        onFailure: () -> Unit,
    ): Boolean {
        val surfaceView = findSurfaceView(engineView) ?: return false
        val holderSurface = try { surfaceView.holder?.surface } catch (_: Exception) { null }
        if (!surfaceView.isAttachedToWindow ||
            surfaceView.visibility != View.VISIBLE ||
            surfaceView.width <= 0 ||
            surfaceView.height <= 0 ||
            holderSurface == null ||
            !holderSurface.isValid
        ) {
            return false
        }
        return try {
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
                    if (!bitmap.isRecycled) bitmap.recycle()
                    onFailure()
                }
            }, Handler(Looper.getMainLooper()))
            true
        } catch (e: Exception) {
            if (e !is IllegalArgumentException) {
                UHLog.w("preview_warn", "Surface PixelCopy failed: ${e.message}")
            }
            false
        }
    }

    private fun captureEngineThumbnailOrCanvas(
        tab: TabSessionState,
        engineView: EngineView?,
        onComplete: ((Bitmap?) -> Unit)?,
    ) {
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
                        captureCanvasFallback(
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
        captureCanvasFallback(
            tabId = tab.id,
            isPrivate = tab.content.private,
            engineView = engineView?.asView(),
            onComplete = onComplete,
        )
    }

    private fun captureCanvasFallback(
        tabId: String,
        isPrivate: Boolean,
        engineView: View?,
        onComplete: ((Bitmap?) -> Unit)?,
    ) {
        if (engineView == null) {
            onComplete?.invoke(null)
            return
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
