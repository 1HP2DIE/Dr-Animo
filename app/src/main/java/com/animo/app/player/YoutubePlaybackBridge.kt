package com.animo.app.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.animo.app.youtube.YoutubePlayback

/**
 * Process-wide link between the YouTube player screen and the background media notification.
 *
 * The player stays owned by [com.animo.app.ui.youtube.YouTubePlayerScreen] (single-screen quality
 * swaps, gestures, resume). This bridge lets [YoutubeBackgroundService] read its transport state
 * and drive it from the notification's media controller/seek bar, plus hand next/previous to the
 * screen's navigation callbacks.
 */
object YoutubePlaybackBridge {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var player: ExoPlayer? = null

    @Volatile
    private var appContext: Context? = null

    /** Source key last switched by the ViewModel (so the UI does not switch it a second time). */
    @Volatile
    private var externalSourceKey: String? = null

    @Volatile
    private var onNextCallback: (() -> Unit)? = null

    @Volatile
    private var onPreviousCallback: (() -> Unit)? = null

    @Volatile
    var title: String = ""
        private set

    @Volatile
    var channel: String = ""
        private set

    fun attach(
        context: Context,
        player: ExoPlayer,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
    ) {
        this.appContext = context.applicationContext
        this.player = player
        onNextCallback = onNext
        onPreviousCallback = onPrevious
    }

    fun detach(player: ExoPlayer) {
        if (this.player === player) {
            this.player = null
            onNextCallback = null
            onPreviousCallback = null
            externalSourceKey = null
        }
    }

    fun updateMeta(title: String, channel: String) {
        this.title = title
        this.channel = channel
    }

    fun currentPlayer(): ExoPlayer? = player

    val isAttached: Boolean get() = player != null

    val isPlaying: Boolean get() = player?.isPlaying == true

    val isBuffering: Boolean get() = player?.playbackState == Player.STATE_BUFFERING

    val isEnded: Boolean get() = player?.playbackState == Player.STATE_ENDED

    val positionMs: Long get() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L

    val durationMs: Long
        get() = player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L

    val bufferedMs: Long get() = player?.bufferedPosition?.coerceAtLeast(0L) ?: 0L

    val speed: Float get() = player?.playbackParameters?.speed ?: 1f

    fun play() = onMain { player?.play() }

    fun pause() = onMain { player?.pause() }

    fun toggle() = onMain {
        player?.let { if (it.isPlaying) it.pause() else it.play() }
    }

    fun seekTo(positionMs: Long) = onMain {
        player?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun skipBy(deltaMs: Long) = onMain {
        val p = player ?: return@onMain
        val duration = durationMs
        val target = (p.currentPosition + deltaMs).coerceAtLeast(0L)
        p.seekTo(if (duration > 0L) target.coerceAtMost(duration) else target)
    }

    /** Notification next button: ViewModel plays the next Up next video (or +10s when none). */
    fun next() {
        val callback = onNextCallback
        if (callback != null) callback() else skipBy(10_000L)
    }

    /** Notification previous button: back through the notification-next stack / previous screen. */
    fun previous() {
        onPreviousCallback?.invoke()
    }

    /**
     * Switches the live ExoPlayer to another video's resolved playback in place from 0:00 (used by
     * notification next/previous while the app is backgrounded, when Compose is not recomposing).
     * [sourceKey] matches the UI's playback source key so the screen skips a duplicate swap on
     * resume.
     */
    fun switchTo(playback: YoutubePlayback, sourceKey: String) {
        externalSourceKey = sourceKey
        onMain {
            val p = player ?: return@onMain
            val app = appContext ?: return@onMain
            Media3Factory.switchYoutubeSource(
                player = p,
                context = app,
                videoUrl = playback.videoUrl,
                audioUrl = playback.audioUrl,
                hlsUrl = playback.hlsUrl,
                startPositionMs = 0L,
            )
            p.playWhenReady = true
        }
    }

    /** True when the ViewModel already switched to [sourceKey]; consumes the marker. */
    fun consumeExternalSwitch(sourceKey: String): Boolean {
        if (externalSourceKey == sourceKey) {
            externalSourceKey = null
            return true
        }
        return false
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
