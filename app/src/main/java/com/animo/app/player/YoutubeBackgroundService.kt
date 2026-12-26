package com.animo.app.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.animo.app.R

/**
 * Background playback + media controller notification for the YouTube player.
 *
 * The ExoPlayer stays owned by `YouTubePlayerScreen` (single-screen quality swaps, gestures,
 * resume); [YoutubePlaybackBridge] links this foreground service to that live player. The
 * MediaSessionCompat drives the notification's play/pause, previous/next, ±10 s buttons and the
 * system seek bar; the service keeps the process foreground and refreshes the session position so
 * the seek bar tracks playback.
 */
class YoutubeBackgroundService : Service() {

    private var mediaSession: MediaSessionCompat? = null
    private val handler = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private var lastTitle: String? = null
    private var lastChannel: String? = null
    private var lastPlaying: Boolean? = null
    private var lastBuffering: Boolean? = null
    private var lastDuration: Long = -1L

    private val ticker = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            if (!YoutubePlaybackBridge.isAttached) {
                tickerRunning = false
                stopSelf()
                return
            }
            updateSessionState()
            val bridge = YoutubePlaybackBridge
            val changed = bridge.title != lastTitle ||
                bridge.channel != lastChannel ||
                bridge.isPlaying != lastPlaying ||
                bridge.isBuffering != lastBuffering ||
                bridge.durationMs != lastDuration
            if (changed) {
                updateSessionMeta()
                updateNotification()
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val session = MediaSessionCompat(this, SESSION_TAG).apply {
            setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            setSessionActivity(launchIntent() ?: noOpPendingIntent())
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    YoutubePlaybackBridge.play()
                    updateAfterAction()
                }

                override fun onPause() {
                    YoutubePlaybackBridge.pause()
                    updateAfterAction()
                }

                override fun onSkipToNext() {
                    YoutubePlaybackBridge.next()
                    updateAfterAction()
                }

                override fun onSkipToPrevious() {
                    YoutubePlaybackBridge.previous()
                    updateAfterAction()
                }

                override fun onRewind() {
                    YoutubePlaybackBridge.skipBy(-SEEK_STEP_MS)
                    updateAfterAction()
                }

                override fun onFastForward() {
                    YoutubePlaybackBridge.skipBy(SEEK_STEP_MS)
                    updateAfterAction()
                }

                override fun onSeekTo(pos: Long) {
                    YoutubePlaybackBridge.seekTo(pos)
                    updateAfterAction()
                }

                override fun onStop() {
                    stopSelf()
                }
            })
            isActive = true
        }
        mediaSession = session
        updateSessionMeta()
        updateSessionState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        intent?.let {
            val title = it.getStringExtra(EXTRA_TITLE)?.takeIf { value -> value.isNotBlank() }
            val channel = it.getStringExtra(EXTRA_CHANNEL).orEmpty()
            if (title != null && YoutubePlaybackBridge.title.isBlank()) {
                YoutubePlaybackBridge.updateMeta(title, channel)
            }
        }
        when (action) {
            ACTION_TOGGLE -> YoutubePlaybackBridge.toggle()
            ACTION_PLAY -> YoutubePlaybackBridge.play()
            ACTION_PAUSE -> YoutubePlaybackBridge.pause()
            ACTION_NEXT -> YoutubePlaybackBridge.next()
            ACTION_PREVIOUS -> YoutubePlaybackBridge.previous()
            ACTION_REWIND -> YoutubePlaybackBridge.skipBy(-SEEK_STEP_MS)
            ACTION_FORWARD -> YoutubePlaybackBridge.skipBy(SEEK_STEP_MS)
            else -> Unit
        }
        ensureChannel()
        updateSessionMeta()
        updateSessionState()
        startForegroundCompat(buildNotification())
        if (!tickerRunning) {
            tickerRunning = true
            handler.post(ticker)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        YoutubePlaybackBridge.pause()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        tickerRunning = false
        handler.removeCallbacks(ticker)
        mediaSession?.apply {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateAfterAction() {
        updateSessionState()
        updateNotification()
    }

    private fun updateSessionMeta() {
        val session = mediaSession ?: return
        val bridge = YoutubePlaybackBridge
        val title = bridge.title.ifBlank { getString(R.string.ui_youtube_title) }
        val channel = bridge.channel.ifBlank { getString(R.string.ui_youtube_title) }
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, channel)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, bridge.durationMs)
                .build(),
        )
    }

    private fun updateSessionState() {
        val session = mediaSession ?: return
        val bridge = YoutubePlaybackBridge
        val state = when {
            !bridge.isAttached -> PlaybackStateCompat.STATE_NONE
            bridge.isBuffering -> PlaybackStateCompat.STATE_BUFFERING
            bridge.isEnded -> PlaybackStateCompat.STATE_STOPPED
            bridge.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_STOP
        val speed = if (state == PlaybackStateCompat.STATE_PLAYING) bridge.speed else 0f
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, bridge.positionMs, speed)
                .setBufferedPosition(bridge.bufferedMs)
                .build(),
        )
    }

    private fun buildNotification(): Notification {
        val bridge = YoutubePlaybackBridge
        val title = bridge.title.ifBlank { getString(R.string.ui_youtube_title) }
        val channel = bridge.channel.ifBlank { getString(R.string.ui_youtube_background_playing) }
        val playing = bridge.isPlaying
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_playback)
            .setContentTitle(title)
            .setContentText(channel)
            .setContentIntent(launchIntent())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(
                android.R.drawable.ic_media_previous,
                getString(R.string.ui_youtube_prev),
                actionIntent(ACTION_PREVIOUS, REQUEST_PREVIOUS),
            )
            .addAction(
                android.R.drawable.ic_media_rew,
                getString(R.string.ui_youtube_rewind),
                actionIntent(ACTION_REWIND, REQUEST_REWIND),
            )
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                getString(if (playing) R.string.ui_youtube_pause else R.string.ui_youtube_play),
                actionIntent(ACTION_TOGGLE, REQUEST_TOGGLE),
            )
            .addAction(
                android.R.drawable.ic_media_ff,
                getString(R.string.ui_youtube_forward),
                actionIntent(ACTION_FORWARD, REQUEST_FORWARD),
            )
            .addAction(
                android.R.drawable.ic_media_next,
                getString(R.string.ui_youtube_next),
                actionIntent(ACTION_NEXT, REQUEST_NEXT),
            )
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(0, 2, 4),
            )
        return builder.build()
    }

    private fun updateNotification() {
        val bridge = YoutubePlaybackBridge
        lastTitle = bridge.title
        lastChannel = bridge.channel
        lastPlaying = bridge.isPlaying
        lastBuffering = bridge.isBuffering
        lastDuration = bridge.durationMs
        updateSessionMeta()
        val notification = buildNotification()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.notify(NOTIFICATION_ID, notification)
    }

    private fun startForegroundCompat(notification: Notification) {
        val bridge = YoutubePlaybackBridge
        lastTitle = bridge.title
        lastChannel = bridge.channel
        lastPlaying = bridge.isPlaying
        lastBuffering = bridge.isBuffering
        lastDuration = bridge.durationMs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun actionIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, YoutubeBackgroundService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun launchIntent(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun noOpPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this,
            REQUEST_OPEN + 1,
            Intent(this, YoutubeBackgroundService::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.ui_youtube_background_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "animo_youtube_playback"
        const val NOTIFICATION_ID = 0x5954

        private const val SESSION_TAG = "animo_youtube"
        private const val TICK_MS = 500L
        private const val SEEK_STEP_MS = 10_000L
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_CHANNEL = "channel"

        private const val ACTION_TOGGLE = "com.animo.app.youtube.TOGGLE"
        private const val ACTION_PLAY = "com.animo.app.youtube.PLAY"
        private const val ACTION_PAUSE = "com.animo.app.youtube.PAUSE"
        private const val ACTION_NEXT = "com.animo.app.youtube.NEXT"
        private const val ACTION_PREVIOUS = "com.animo.app.youtube.PREVIOUS"
        private const val ACTION_REWIND = "com.animo.app.youtube.REWIND"
        private const val ACTION_FORWARD = "com.animo.app.youtube.FORWARD"

        private const val REQUEST_OPEN = 0x10
        private const val REQUEST_PREVIOUS = 0x11
        private const val REQUEST_REWIND = 0x12
        private const val REQUEST_TOGGLE = 0x13
        private const val REQUEST_FORWARD = 0x14
        private const val REQUEST_NEXT = 0x15

        fun start(context: Context, title: String, channel: String = "") {
            runCatching {
                val intent = Intent(context.applicationContext, YoutubeBackgroundService::class.java)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_CHANNEL, channel)
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, YoutubeBackgroundService::class.java),
                )
            }
        }
    }
}
