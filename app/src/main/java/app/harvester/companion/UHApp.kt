package app.harvester.companion

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import app.harvester.companion.privacy.UhShieldEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import xcrash.ICrashCallback
import xcrash.XCrash
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class UHApp : Application(), coil.ImageLoaderFactory {

    private val coreInitStarted = AtomicBoolean(false)
    private val cachesPreloadStarted = AtomicBoolean(false)
    @Volatile
    private var coreInitialized = false

    private val _coreReadyFlow = MutableStateFlow(false)
    val coreReadyFlow: StateFlow<Boolean> = _coreReadyFlow.asStateFlow()

    val components by lazy { Components(this) }
    val applicationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            UHLog.e("scope", "Unhandled coroutine error: ${throwable.message}")
        }
    )

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Only arm XCrash in the primary browser process and never while safe_mode.flag is active.
        val procName = resolveProcessName(base)
        if (procName == base.packageName && !File(base.filesDir, "safe_mode.flag").exists()) {
            initXCrash(base)
        }
    }

    fun isCoreInitialized(): Boolean = coreInitialized

    private val deferredPostInitStarted = AtomicBoolean(false)

    /** Pre-warms disk-backed stores on IO threads while the Compose splash and Home shell render. */
    fun preloadStartupCachesAsync() {
        if (!cachesPreloadStarted.compareAndSet(false, true)) return
        applicationScope.launch {
            val ctx = applicationContext
            runCatching { TabPreviewCache.init(ctx) }
            runCatching { TabGroupStore.init(ctx) }
            runCatching { TabHistoryStore.init(ctx) }
            runCatching { TabMetaStore.init(ctx) }
            runCatching { UhShieldEngine.init(ctx) }
            runCatching { components.initPlacesOnIo() }
        }
    }

    fun ensureCoreInitialized(startedActivityCount: Int = 1) {
        if (coreInitialized) return
        if (!coreInitStarted.compareAndSet(false, true)) return
        val initStart = System.currentTimeMillis()
        try {
            ThemePrefs.syncEngineColorScheme(this)
            // Touch store once to initialize essential Engine + BrowserStore + built-in bridge
            components.store
            app.harvester.companion.core.lifecycle.AppSleepManager.init(
                application = this,
                appComponents = components,
                initialStartedActivities = startedActivityCount
            )
            coreInitialized = true
            _coreReadyFlow.value = true
            UHLog.d("perf", "Core initialized cleanly: ${System.currentTimeMillis() - initStart}ms")
        } catch (t: Throwable) {
            coreInitStarted.set(false)
            UHLog.throwable("perf", "Lazy core initialization failed", t)
        }
    }

    /** Runs secondary subsystem registration after first interactive paint so launch stays fast. */
    fun runDeferredPostStartupInit() {
        if (!coreInitialized) return
        if (!deferredPostInitStarted.compareAndSet(false, true)) return
        try {
            components.initDeferredSubsystems()
            components.store.dispatch(mozilla.components.browser.state.action.DownloadAction.RestoreDownloadsStateAction)
            applicationScope.launch {
                runCatching { components.initPlacesOnIo() }
            }
        } catch (t: Throwable) {
            deferredPostInitStarted.set(false)
            UHLog.throwable("perf", "Deferred post-startup init failed", t)
        }
    }

    override fun onCreate() {
        val start = System.currentTimeMillis()
        super.onCreate()

        val procName = resolveProcessName(this)
        if (procName != applicationContext.packageName) {
            return
        }
        if (app.harvester.companion.utils.CrashChecker.shouldEnterSafeModeOnLaunch(this)) {
            return
        }

        UHLog.init(this)
        SessionRecorder.init(this)
        ThemePrefs.applyNightModeOnly(this)
        movePendingCrashFile()

        applicationScope.launch {
            // Delay periodic worker registration so cold launch UI frames remain uncontended.
            delay(2_000L)
            try {
                val req = PeriodicWorkRequestBuilder<CleanupWorker>(6, TimeUnit.HOURS).build()
                WorkManager.getInstance(this@UHApp).enqueueUniquePeriodicWork(
                    "uh_cleanup",
                    ExistingPeriodicWorkPolicy.KEEP,
                    req,
                )
            } catch (_: Exception) {}
        }

        if (BuildConfig.DEBUG) {
            StrictModeManager.enableStrictMode(true)
            LeakCanarySetup.setup(this)
        }

        UHLog.d("perf", "App onCreate: ${System.currentTimeMillis() - start}ms")
    }

    override fun newImageLoader(): coil.ImageLoader {
        return coil.ImageLoader.Builder(this)
            .components {
                add(coil.decode.VideoFrameDecoder.Factory())
                add(coil.decode.GifDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }

    private fun resolveProcessName(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val name = Application.getProcessName()
            if (!name.isNullOrBlank()) return name
        }
        return try {
            val pid = Process.myPid()
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName ?: context.packageName
        } catch (_: Exception) {
            context.packageName
        }
    }

    private fun movePendingCrashFile() {
        try {
            val crashFile = File(filesDir, "last_crash.txt")
            if (crashFile.exists()) {
                val crashDir = File(filesDir, "crashes").apply { mkdirs() }
                crashFile.renameTo(File(crashDir, "crash_${System.currentTimeMillis()}.txt"))
            }
        } catch (_: Exception) {}
    }

    private fun initXCrash(context: Context) {
        try {
            val params = XCrash.InitParameters()
            params.setAppVersion(BuildConfig.VERSION_NAME)
            params.setLogDir("${context.filesDir.absolutePath}/crashes")

            val callback = ICrashCallback { logPath, emergency ->
                try {
                    val crashFile = File(context.filesDir, "last_crash.txt")
                    val content = if (!logPath.isNullOrBlank() && File(logPath).exists()) {
                        File(logPath).readText()
                    } else {
                        emergency ?: "Unknown Crash"
                    }
                    crashFile.writeText(content)
                    File(context.filesDir, "safe_mode.flag").createNewFile()
                } catch (_: Exception) {}
            }

            params.setJavaCallback(callback)
            params.setNativeCallback(callback)
            params.setAnrCallback(callback)

            XCrash.init(context, params)
        } catch (_: Throwable) {}
    }
}
