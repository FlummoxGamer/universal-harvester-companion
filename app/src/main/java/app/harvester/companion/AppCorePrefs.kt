package app.harvester.companion

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Looper
import android.os.StrictMode
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import app.harvester.companion.privacy.UhPrivacyController
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mozilla.components.concept.engine.mediaquery.PreferredColorScheme

// --- Section: UHBrand ---

object UHBrand {
    const val NAME = "UH"
}

// --- Section: DebugPrefs ---

object DebugPrefs {

    private const val NAME = "uh_debug"
    private const val KEY_VERBOSE = "verbose_logging"
    private const val KEY_PENDING_APK = "pending_apk_path"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun verboseLogging(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_VERBOSE, false)

    fun setVerboseLogging(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_VERBOSE, on).apply()
    }

    fun pendingApk(ctx: Context): String? =
        prefs(ctx).getString(KEY_PENDING_APK, null)

    fun setPendingApk(ctx: Context, path: String?) {
        prefs(ctx).edit().apply {
            if (path == null) remove(KEY_PENDING_APK) else putString(KEY_PENDING_APK, path)
        }.apply()
    }
}

// --- Section: ThemePrefs ---

object ThemePrefs {

    private const val NAME = "uh_theme"
    private const val KEY_MODE = "mode"

    const val MODE_SYSTEM = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    private val _modeFlow = MutableStateFlow<Int?>(null)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getMode(ctx: Context): Int = prefs(ctx).getInt(KEY_MODE, MODE_SYSTEM)

    fun modeFlow(ctx: Context): StateFlow<Int> {
        if (_modeFlow.value == null) {
            _modeFlow.value = getMode(ctx)
        }
        @Suppress("UNCHECKED_CAST")
        return _modeFlow.asStateFlow() as StateFlow<Int>
    }

    fun isDark(ctx: Context, mode: Int = getMode(ctx)): Boolean = when (mode) {
        MODE_DARK -> true
        MODE_LIGHT -> false
        else -> {
            val sysUiMode = android.content.res.Resources.getSystem().configuration.uiMode
            (sysUiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
    }

    fun isAmoled(ctx: Context, mode: Int = getMode(ctx)): Boolean =
        isDark(ctx, mode) && SettingsPrefs.getBool(ctx, SettingsPrefs.K_ENHANCE_DARK, false)

    fun resolveBackgroundColorInt(ctx: Context): Int = when {
        isAmoled(ctx) -> 0xFF000000.toInt()
        isDark(ctx) -> 0xFF0A0F1A.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    /** Exact webpage prepaint cover color matching the Stylo Web Dark Engine palette. */
    fun resolveWebCoverColorInt(ctx: Context): Int = when {
        isAmoled(ctx) -> 0xFF000000.toInt()
        isDark(ctx) -> 0xFF121316.toInt()
        else -> 0xFFFFFFFF.toInt()
    }

    fun resolveWebThemeMode(ctx: Context): String = when {
        isAmoled(ctx) -> "AMOLED"
        isDark(ctx) -> "DARK"
        else -> "LIGHT"
    }

    fun setMode(ctx: Context, mode: Int) {
        prefs(ctx).edit().putInt(KEY_MODE, mode).apply()
        _modeFlow.value = mode
        syncAppCompatNightMode(mode)
        syncEngineColorScheme(ctx, mode)
        try {
            UhPrivacyController.applyAllToEngine(ctx)
        } catch (_: Exception) {}
    }

    fun applyCurrent(ctx: Context) {
        val mode = applyNightModeOnly(ctx)
        syncEngineColorScheme(ctx, mode)
    }

    fun applyNightModeOnly(ctx: Context): Int {
        val mode = getMode(ctx)
        _modeFlow.value = mode
        syncAppCompatNightMode(mode)
        return mode
    }

    private fun syncAppCompatNightMode(mode: Int) {
        val target = when (mode) {
            MODE_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            MODE_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }

    fun syncEngineColorScheme(ctx: Context, mode: Int = getMode(ctx)) {
        try {
            val app = ctx.applicationContext as? UHApp ?: return
            val dark = isDark(ctx, mode)
            app.components.engine.settings.preferredColorScheme = if (dark) {
                PreferredColorScheme.Dark
            } else {
                PreferredColorScheme.Light
            }
            app.components.runtime.settings.preferredColorScheme = if (dark) {
                org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_DARK
            } else {
                org.mozilla.geckoview.GeckoRuntimeSettings.COLOR_SCHEME_LIGHT
            }
        } catch (e: Exception) {
            UHLog.w("theme_warn", "Failed updating engine preferredColorScheme: ${e.message}")
        }
    }

    fun onSystemConfigurationChanged(ctx: Context) {
        val mode = getMode(ctx)
        _modeFlow.value = mode
        syncEngineColorScheme(ctx, mode)
        try {
            UhPrivacyController.applyAllToEngine(ctx)
        } catch (_: Exception) {}
    }
}

// --- Section: StrictModeManager ---

/**
 * Enables non-blocking StrictMode VM leak detection across Dev and Stable builds
 * using a single shared background executor and deduplicated reporting.
 */
object StrictModeManager {

    private val installed = AtomicBoolean(false)
    private val listenerExecutor by lazy {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "uh-strictmode-vm").apply { isDaemon = true }
        }
    }

    fun enableStrictMode(enabled: Boolean = true) {
        if (!enabled) return
        if (Looper.myLooper() != Looper.getMainLooper()) return
        if (!installed.compareAndSet(false, true)) return

        val vmBuilder = StrictMode.VmPolicy.Builder()
            .detectLeakedSqlLiteObjects()
            .detectLeakedClosableObjects()
            .detectLeakedRegistrationObjects()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            vmBuilder.penaltyListener(listenerExecutor) { violation ->
                val cls = violation.javaClass.simpleName
                if (cls == "InstanceCountViolation") return@penaltyListener
                val stackLines = violation.stackTrace.map { it.toString() }
                if (isFrameworkSurfaceFalsePositive(stackLines)) return@penaltyListener

                val topAppFrame = stackLines.firstOrNull { it.contains("app.harvester.companion") }
                    ?: stackLines.firstOrNull().orEmpty()
                val oldPolicy = StrictMode.allowThreadDiskWrites()
                try {
                    UHLog.reportLeak(
                        source = "StrictMode",
                        signature = "sm:$cls:$topAppFrame",
                        summary = "$cls at ${topAppFrame.substringAfterLast('.').ifBlank { "VM" }}",
                        detail = stackLines.take(8).joinToString("\n") { "at $it" },
                    )
                } finally {
                    StrictMode.setThreadPolicy(oldPolicy)
                }
            }
        } else {
            vmBuilder.penaltyLog()
        }

        StrictMode.setVmPolicy(vmBuilder.build())
    }

    private fun isFrameworkSurfaceFalsePositive(stackLines: List<String>): Boolean {
        return stackLines.any { line ->
            line.contains("DisplayEventReceiver") ||
                line.contains("Choreographer") ||
                line.contains("BlastBufferQueue") ||
                line.contains("SurfaceSyncGroup") ||
                line.contains("ThreadedRenderer")
        }
    }
}

/**
 * Safely starts a foreground service without crashing on Android 12+ when the OS
 * restricts background foreground-service launches (ForegroundServiceStartNotAllowedException).
 */
internal fun safeStartForegroundService(
    ctx: Context,
    intent: Intent,
    logTag: String = "fgs",
): Boolean {
    return try {
        ContextCompat.startForegroundService(ctx.applicationContext, intent)
        true
    } catch (e: IllegalStateException) {
        UHLog.w(logTag, "Foreground service start blocked by OS state: ${e.message}")
        false
    } catch (e: SecurityException) {
        UHLog.w(logTag, "Foreground service start denied: ${e.message}")
        false
    } catch (e: Exception) {
        UHLog.w(logTag, "Foreground service start failed: ${e.message}")
        false
    }
}
