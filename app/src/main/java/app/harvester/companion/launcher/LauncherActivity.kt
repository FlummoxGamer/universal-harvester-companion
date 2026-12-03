package app.harvester.companion.launcher

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.harvester.companion.HomeActivity
import app.harvester.companion.ThemePrefs
import app.harvester.companion.safemode.SafeModeActivity
import app.harvester.companion.utils.CrashChecker

/**
 * Isolated lightweight (:gate) entry activity.
 * Runs CrashChecker before the main browser process starts any Gecko or app state,
 * routing safely to SafeModeActivity (:safemode) or HomeActivity.
 */
class LauncherActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.applyNightModeOnly(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        super.onCreate(savedInstanceState)

        val enterSafeMode = CrashChecker.shouldEnterSafeModeOnLaunch(this)
        val targetCls = if (enterSafeMode) SafeModeActivity::class.java else HomeActivity::class.java

        val nextIntent = Intent(this, targetCls).apply {
            if (targetCls == HomeActivity::class.java && intent != null) {
                if (intent.data != null) {
                    action = intent.action
                    data = intent.data
                }
                intent.extras?.let { putExtras(it) }
            }
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            if (enterSafeMode) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
        }

        try {
            startActivity(nextIntent)
        } catch (_: Throwable) {
            startActivity(
                Intent(this, HomeActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            )
        }
        disableTransitionAnimation()
        finish()
    }

    private fun disableTransitionAnimation() {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        } catch (_: Exception) {}
    }
}
