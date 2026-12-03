package app.harvester.companion

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import app.harvester.companion.browser.BrowserViewModel
import app.harvester.companion.media.UhMediaController
import kotlinx.coroutines.launch
import mozilla.components.browser.state.selector.selectedTab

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
