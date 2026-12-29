package com.animo.app.player

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * Process-wide link between the YouTube playback session and the background media notification.
 *
 * The player is owned by `ui.youtube.YoutubeSession`. This bridge lets [YoutubeBackgroundService]
 * read its transport state and drive it from the notification's media controller/seek bar, plus
 * hand next/previous to the session.
 */
object YoutubePlaybackBridge {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var player: ExoPlayer? = null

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
        player: ExoPlayer,
        onNext: () -> Unit,
        onPrevious: () -> Unit,
    ) {
        this.player = player
        onNextCallback = onNext
        onPreviousCallback = onPrevious
    }

    fun detach(player: ExoPlayer) {
        if (this.player === player) {
            this.player = null
            onNextCallback = null
            onPreviousCallback = null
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

    /** Notification next button: the session plays the next Up next video (or +10s when none). */
    fun next() {
        val callback = onNextCallback
        if (callback != null) callback() else skipBy(10_000L)
    }

    /** Notification previous button: back through the next stack / previous screen. */
    fun previous() {
        onPreviousCallback?.invoke()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
