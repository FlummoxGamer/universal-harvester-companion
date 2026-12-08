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
