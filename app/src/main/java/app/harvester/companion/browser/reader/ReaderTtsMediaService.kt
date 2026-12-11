package app.harvester.companion.browser.reader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import app.harvester.companion.HomeActivity
import app.harvester.companion.UHApp
import app.harvester.companion.UHLog
import app.harvester.companion.safeStartForegroundService
import app.harvester.companion.theme.UhIconId
import app.harvester.companion.theme.UhSystemIconHelper
import mozilla.components.browser.state.selector.selectedTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Dedicated Media-Style Foreground Service for Reader Mode Read Aloud (TTS).
 *
 * Provides smooth OS media player integration with:
 * - Play / Pause toggle
 * - Previous / Next sentence navigation
 * - Playback speed cycle (0.8x -> 2.0x)
 * - Stop & close Read Aloud
 * - Live sentence progress & article title with headphone-disconnect auto-pause
 */
class ReaderTtsMediaService : Service() {

    companion object {
        const val CHANNEL_ID = "uh_reader_tts_playback"
        const val NOTIFICATION_ID = 4094

        const val ACTION_SYNC = "app.harvester.companion.reader.TTS_SYNC"
        const val ACTION_PREV = "app.harvester.companion.reader.TTS_PREV"
        const val ACTION_PLAY_PAUSE = "app.harvester.companion.reader.TTS_PLAY_PAUSE"
        const val ACTION_NEXT = "app.harvester.companion.reader.TTS_NEXT"
        const val ACTION_CYCLE_SPEED = "app.harvester.companion.reader.TTS_CYCLE_SPEED"
        const val ACTION_STOP = "app.harvester.companion.reader.TTS_STOP"
        const val EXTRA_STARTED_IN_FOREGROUND = "extra_started_in_foreground"

        fun sync(ctx: Context, shouldRun: Boolean, isPlaying: Boolean) {
            val app = ctx.applicationContext
            try {
                if (!shouldRun) {
                    app.stopService(Intent(app, ReaderTtsMediaService::class.java))
                    return
                }
                val useForegroundStart = isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                val intent = Intent(app, ReaderTtsMediaService::class.java).apply {
                    action = ACTION_SYNC
                    putExtra(EXTRA_STARTED_IN_FOREGROUND, useForegroundStart)
                }
                if (useForegroundStart) {
                    safeStartForegroundService(app, intent, "reader")
                } else {
                    app.startService(intent)
                }
            } catch (e: Exception) {
                UHLog.w("reader", "ReaderTtsMediaService sync skipped: ${e.message}")
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var mediaSession: MediaSessionCompat
    private var noisyReceiverRegistered = false
    private var isForeground = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (ReaderModeManager.state.value.ttsPlaying) {
                    ReaderModeManager.pauseTts(keepHighlight = true)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()

        mediaSession = MediaSessionCompat(this, "UHReaderReadAloud").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (!ReaderModeManager.state.value.ttsPlaying) {
                        ReaderModeManager.togglePlayPauseTts(applicationContext)
                    }
                }

                override fun onPause() {
                    if (ReaderModeManager.state.value.ttsPlaying) {
                        ReaderModeManager.pauseTts(keepHighlight = true)
                    }
                }

                override fun onSkipToPrevious() {
                    ReaderModeManager.skipTts(applicationContext, -1)
                }

                override fun onSkipToNext() {
                    ReaderModeManager.skipTts(applicationContext, 1)
                }

                override fun onSeekTo(pos: Long) {
                    ReaderModeManager.seekToSentenceFromMedia(pos)
                }

                override fun onStop() {
                    ReaderModeManager.stopTts()
                    teardownAndStop()
                }
            })
            isActive = true
        }

        try {
            ContextCompat.registerReceiver(
                this,
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            noisyReceiverRegistered = true
        } catch (e: Exception) {
            UHLog.w("reader", "Failed registering noisy receiver: ${e.message}")
        }

        serviceScope.launch {
            ReaderModeManager.state.collect { st ->
                val sessionVisible = st.isActive && st.sentences.isNotEmpty() && (st.ttsPlaying || st.ttsIndex >= 0)
                if (!sessionVisible) {
                    teardownAndStop()
                } else {
                    renderNotification(st)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Satisfy Android's foreground service contract before any early exit if started via startForegroundService.
        if (intent?.getBooleanExtra(EXTRA_STARTED_IN_FOREGROUND, false) == true && !isForeground) {
            promoteToForegroundSafely(buildNotification(ReaderModeManager.state.value))
        }

        when (intent?.action) {
            ACTION_PREV -> ReaderModeManager.skipTts(applicationContext, -1)
            ACTION_PLAY_PAUSE -> ReaderModeManager.togglePlayPauseTts(applicationContext)
            ACTION_NEXT -> ReaderModeManager.skipTts(applicationContext, 1)
            ACTION_CYCLE_SPEED -> ReaderModeManager.cycleTtsSpeed()
            ACTION_STOP -> {
                ReaderModeManager.stopTts()
                teardownAndStop()
                return START_NOT_STICKY
            }
        }

        val st = ReaderModeManager.state.value
        val sessionVisible = st.isActive && st.sentences.isNotEmpty() && (st.ttsPlaying || st.ttsIndex >= 0)
        if (sessionVisible) {
            renderNotification(st)
        } else {
            teardownAndStop()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!ReaderModeManager.state.value.ttsPlaying) {
            teardownAndStop()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(becomingNoisyReceiver) } catch (_: Exception) {}
            noisyReceiverRegistered = false
        }
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun renderNotification(state: ReaderUiState) {
        updateMediaSession(state)
        val notification = buildNotification(state)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        try {
            if (state.ttsPlaying) {
                if (!isForeground) {
                    promoteToForegroundSafely(notification)
                } else {
                    nm.notify(NOTIFICATION_ID, notification)
                }
            } else {
                if (isForeground) {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
                    isForeground = false
                }
                nm.notify(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            UHLog.w("reader", "Failed posting Read Aloud notification: ${e.message}")
        }
    }

    private fun promoteToForegroundSafely(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForeground = true
        } catch (e: Exception) {
            UHLog.w("reader", "Failed promoting Read Aloud service to foreground: ${e.message}")
        }
    }

    private fun teardownAndStop() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        try {
            if (isForeground) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                isForeground = false
            }
            nm?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun isActiveTabPrivate(): Boolean =
        runCatching {
            (application as? UHApp)?.components?.store?.state?.selectedTab?.content?.private == true
        }.getOrDefault(false)

    private fun updateMediaSession(state: ReaderUiState) {
        val total = state.sentences.size.coerceAtLeast(1)
        val currentIdx = state.ttsIndex.coerceIn(0, total - 1)
        val speedLabel = formatSpeed(state.prefs.ttsSpeed)
        val isPrivate = isActiveTabPrivate()
        val displayTitle = if (isPrivate) "Private Read Aloud" else state.title.ifBlank { "Read Aloud" }
        val subtitle = buildSubtitle(state, currentIdx + 1, total, speedLabel, isPrivate)

        val durationMs = total.toLong() * 1000L
        val positionMs = (currentIdx + 1).toLong() * 1000L

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, displayTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
            .build()
        mediaSession.setMetadata(metadata)

        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(
                if (state.ttsPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                positionMs,
                if (state.ttsPlaying) state.prefs.ttsSpeed else 0f,
            )
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    private fun buildNotification(state: ReaderUiState): Notification {
        val total = state.sentences.size.coerceAtLeast(1)
        val currentIdx = state.ttsIndex.coerceIn(0, total - 1)
        val speedLabel = formatSpeed(state.prefs.ttsSpeed)
        val isPrivate = isActiveTabPrivate()
        val title = if (isPrivate) "Private Read Aloud" else state.title.ifBlank { "Read Aloud" }
        val subtitle = buildSubtitle(state, currentIdx + 1, total, speedLabel, isPrivate)

        val openIntent = Intent(this, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            200,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val prevAction = UhSystemIconHelper.notificationAction(
            this,
            UhIconId.UH_IC_MEDIA_PREV_24,
            "Previous sentence",
            serviceActionIntent(ACTION_PREV, 201),
        )
        val playPauseAction = UhSystemIconHelper.notificationAction(
            this,
            if (state.ttsPlaying) UhIconId.UH_IC_MEDIA_PAUSE_24 else UhIconId.UH_IC_MEDIA_PLAY_24,
            if (state.ttsPlaying) "Pause" else "Resume",
            serviceActionIntent(ACTION_PLAY_PAUSE, 202),
        )
        val nextAction = UhSystemIconHelper.notificationAction(
            this,
            UhIconId.UH_IC_MEDIA_NEXT_24,
            "Next sentence",
            serviceActionIntent(ACTION_NEXT, 203),
        )
        val speedAction = UhSystemIconHelper.notificationAction(
            this,
            UhIconId.UH_IC_LIGHTNING_24,
            "Speed $speedLabel",
            serviceActionIntent(ACTION_CYCLE_SPEED, 204),
        )
        val stopAction = UhSystemIconHelper.notificationAction(
            this,
            UhIconId.UH_IC_CLOSE_24,
            "Stop Read Aloud",
            serviceActionIntent(ACTION_STOP, 205),
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(UhSystemIconHelper.notificationSmallIconRes(UhIconId.UH_IC_READER_MODE_24))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText("Read Aloud · $speedLabel")
            .setProgress(total, currentIdx + 1, false)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(serviceActionIntent(ACTION_STOP, 206))
            .setVisibility(
                if (isPrivate) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC,
            )
            .setOngoing(state.ttsPlaying)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(speedAction)
            .addAction(stopAction)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun buildSubtitle(
        state: ReaderUiState,
        step: Int,
        total: Int,
        speedLabel: String,
        isPrivate: Boolean,
    ): String {
        val hostPart = if (isPrivate) "Private tab" else state.currentHost.ifBlank { "Reader" }
        return "$hostPart · $step/$total · $speedLabel"
    }

    private fun formatSpeed(speed: Float): String {
        val rounded = (Math.round(speed * 100f) / 100f)
        return if (rounded % 1f == 0f) {
            String.format(Locale.US, "%.1fx", rounded)
        } else {
            String.format(Locale.US, "%sx", rounded.toString().trimEnd('0').trimEnd('.'))
        }
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, ReaderTtsMediaService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Read Aloud",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Reader Mode Read Aloud playback controls and live progress"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(ch)
        }
    }
}
