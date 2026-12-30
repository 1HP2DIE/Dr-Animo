@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.ui.youtube

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.player.Media3Factory
import com.animo.app.player.YoutubeBackgroundService
import com.animo.app.player.YoutubePlaybackBridge
import com.animo.app.ui.player.SleepTimerState
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val PROGRESS_TICK_MS = 5_000L
private const val EXPAND_HINT_TTL_MS = 2_000L

/**
 * One playback session: the only YouTube ExoPlayer, the ViewModel describing what it plays, and
 * everything that has to keep running when no player page is on screen (source swaps, history,
 * sleep timer, background play). Main thread only. Created and released by [YoutubeSessionHolder].
 */
internal class YoutubeSession(
    private val app: Context,
    val viewModel: YoutubePlayerViewModel,
    private val store: ViewModelStore,
    private val prefs: YoutubePreferences,
    var requestKey: String,
) {
    // Not Main.immediate: nothing here may run inside the composition that opens the session.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Null until the first stream resolves, and again after [release]. */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var speed by mutableStateOf(1f)
        private set
    var backgroundPlay by mutableStateOf(true)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set
    var sleepFired by mutableIntStateOf(0)
        private set
    val sleep = SleepTimerState()

    /** "Show captions when muted" preference, mirrored from the store for the volume listener. */
    private var captionsWhenMuted = false
    /** The video whose captions were turned on automatically by muting, so unmuting can undo it. */
    private var autoCaptionVideoId: String? = null

    /** The user left for the verify page; the player retries once the page is resumed again. */
    var awaitingVerify by mutableStateOf(false)

    /** "Previous" with no earlier video: the visible page goes back; minimized, restart. */
    var onPreviousFallback: (() -> Unit)? = null

    private var released = false
    private var appStopped = false
    private var resumeOnStart = false
    private var appliedSource: String? = null
    private var appliedVideoId: String? = null

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) playbackError = null
            if (playbackState == Player.STATE_ENDED) onVideoEnded()
        }

        override fun onPlayerError(error: PlaybackException) {
            playbackError = error.message ?: error.errorCodeName
        }

        override fun onVolumeChanged(volume: Float) {
            applyCaptionOnMute(volume <= 0f)
        }
    }

    fun start(appInBackground: Boolean) {
        appStopped = appInBackground
        scope.launch { viewModel.state.collect(::apply) }
        scope.launch { prefs.backgroundPlay.collect { backgroundPlay = it } }
        scope.launch {
            prefs.captionsWhenMuted.collect { enabled ->
                captionsWhenMuted = enabled
                player?.let { applyCaptionOnMute(it.volume <= 0f) }
            }
        }
        scope.launch {
            while (true) {
                delay(PROGRESS_TICK_MS)
                if (player?.playbackState == Player.STATE_READY) recordProgress(force = false)
            }
        }
        scope.launch {
            snapshotFlow { sleep.minutes to sleep.token }.collectLatest { (minutes, _) ->
                runSleepTimer(minutes)
            }
        }
    }

    /** Keeps the player on whatever the ViewModel says should be playing. */
    private fun apply(state: YoutubePlayerUiState) {
        if (released) return
        YoutubePlaybackBridge.updateMeta(state.title, state.channelName)
        val playback = state.playback ?: return
        val source = "${playback.videoUrl}|${playback.audioUrl}|${playback.hlsUrl}|${state.reloadToken}"
        if (source == appliedSource) return
        val existing = player
        if (existing == null) {
            val created = Media3Factory.buildYoutubePlayer(
                context = app,
                videoUrl = playback.videoUrl,
                audioUrl = playback.audioUrl,
                hlsUrl = playback.hlsUrl,
            )
            appliedSource = source
            appliedVideoId = state.videoId
            created.addListener(listener)
            created.setPlaybackSpeed(speed)
            created.prepare()
            if (state.startPositionMs > 0L) created.seekTo(state.startPositionMs)
            // Resolved while the app was away: wait for it to come back.
            created.playWhenReady = !appStopped
            resumeOnStart = appStopped
            player = created
            YoutubePlaybackBridge.attach(
                player = created,
                onNext = viewModel::playNextVideo,
                onPrevious = ::previous,
            )
        } else {
            val sameVideo = state.videoId == appliedVideoId
            val position = if (sameVideo) {
                existing.currentPosition.coerceAtLeast(0L)
            } else {
                state.startPositionMs
            }
            val play = if (sameVideo) existing.playWhenReady else !appStopped || backgroundPlay
            if (sameVideo) recordProgress(force = true)
            appliedSource = source
            appliedVideoId = state.videoId
            playbackError = null
            Media3Factory.switchYoutubeSource(
                player = existing,
                context = app,
                videoUrl = playback.videoUrl,
                audioUrl = playback.audioUrl,
                hlsUrl = playback.hlsUrl,
                startPositionMs = position,
            )
            existing.setPlaybackSpeed(speed)
            existing.playWhenReady = play
        }
    }

    /**
     * The video reached its end: replay it when Repeat is on, move to the next video (queue first,
     * then Up next) when Autoplay is on, and stop like before when there is nothing to play next.
     * Progress for the finished video is saved before any switch; the background service stays up
     * only while playback actually continues.
     */
    private fun onVideoEnded() {
        val state = viewModel.state.value
        recordProgress(force = true)
        if (state.repeatVideo) {
            player?.let { current ->
                current.seekTo(0L)
                current.play()
            }
            return
        }
        if (state.autoplay) {
            viewModel.playNextVideo()
            // playNextVideo leaves the state alone when the queue and Up next are both empty.
            val after = viewModel.state.value
            if (after.videoId != state.videoId || after.loading) return
        }
        YoutubeBackgroundService.stop(app)
    }

    private fun previous() {
        if (viewModel.playPreviousVideo()) return
        val fallback = onPreviousFallback
        if (fallback != null) fallback() else player?.seekTo(0L)
    }

    /** Previous button on the player chrome: the previous video, else the page's fallback. */
    fun playPrevious() = previous()

    /** Next button on the player chrome. */
    fun playNext() = viewModel.playNextVideo()

    /**
     * "Show captions when muted": while the player is muted, turn on the matching caption track
     * (the device language when offered, else the first one); unmuting turns off the track that
     * was selected this way, leaving a track the viewer chose by hand alone.
     */
    private fun applyCaptionOnMute(muted: Boolean) {
        if (!captionsWhenMuted) return
        val state = viewModel.state.value
        if (muted) {
            if (state.selectedCaptionTrack == null && state.captionTracks.isNotEmpty()) {
                val language = java.util.Locale.getDefault().language
                val track = state.captionTracks.firstOrNull { it.languageCode == language }
                    ?: state.captionTracks.first()
                autoCaptionVideoId = state.videoId
                viewModel.selectCaption(track)
            }
        } else if (autoCaptionVideoId == state.videoId) {
            autoCaptionVideoId = null
            if (state.selectedCaptionTrack != null) viewModel.selectCaption(null)
        }
    }

    fun changeSpeed(value: Float) {
        speed = value
        player?.setPlaybackSpeed(value)
    }

    /**
     * Flips background play immediately so a quick second tap toggles back, and persists it from
     * the session scope so leaving the player page mid-write cannot cancel the save.
     */
    fun updateBackgroundPlay(enabled: Boolean) {
        if (backgroundPlay == enabled) return
        backgroundPlay = enabled
        scope.launch {
            runCatching { prefs.setBackgroundPlay(enabled) }
                .onFailure { if (backgroundPlay == enabled) backgroundPlay = !enabled }
        }
    }

    fun togglePlayPause() {
        val current = player ?: return
        if (current.isPlaying) {
            current.pause()
            return
        }
        if (current.playbackState == Player.STATE_IDLE) current.prepare()
        if (current.playbackState == Player.STATE_ENDED) current.seekTo(0L)
        current.play()
    }

    fun recordProgress(force: Boolean) {
        val current = player ?: return
        // Mid-switch the player still holds the previous video.
        if (viewModel.state.value.videoId != appliedVideoId) return
        val duration = current.duration
        if (duration > 0L) {
            viewModel.recordProgress(current.currentPosition.coerceAtLeast(0L), duration, force)
        }
    }

    /** The app went to the background (not a configuration change). */
    fun onAppStop() {
        appStopped = true
        val current = player ?: return
        recordProgress(force = true)
        val playing = current.playWhenReady &&
            current.playbackState != Player.STATE_ENDED &&
            current.playbackState != Player.STATE_IDLE
        resumeOnStart = false
        if (!playing) return
        if (backgroundPlay) {
            val state = viewModel.state.value
            YoutubeBackgroundService.start(app, state.title, state.channelName)
        } else {
            resumeOnStart = true
            current.pause()
        }
    }

    fun onAppStart() {
        appStopped = false
        YoutubeBackgroundService.stop(app)
        if (resumeOnStart) {
            resumeOnStart = false
            player?.play()
        }
    }

    private suspend fun runSleepTimer(minutes: Int?) {
        when (minutes) {
            null -> return
            0 -> while (true) {
                delay(500L)
                val current = player ?: continue
                val duration = current.duration
                if (duration > 0L && current.currentPosition >= duration - 1_000L) {
                    sleep.disarm()
                    break
                }
            }
            else -> {
                var last = SystemClock.elapsedRealtime()
                while (true) {
                    delay(1_000L)
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - last
                    last = now
                    if (sleep.tick(elapsed)) break
                }
            }
        }
        sleepFired++
        recordProgress(force = true)
        resumeOnStart = false
        player?.stop()
        YoutubeBackgroundService.stop(app)
        Toast.makeText(app, app.getString(R.string.ui_youtube_sleep_ended), Toast.LENGTH_SHORT).show()
    }

    /** Saves progress, then frees the player and the ViewModel. Safe to call twice. */
    fun release() {
        if (released) return
        recordProgress(force = true)
        released = true
        onPreviousFallback = null
        YoutubeBackgroundService.stop(app)
        player?.let { current ->
            YoutubePlaybackBridge.detach(current)
            current.removeListener(listener)
            current.release()
        }
        player = null
        scope.cancel()
        store.clear()
    }
}

/** Process-wide owner of the single [YoutubeSession], so playback outlives the player page. */
internal object YoutubeSessionHolder {

    var current by mutableStateOf<YoutubeSession?>(null)
        private set

    /** When the mini player last asked to expand; only fresh hints count, so a stale one cannot
     *  make the next unrelated video reopen whatever is playing. */
    private var expandHintAtMs = 0L
    private var appInBackground = false
    private var hint: YoutubeVideo? = null
    private var pendingLocal: Pair<String, String>? = null

    /** The card that was tapped: the only source of its view count and age. */
    fun hint(video: YoutubeVideo) {
        hint = video
    }

    /** The next [open] of [videoId] plays the downloaded file at [uri]. */
    fun local(videoId: String, uri: String) {
        pendingLocal = videoId to uri
    }

    /** The next [open] comes from the mini player. */
    fun expand() {
        expandHintAtMs = SystemClock.elapsedRealtime()
    }

    private fun consumeExpandHint(): Boolean {
        val setAt = expandHintAtMs
        expandHintAtMs = 0L
        return setAt != 0L && SystemClock.elapsedRealtime() - setAt <= EXPAND_HINT_TTL_MS
    }

    fun open(
        context: Context,
        requestKey: String,
        videoId: String,
        audioOnly: Boolean,
        title: String,
        channel: String,
        startMs: Long,
    ): YoutubeSession {
        val live = current
        val expanding = consumeExpandHint()
        val decision = youtubeOpenDecision(
            current = live?.let { session ->
                val state = session.viewModel.state.value
                YoutubeSessionSnapshot(
                    requestKey = session.requestKey,
                    videoId = state.videoId,
                    audioOnly = state.audioOnly,
                    failed = session.playbackError != null ||
                        (session.player == null && state.error != null),
                )
            },
            requestKey = requestKey,
            videoId = videoId,
            audioOnly = audioOnly,
            expanding = expanding,
        )
        val localUri = pendingLocal?.takeIf { it.first == videoId }?.second
        pendingLocal = null
        val switchToFile = localUri != null && live?.viewModel?.localUri != localUri
        if (live != null && !switchToFile && decision != YoutubeOpenDecision.Replace) {
            hint = null
            live.requestKey = requestKey
            if (decision is YoutubeOpenDecision.Reuse) {
                if (decision.toggleAudioOnly) live.viewModel.toggleAudioOnly()
                if (live.player?.playbackState == Player.STATE_ENDED) live.togglePlayPause()
            }
            return live
        }
        release()
        val meta = hint?.takeIf { it.id == videoId }
        hint = null
        val app = context.applicationContext
        val prefs = YoutubePreferences(app)
        val store = ViewModelStore()
        val factory = youtubePlayerViewModelFactory(
            client = ServiceLocator.youtubeClient,
            webFallback = { id -> ServiceLocator.youtubeWebResolver.resolve(id) },
            prefs = prefs,
            videoId = videoId,
            audioOnly = audioOnly,
            title = title,
            channel = channel,
            startPositionMs = startMs,
            viewsText = meta?.viewsText,
            publishedText = meta?.publishedText,
            localUri = localUri,
        )
        val viewModel = ViewModelProvider(store, factory)[YoutubePlayerViewModel::class.java]
        val session = YoutubeSession(app, viewModel, store, prefs, requestKey)
        current = session
        session.start(appInBackground)
        return session
    }

    fun release() {
        val session = current ?: return
        current = null
        session.release()
    }

    fun onRouteChanged(route: String?) {
        if (youtubeRouteReleasesSession(route, hasPlayer = current?.player != null)) release()
    }

    fun onAppStop() {
        appInBackground = true
        current?.onAppStop()
    }

    fun onAppStart() {
        appInBackground = false
        current?.onAppStart()
    }
}
