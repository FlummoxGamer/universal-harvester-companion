package app.harvester.companion

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.browser.tabs.HomeTabLauncher
import app.harvester.companion.media.UhMediaController
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab

// --- Section: HomeIntentRouter ---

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

// --- Section: HomePipController ---

class HomePipController(
    private val activity: HomeActivity,
    private val browserViewModel: BrowserViewModel,
) {
    companion object {
        private const val ACTION_PIP_REPLAY_10 = "app.harvester.companion.pip.REPLAY_10"
        private const val ACTION_PIP_TOGGLE_PLAY = "app.harvester.companion.pip.TOGGLE_PLAY"
        private const val ACTION_PIP_FORWARD_10 = "app.harvester.companion.pip.FORWARD_10"
    }

    private var receiverRegistered = false
    @Volatile
    var isInPipMode: Boolean = false
        private set

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_REPLAY_10 -> UhMediaController.seekRelative(-10L)
                ACTION_PIP_TOGGLE_PLAY -> UhMediaController.togglePlayPause()
                ACTION_PIP_FORWARD_10 -> UhMediaController.seekRelative(10L)
            }
        }
    }

    fun register(scope: LifecycleCoroutineScope) {
        try {
            val filter = IntentFilter().apply {
                addAction(ACTION_PIP_REPLAY_10)
                addAction(ACTION_PIP_TOGGLE_PLAY)
                addAction(ACTION_PIP_FORWARD_10)
            }
            ContextCompat.registerReceiver(
                activity,
                pipActionReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        } catch (e: Exception) {
            UHLog.w("media", "Failed registering PiP action receiver: ${e.message}")
        }

        scope.launch {
            var lastPlaying: Boolean? = null
            UhMediaController.state.collect { snap ->
                if (isInPipMode && lastPlaying != snap.isPlaying) {
                    lastPlaying = snap.isPlaying
                    runCatching {
                        activity.setPictureInPictureParams(buildPipParams(snap.isPlaying))
                    }
                } else if (!isInPipMode) {
                    lastPlaying = null
                }
            }
        }
    }

    fun unregister() {
        if (receiverRegistered) {
            runCatching { activity.unregisterReceiver(pipActionReceiver) }
            receiverRegistered = false
        }
    }

    fun tryEnterPipIfVideoPlaying(isOnBrowserDestination: Boolean) {
        if (!SettingsPrefs.getBool(activity, SettingsPrefs.K_PIP_ENABLED, true)) return
        if (!isOnBrowserDestination) return
        val tab = (activity.application as? UHApp)?.components?.store?.state?.selectedTab ?: return

        if (UhMediaController.hasActivePlayingVideo(tab)) {
            try {
                GeckoWebExtensionBridge.setPipVideoIsolation(true)
                browserViewModel.setPipMode(true)
                val params = buildPipParams(isPlaying = true)
                val entered = activity.enterPictureInPictureMode(params)
                if (!entered) {
                    GeckoWebExtensionBridge.setPipVideoIsolation(false)
                    browserViewModel.setPipMode(false)
                }
            } catch (e: Exception) {
                GeckoWebExtensionBridge.setPipVideoIsolation(false)
                browserViewModel.setPipMode(false)
                UHLog.w("media", "PiP entry skipped: ${e.message}")
            }
        }
    }

    fun onPipModeChanged(active: Boolean) {
        isInPipMode = active
        browserViewModel.setPipMode(active)
        GeckoWebExtensionBridge.setPipVideoIsolation(active)
    }

    private fun buildPipParams(isPlaying: Boolean): PictureInPictureParams {
        val replayAction = RemoteAction(
            Icon.createWithResource(activity, R.drawable.uh_ic_media_replay10_24),
            "Rewind 10s",
            "Rewind 10 seconds",
            pipPendingIntent(ACTION_PIP_REPLAY_10, 201),
        )
        val playPauseAction = RemoteAction(
            Icon.createWithResource(
                activity,
                if (isPlaying) R.drawable.uh_ic_media_pause_24 else R.drawable.uh_ic_media_play_24,
            ),
            if (isPlaying) "Pause" else "Play",
            if (isPlaying) "Pause playback" else "Resume playback",
            pipPendingIntent(ACTION_PIP_TOGGLE_PLAY, 202),
        )
        val forwardAction = RemoteAction(
            Icon.createWithResource(activity, R.drawable.uh_ic_media_forward10_24),
            "Forward 10s",
            "Forward 10 seconds",
            pipPendingIntent(ACTION_PIP_FORWARD_10, 203),
        )

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(UhMediaController.resolveActiveVideoAspectRatio())
            .setActions(listOf(replayAction, playPauseAction, forwardAction))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun pipPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(action).apply { setPackage(activity.packageName) }
        return PendingIntent.getBroadcast(
            activity,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
