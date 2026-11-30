package app.harvester.companion.launcher

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import app.harvester.companion.HomeActivity
import app.harvester.companion.safemode.SafeModeActivity
import java.io.File

class LauncherActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                app.harvester.companion.utils.CrashChecker.checkNativeCrashes(this)
            }
            val safeFlag = File(filesDir, "safe_mode.flag")
            val targetCls = if (safeFlag.exists()) SafeModeActivity::class.java else HomeActivity::class.java
            val nextIntent = Intent(this, targetCls).apply {
                if (targetCls == HomeActivity::class.java && intent != null) {
                    if (intent.data != null) {
                        action = intent.action
                        data = intent.data
                    }
                    intent.extras?.let { putExtras(it) }
                }
                addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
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
