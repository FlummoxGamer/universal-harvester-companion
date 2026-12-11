package app.harvester.companion.utils.phoenix

import android.app.Activity
import android.app.ActivityManager
import android.app.IntentService
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
import android.content.Intent.FLAG_ACTIVITY_NEW_TASK
import android.content.pm.PackageManager.FEATURE_LEANBACK
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.StrictMode
import java.util.ArrayList

/**
 * Idiomatic Kotlin process-restart utility used by Safe Mode recovery to cleanly kill
 * the main process and relaunch the app from an isolated `:phoenix` process.
 */
object ProcessPhoenix {
    internal const val KEY_RESTART_INTENT = "phoenix_restart_intent"
    internal const val KEY_RESTART_INTENTS = "phoenix_restart_intents"
    internal const val KEY_MAIN_PROCESS_PID = "phoenix_main_process_pid"

    @JvmStatic
    fun triggerRebirth(context: Context) {
        triggerRebirth(context, getRestartIntent(context))
    }

    @JvmStatic
    fun triggerRebirth(context: Context, targetClass: Class<out Activity>) {
        triggerRebirth(context, Intent(context, targetClass))
    }

    @JvmStatic
    fun triggerRebirth(context: Context, vararg nextIntents: Intent) {
        require(nextIntents.isNotEmpty()) { "intents cannot be empty" }
        nextIntents[0].addFlags(FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_CLEAR_TASK)

        val intent = Intent(context, PhoenixActivity::class.java).apply {
            addFlags(FLAG_ACTIVITY_NEW_TASK)
            putParcelableArrayListExtra(KEY_RESTART_INTENTS, ArrayList(nextIntents.asList()))
            putExtra(KEY_MAIN_PROCESS_PID, Process.myPid())
        }
        context.startActivity(intent)
    }

    @JvmStatic
    fun triggerServiceRebirth(context: Context, targetClass: Class<out Service>) {
        triggerServiceRebirth(context, Intent(context, targetClass))
    }

    @JvmStatic
    fun triggerServiceRebirth(context: Context, nextIntent: Intent) {
        val intent = Intent(context, PhoenixService::class.java).apply {
            putExtra(KEY_RESTART_INTENT, nextIntent)
            putExtra(KEY_MAIN_PROCESS_PID, Process.myPid())
        }
        context.startService(intent)
    }

    @JvmStatic
    fun isPhoenixProcess(context: Context): Boolean {
        val currentPid = Process.myPid()
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        val runningProcesses = manager.runningAppProcesses ?: return false
        return runningProcesses.any { info ->
            info.pid == currentPid && info.processName.endsWith(":phoenix")
        }
    }

    private fun getRestartIntent(context: Context): Intent {
        val packageName = context.packageName
        val packageManager = context.packageManager
        val leanbackIntent = if (packageManager.hasSystemFeature(FEATURE_LEANBACK)) {
            packageManager.getLeanbackLaunchIntentForPackage(packageName)
        } else {
            null
        }
        val defaultIntent = leanbackIntent ?: packageManager.getLaunchIntentForPackage(packageName)
        if (defaultIntent != null) return defaultIntent
        error(
            "Unable to determine default activity for $packageName. " +
                "Does an activity specify the DEFAULT category in its intent filter?",
        )
    }
}

class PhoenixActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mainPid = intent?.getIntExtra(ProcessPhoenix.KEY_MAIN_PROCESS_PID, -1) ?: -1
        if (mainPid > 0) {
            Process.killProcess(mainPid)
        }

        val intentsList: ArrayList<Intent>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableArrayListExtra(ProcessPhoenix.KEY_RESTART_INTENTS, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableArrayListExtra(ProcessPhoenix.KEY_RESTART_INTENTS)
        }

        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.S) {
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder(StrictMode.getVmPolicy())
                    .permitUnsafeIntentLaunch()
                    .build(),
            )
        }

        val intents = intentsList?.toTypedArray()
        if (!intents.isNullOrEmpty()) {
            startActivities(intents)
        }
        finish()
        Runtime.getRuntime().exit(0)
    }
}

@Suppress("DEPRECATION")
class PhoenixService : IntentService("PhoenixService") {

    override fun onHandleIntent(intent: Intent?) {
        if (intent == null) return

        val mainPid = intent.getIntExtra(ProcessPhoenix.KEY_MAIN_PROCESS_PID, -1)
        if (mainPid > 0) {
            Process.killProcess(mainPid)
        }

        val nextIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(ProcessPhoenix.KEY_RESTART_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(ProcessPhoenix.KEY_RESTART_INTENT)
        }

        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.S) {
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder(StrictMode.getVmPolicy())
                    .permitUnsafeIntentLaunch()
                    .build(),
            )
        }

        if (nextIntent != null) {
            if (!app.harvester.companion.safeStartForegroundService(this, nextIntent, "phoenix")) {
                runCatching { startService(nextIntent) }
            }
        }

        Runtime.getRuntime().exit(0)
    }
}
