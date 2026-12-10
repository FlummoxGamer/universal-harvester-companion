package app.harvester.companion

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.harvester.companion.browser.tabs.TabGroupStore
import app.harvester.companion.browser.tabs.TabHistoryStore
import app.harvester.companion.browser.tabs.TabMetaStore
import app.harvester.companion.browser.tabs.TabPreviewCache
import app.harvester.companion.components.Components
import app.harvester.companion.core.lifecycle.AppSleepManager
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.privacy.VpnNetworkMonitor
import app.harvester.companion.startup.MlKitLazyInit
import app.harvester.companion.startup.VisualCompletenessQueue
import app.harvester.companion.update.PackageInstallerStager
import app.harvester.companion.userscript.UserscriptUpdater
import app.harvester.companion.utils.CrashChecker
import app.harvester.companion.utils.CrashSanitizer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mozilla.components.browser.state.action.DownloadAction
import xcrash.ICrashCallback
import xcrash.XCrash
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class UHApp : Application(), coil.ImageLoaderFactory, Configuration.Provider {

    private val coreInitLock = Any()
    private val cachesPreloadStarted = AtomicBoolean(false)
    private val deferredPostInitStarted = AtomicBoolean(false)
    private val xcrashInitStarted = AtomicBoolean(false)
    @Volatile
    private var coreInitialized = false

    @Volatile
    var safeModeEvaluated: Boolean = false
        private set

    @Volatile
    var safeModeTriggeredOnLaunch: Boolean = false
        private set

    private val _coreReadyFlow = MutableStateFlow(false)
    val coreReadyFlow: StateFlow<Boolean> = _coreReadyFlow.asStateFlow()

    val visualCompletenessQueue = VisualCompletenessQueue()
    val components by lazy { Components(this) }

    val applicationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, throwable ->
            UHLog.e("scope", "Unhandled coroutine error: ${throwable.message}")
        }
    )

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(Log.ERROR)
            .build()

    fun isCoreInitialized(): Boolean = coreInitialized

    /** Pre-warms disk-backed stores on IO threads off the UI critical path. */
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
        synchronized(coreInitLock) {
            if (coreInitialized) return
            val initStart = System.currentTimeMillis()
            try {
                ThemePrefs.syncEngineColorScheme(this)
                components.store
                AppSleepManager.init(
                    application = this,
                    appComponents = components,
                    initialStartedActivities = startedActivityCount
                )
                coreInitialized = true
                _coreReadyFlow.value = true
                UHLog.d("perf", "Core initialized cleanly: ${System.currentTimeMillis() - initStart}ms")
            } catch (t: Throwable) {
                UHLog.throwable("perf", "Lazy core initialization failed", t)
            }
        }
    }

    /** Runs secondary subsystem registration after first interactive paint. */
    fun runDeferredPostStartupInit() {
        if (!coreInitialized) return
        if (!deferredPostInitStarted.compareAndSet(false, true)) return
        try {
            components.initDeferredSubsystems()
            components.store.dispatch(DownloadAction.RestoreDownloadsStateAction)
            applicationScope.launch {
                runCatching { VpnNetworkMonitor.init(this@UHApp) }
                runCatching { components.initPlacesOnIo() }
                runCatching { MlKitLazyInit.ensureInitialized(this@UHApp) }
                delay(5_000L)
                runCatching { UserscriptUpdater.autoUpdateIfDue(this@UHApp) }
            }
        } catch (t: Throwable) {
            deferredPostInitStarted.set(false)
            UHLog.throwable("perf", "Deferred post-startup init failed", t)
        }
    }

    override fun onCreate() {
        val start = System.currentTimeMillis()
        super.onCreate()

        // Non-primary processes (:safemode, engine content/GPU) skip all browser startup work.
        val procName = resolveProcessName(this)
        if (procName != applicationContext.packageName) {
            return
        }

        UHLog.attachContext(this)
        PackageInstallerStager.registerLifecycle(this)
        MlKitLazyInit.registerAppContext(this)

        // Crash-first gate runs ONCE before any browser or storage component initializes.
        val enterSafeMode = CrashChecker.shouldEnterSafeModeOnLaunch(this)
        safeModeTriggeredOnLaunch = enterSafeMode
        safeModeEvaluated = true
        if (enterSafeMode) {
            return
        }

        ThemePrefs.applyNightModeOnly(this)
        SettingsPrefs.runDefaultsMigrationIfNeeded(this)

        // Install Dev silent LeakCanary or Stable zero-freeze UhLeakWatcher before any Activity launches.
        LeakCanarySetup.setup(this)

        // Arm crash handler, logging, and housekeeping off the main thread so Frame 1 paints fast.
        applicationScope.launch {
            armXCrashIfClean(this@UHApp)
            runCatching { UHLog.init(this@UHApp) }
            runCatching { SessionRecorder.init(this@UHApp) }
            movePendingCrashFile()
            runCatching { app.harvester.companion.update.UpdateCacheManager.cleanStaleApkAfterUpgrade(this@UHApp) }
            runCatching { app.harvester.companion.wallpaper.WallpaperMediaCache.sweepOrphanedTempFiles(this@UHApp) }
            UHLog.d("perf", "Async startup housekeeping finished: ${System.currentTimeMillis() - start}ms")
        }

        visualCompletenessQueue.enqueue {
            StrictModeManager.enableStrictMode(true)
            schedulePeriodicCleanupWorker()
        }
        UHLog.d("perf", "App onCreate main-thread cost: ${System.currentTimeMillis() - start}ms")
    }

    private fun schedulePeriodicCleanupWorker() {
        applicationScope.launch {
            delay(2_500L)
            runCatching {
                val req = PeriodicWorkRequestBuilder<CleanupWorker>(6, TimeUnit.HOURS).build()
                WorkManager.getInstance(this@UHApp).enqueueUniquePeriodicWork(
                    "uh_cleanup",
                    ExistingPeriodicWorkPolicy.KEEP,
                    req,
                )
            }
        }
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
        runCatching {
            val crashFile = File(filesDir, "last_crash.txt")
            if (crashFile.exists()) {
                val crashDir = File(filesDir, "crashes").apply { mkdirs() }
                crashFile.renameTo(File(crashDir, "crash_${System.currentTimeMillis()}.txt"))
            }
        }
    }

    private fun armXCrashIfClean(context: Context) {
        if (!xcrashInitStarted.compareAndSet(false, true)) return
        if (File(context.filesDir, "safe_mode.flag").exists()) return
        try {
            val params = XCrash.InitParameters()
            params.setAppVersion(BuildConfig.VERSION_NAME)
            params.setLogDir("${context.filesDir.absolutePath}/crashes")

            val callback = ICrashCallback { logPath, emergency ->
                runCatching {
                    val crashFile = File(context.filesDir, "last_crash.txt")
                    val rawContent = if (!logPath.isNullOrBlank() && File(logPath).exists()) {
                        File(logPath).readText()
                    } else {
                        emergency ?: "Unknown Crash"
                    }
                    val sanitized = CrashSanitizer.sanitize(rawContent)
                    crashFile.writeText(sanitized)
                    if (!logPath.isNullOrBlank()) {
                        val rawFile = File(logPath)
                        if (rawFile.exists()) {
                            runCatching { rawFile.writeText(sanitized) }
                        }
                    }
                    File(context.filesDir, "safe_mode.flag").createNewFile()
                }
            }

            params.setJavaCallback(callback)
            params.setNativeCallback(callback)
            params.setAnrCallback(callback)

            XCrash.init(context, params)
        } catch (_: Throwable) {}
    }
}
