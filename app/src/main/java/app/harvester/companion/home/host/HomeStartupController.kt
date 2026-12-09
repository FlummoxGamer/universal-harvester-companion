package app.harvester.companion.home.host

import android.content.Intent
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.startup.StartupSessionState
import app.harvester.companion.utils.CrashChecker

/**
 * Coordinates safe-mode launch routing, direct-intent classification, and cold-only splash policy.
 */
internal object HomeStartupController {

    fun shouldRedirectToSafeMode(activity: HomeActivity): Boolean {
        val app = activity.application as? UHApp
        if (app != null && app.safeModeEvaluated) {
            return app.safeModeTriggeredOnLaunch
        }
        return CrashChecker.shouldEnterSafeModeOnLaunch(activity)
    }

    fun redirectToSafeMode(activity: HomeActivity) {
        activity.startActivity(
            Intent(activity, SafeModeActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
        )
        activity.finish()
    }

    fun hasDirectActionIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        if (!intent.getStringExtra(HomeActivity.EXTRA_SELECT_TAB_ID).isNullOrBlank()) return true
        val url = intent.data?.toString()?.trim() ?: return false
        return url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
    }

    fun shouldShowColdSplash(app: UHApp?, intent: Intent?): Boolean {
        if (!StartupSessionState.shouldShowColdSplash()) return false
        if (app?.isCoreInitialized() == true) {
            StartupSessionState.markColdSplashShown()
            return false
        }
        if (hasDirectActionIntent(intent)) {
            StartupSessionState.markColdSplashShown()
            return false
        }
        return true
    }
}
