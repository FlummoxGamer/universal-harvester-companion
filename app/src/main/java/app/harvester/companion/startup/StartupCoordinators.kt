package app.harvester.companion.startup

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.toolbar.UHAddressBar
import com.google.mlkit.common.sdkinternal.MlKitContext
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean

// --- Section: InstantHomeToolbarShell ---

/**
 * Lightweight zero-store toolbar shell shown on Frame 1 before GeckoRuntime and
 * BrowserStore finish warming up, matching UhGlobalToolbar's exact layout to avoid jumps.
 */
@Composable
fun InstantHomeToolbarShell(
    viewModel: BrowserViewModel,
    onRequestWarmAndEdit: () -> Unit,
    onRequestWarmOnly: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isEditing by viewModel.isEditing.collectAsState()
    val isBarBottom by viewModel.isBarBottom.collectAsState()
    val searchEngine by viewModel.searchEngine.collectAsState()
    val barModifier = if (isBarBottom) Modifier.navigationBarsPadding() else Modifier.statusBarsPadding()

    androidx.activity.compose.BackHandler(enabled = isEditing) {
        viewModel.exitEditMode()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = if (isBarBottom) Alignment.BottomCenter else Alignment.TopCenter,
    ) {
        UHAddressBar(
            url = "",
            isEditing = false,
            tabCount = 0,
            iconState = 0,
            isWallpaperActive = true,
            editText = "",
            isBarBottom = isBarBottom,
            onEditTextChanged = {},
            onSubmit = {},
            onEditStart = onRequestWarmAndEdit,
            onClear = {},
            onSearchEngineClick = onRequestWarmAndEdit,
            onLockClick = onRequestWarmOnly,
            onScriptMenuClick = onRequestWarmOnly,
            onMenuClick = onRequestWarmOnly,
            onTabCountClick = onRequestWarmOnly,
            searchEngine = searchEngine,
            modifier = barModifier,
        )
    }
}

// --- Section: MlKitLazyInit ---

/**
 * Lazily initializes ML Kit off the cold-start critical path since MlKitInitProvider is disabled
 * in AndroidManifest.xml. Safe to call repeatedly from any thread before OCR or Language ID.
 */
object MlKitLazyInit {
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    fun registerAppContext(context: Context) {
        appContext = context.applicationContext
    }

    fun ensureInitialized(context: Context? = null): Boolean {
        if (initialized.get()) return true
        val ctx = context?.applicationContext ?: appContext ?: return false
        synchronized(this) {
            if (initialized.get()) return true
            return try {
                MlKitContext.initializeIfNeeded(ctx)
                initialized.set(true)
                true
            } catch (t: Throwable) {
                UHLog.w("startup", "ML Kit lazy init failed: ${t.message}")
                false
            }
        }
    }
}

// --- Section: StartupSessionState ---

/**
 * Tracks process-level cold start state so the custom splash only plays once per process launch
 * and warm resumes open instantaneously.
 */
object StartupSessionState {
    private val coldSplashConsumed = AtomicBoolean(false)

    fun shouldShowColdSplash(): Boolean = !coldSplashConsumed.get()

    fun markColdSplashShown() {
        coldSplashConsumed.set(true)
    }
}

// --- Section: StartupWarmupCoordinator ---

/**
 * Coordinates two-stage visual-completeness startup: Frame 1 paints the splash cleanly,
 * then NavHost mounts, and finally engine/store/subsystems warm off the UI critical path.
 */
class StartupWarmupCoordinator(
    private val activity: HomeActivity,
    private val onFirstFramePainted: () -> Unit,
    private val onCoreReady: () -> Unit,
) {
    private var started = false
    private var coreQueued = false
    private var readyNotified = false

    fun scheduleWarmupAfterFirstDraw() {
        if (started || activity.isFinishing || activity.isDestroyed) return
        started = true
        val app = activity.application as? UHApp ?: return

        app.preloadStartupCachesAsync()

        if (app.isCoreInitialized()) {
            onFirstFramePainted()
            notifyReadyOnce()
            app.visualCompletenessQueue.markVisuallyComplete()
            scheduleDeferredSubsystems(app)
            return
        }

        enqueueCoreWarmup(app)

        Choreographer.getInstance().postFrameCallback {
            if (activity.isFinishing || activity.isDestroyed) return@postFrameCallback
            val decor = activity.window?.decorView
            if (decor != null) {
                decor.post {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onFirstFramePainted()
                    }
                }
            } else {
                onFirstFramePainted()
            }
        }
    }

    /** Signals that the Home surface is attached so queued engine and subsystem tasks can run. */
    fun markHomeVisuallyReady() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        enqueueCoreWarmup(app)
        app.visualCompletenessQueue.markVisuallyComplete()
    }

    fun warmImmediatelyIfNeeded() {
        if (activity.isFinishing || activity.isDestroyed) return
        val app = activity.application as? UHApp ?: return
        onFirstFramePainted()
        app.preloadStartupCachesAsync()
        app.ensureCoreInitialized(startedActivityCount = 1)
        app.visualCompletenessQueue.markVisuallyComplete()
        app.runDeferredPostStartupInit()
        notifyReadyOnce()
    }

    private fun enqueueCoreWarmup(app: UHApp) {
        if (coreQueued) return
        coreQueued = true
        app.visualCompletenessQueue.enqueue {
            if (activity.isFinishing || activity.isDestroyed) return@enqueue
            app.ensureCoreInitialized(startedActivityCount = 1)
            app.components.warmIdleContentProcess()
            notifyReadyOnce()
            scheduleDeferredSubsystems(app)
        }
    }

    private fun scheduleDeferredSubsystems(app: UHApp) {
        val decor = activity.window?.decorView
        if (decor != null) {
            decor.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) {
                    app.runDeferredPostStartupInit()
                }
            }, 140L)
        } else {
            app.runDeferredPostStartupInit()
        }
    }

    private fun notifyReadyOnce() {
        if (readyNotified) return
        readyNotified = true
        onCoreReady()
    }
}

// --- Section: VisualCompletenessQueue ---

/**
 * Defers non-critical startup work until the first Home frame is visually complete,
 * keeping cold launch rendering uncontended.
 */
class VisualCompletenessQueue(
    private val mainHandler: Handler = Handler(Looper.getMainLooper()),
) {
    private val lock = Any()
    private val queue = ArrayDeque<() -> Unit>()
    private val visuallyComplete = AtomicBoolean(false)

    fun isVisuallyComplete(): Boolean = visuallyComplete.get()

    fun enqueue(task: () -> Unit) {
        if (visuallyComplete.get()) {
            mainHandler.post(task)
            return
        }
        val runImmediately = synchronized(lock) {
            if (visuallyComplete.get()) {
                true
            } else {
                queue.addLast(task)
                false
            }
        }
        if (runImmediately) {
            mainHandler.post(task)
        }
    }

    fun markVisuallyComplete() {
        if (!visuallyComplete.compareAndSet(false, true)) return
        val pending = synchronized(lock) {
            val copy = ArrayList<() -> Unit>(queue.size)
            while (queue.isNotEmpty()) {
                copy.add(queue.removeFirst())
            }
            copy
        }
        for (task in pending) {
            mainHandler.post(task)
        }
    }
}
