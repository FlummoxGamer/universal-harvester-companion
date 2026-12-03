package app.harvester.companion

import android.content.Intent
import android.os.Bundle
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import app.harvester.companion.browser.BrowserViewModel

object HomeIntentRouter {

    fun navigateFromMenu(activity: HomeActivity, controller: NavController?, destinationId: Int) {
        activity.window?.decorView?.post {
            val navCtrl = controller ?: return@post
            try {
                if (navCtrl.currentDestination?.id == destinationId) return@post
                val options = NavOptions.Builder()
                    .setLaunchSingleTop(true)
                    .build()
                navCtrl.navigate(destinationId, null, options)
            } catch (e: Exception) {
                UHLog.throwable("ui_error", "Menu navigation failed for destination $destinationId", e)
            }
        }
    }

    fun handleIntent(
        activity: HomeActivity,
        intent: Intent?,
        controller: NavController?,
        browserViewModel: BrowserViewModel,
    ) {
        if (intent == null) return

        val targetTabId = intent.getStringExtra(HomeActivity.EXTRA_SELECT_TAB_ID)
        if (!targetTabId.isNullOrBlank()) {
            intent.removeExtra(HomeActivity.EXTRA_SELECT_TAB_ID)
            val components = (activity.application as? UHApp)?.components
            if (components != null) {
                components.useCases.tabsUseCases.selectTab(targetTabId)
                if (controller != null && controller.currentDestination?.id != R.id.browserFragment) {
                    runCatching { controller.navigate(R.id.action_homeFragment_to_browserFragment) }
                }
            }
            return
        }

        val url = intent.data?.toString() ?: return
        val isSupportedScheme = url.startsWith("http://") ||
            url.startsWith("https://") ||
            url.startsWith("moz-extension://")
        if (!isSupportedScheme) {
            UHLog.w("ui_warn", "Ignored unsupported intent URL: $url")
            return
        }
        if (controller == null) {
            UHLog.w("ui_warn", "Cannot handle intent URL before NavController is ready: $url")
            return
        }
        try {
            browserViewModel.setPendingUrl(url)
            if (controller.currentDestination?.id == R.id.homeFragment) {
                val bundle = Bundle().apply { putString("url", url) }
                controller.navigate(R.id.action_homeFragment_to_browserFragment, bundle)
            } else {
                (activity.application as? UHApp)?.components?.useCases?.sessionUseCases?.loadUrl(url)
            }
        } catch (e: Exception) {
            UHLog.throwable("ui_error", "Failed to navigate for intent URL: $url", e)
        }
    }
}
