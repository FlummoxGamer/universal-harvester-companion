package app.harvester.companion

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.tabs.HomeTabLauncher
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

object HomeIntentRouter {

    private const val EXTRA_INTERNAL_ROUTE_TOKEN = "app.harvester.companion.INTERNAL_ROUTE_TOKEN"
    private val approvedInternalUrls = ConcurrentHashMap<String, String>()

    fun createInternalUrlIntent(context: Context, url: String): Intent {
        val intent = Intent(context, HomeActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(url)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (url.startsWith("moz-extension://", ignoreCase = true)) {
            val token = UUID.randomUUID().toString()
            approvedInternalUrls[token] = url
            intent.putExtra(EXTRA_INTERNAL_ROUTE_TOKEN, token)
        }
        return intent
    }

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
            browserViewModel.exitEditMode()
            val components = (activity.application as? UHApp)?.components
            if (components != null) {
                components.useCases.tabsUseCases.selectTab(targetTabId)
                if (controller != null && controller.currentDestination?.id != R.id.browserFragment) {
                    runCatching { controller.navigate(R.id.action_homeFragment_to_browserFragment) }
                }
            }
            return
        }

        val url = intent.data?.toString()?.trim() ?: return
        val internalToken = intent.getStringExtra(EXTRA_INTERNAL_ROUTE_TOKEN)
        intent.removeExtra(EXTRA_INTERNAL_ROUTE_TOKEN)
        val approvedInternal = !internalToken.isNullOrBlank() &&
            approvedInternalUrls.remove(internalToken) == url &&
            url.startsWith("moz-extension://", ignoreCase = true)

        val isSupportedScheme = url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true) ||
            approvedInternal
        if (!isSupportedScheme) {
            UHLog.w("ui_warn", "Ignored unsupported intent URL: $url")
            return
        }
        if (controller == null) {
            UHLog.w("ui_warn", "Cannot handle intent URL before NavController is ready: $url")
            return
        }
        try {
            if (controller.currentDestination?.id == R.id.homeFragment) {
                HomeTabLauncher.openUrlFromHome(
                    context = activity,
                    navController = controller,
                    viewModel = browserViewModel,
                    url = url,
                    isPrivate = false,
                )
            } else {
                browserViewModel.setPendingUrl(url)
                (activity.application as? UHApp)?.components?.useCases?.tabsUseCases?.addTab(
                    url = url,
                    selectTab = true,
                    private = false,
                )
            }
        } catch (e: Exception) {
            UHLog.throwable("ui_error", "Failed to navigate for intent URL: $url", e)
        }
    }
}
