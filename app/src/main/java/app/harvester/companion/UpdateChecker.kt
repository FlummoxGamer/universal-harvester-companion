package app.harvester.companion

import android.app.Activity
import android.content.Intent
import app.harvester.companion.settings.update.SystemUpdateActivity
import app.harvester.companion.update.PackageInstallerStager

/**
 * Compatibility facade forwarding legacy update entrypoints to [SystemUpdateActivity]
 * and [PackageInstallerStager].
 */
object UpdateChecker {

    fun checkAndPrompt(activity: Activity) {
        activity.startActivity(Intent(activity, SystemUpdateActivity::class.java))
    }

    fun resumePendingInstallIfPossible(activity: Activity) {
        PackageInstallerStager.resumePendingInstallIfPossible(activity)
    }
}
