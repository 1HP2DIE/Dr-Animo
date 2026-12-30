@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.ui.youtube

import android.content.res.Configuration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.animo.app.R
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.findActivity
import com.animo.app.ui.player.ImmersiveVideoEffect
import com.animo.app.ui.player.PlayerChrome
import com.animo.app.ui.player.PlayerGestureHud
import com.animo.app.ui.player.PlayerSurfaceState
import com.animo.app.ui.player.TapSeekIndicator
import com.animo.app.ui.player.VideoFit
import com.animo.app.ui.player.playerGestures
import com.animo.app.ui.player.rememberInPictureInPicture
import com.animo.app.ui.player.rememberPipAction
import com.animo.app.ui.player.rememberPlayerHudState
import com.animo.app.ui.theme.AnimoPalette
import com.animo.app.youtube.YoutubeCaptions
import com.animo.app.youtube.YoutubeVideo
import kotlinx.coroutines.delay

private const val CONTROLS_AUTO_HIDE_MS = 3_000L

private val PlaybackSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** Every overlay chip (Music mode, quality, speed) uses the same box so the row reads evenly. */
private val OverlayChipWidth = 60.dp
private val OverlayChipHeight = 38.dp

/** Sleep presets offered in the YouTube settings dialog; 0 = stop when this video ends. */
private val YoutubeSleepMinutes = listOf(1, 5, 15, 30, 45, 60, 0)

/**
 * Native YouTube player: resolves formats through ANDROID_VR InnerTube and plays them in Media3.
 *
 * Portrait shows the video at the top with the watch page below; landscape (and PiP) give the video
 * the whole screen. Tap toggles the chrome, double-tap seeks ±10 s, long-press scrubs, vertical
 * drags handle volume/brightness, and the quality / speed / music-mode controls live in the overlay.
 *
 * The player itself belongs to the [YoutubeSession], so leaving this page minimizes it.
 * [requestKey] identifies this page, so recreating it does not restart playback.
 */
@Composable
fun YouTubePlayerScreen(
    videoId: String,
    audioOnly: Boolean,
    title: String,
    channel: String,
    requestKey: String,
    startMs: Long = 0L,
    onBack: () -> Unit,
    onPrevious: () -> Unit = onBack,
    onVerify: () -> Unit,
    onOpenChannel: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Opening a session swaps process-wide playback state (and can release the previous player),
    // so it runs after this composition is applied. A transition that is discarded before that
    // never touches the live session, and one that is applied but leaves right away is cleaned up
    // by the holder's route handling.
    val sessionState = remember(requestKey) {
        mutableStateOf(YoutubeSessionHolder.current?.takeIf { it.requestKey == requestKey })
    }
    LaunchedEffect(requestKey) {
        if (sessionState.value == null) {
            sessionState.value = YoutubeSessionHolder.open(
                context = context,
                requestKey = requestKey,
                videoId = videoId,
                audioOnly = audioOnly,
                title = title,
                channel = channel,
                startMs = startMs,
            )
        }
    }
    val session = sessionState.value
    if (session == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(AnimoPalette.videoBlack),
        ) {
            LoadingState(
                modifier = Modifier.fillMaxSize(),
                label = stringResource(R.string.ui_youtube_loading),
            )
            BackIcon(onBack = onBack, modifier = Modifier.statusBarsPadding().padding(8.dp))
        }
        return
    }
    val viewModel = session.viewModel
    val state by viewModel.state.collectAsStateWithLifecycle()

    val latestPrevious = rememberUpdatedState(onPrevious)
    DisposableEffect(session) {
        session.onPreviousFallback = { latestPrevious.value() }
        onDispose { session.onPreviousFallback = null }
    }

    // Returning from the verify page: the browser store now holds the user's cookies, so resolve
    // again with a fresh visitor id instead of reusing the session that was refused. The flag
    // lives on the session (not saved state) so a restored process never auto-retries, and an
    // entry that is already resumed when this effect attaches retries immediately.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        fun retryAfterVerify() {
            val lifecycle = lifecycleOwner.lifecycle
            if (!session.awaitingVerify || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                return
            }
            session.awaitingVerify = false
            viewModel.retryWithFreshSession()
            session.player?.play()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) retryAfterVerify()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        retryAfterVerify()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    YouTubePlayerContent(
        state = state,
        session = session,
        onBack = onBack,
        onVerify = {
            session.awaitingVerify = true
            session.recordProgress(force = true)
            session.player?.pause()
            onVerify()
        },
        onToggleBackgroundPlay = { session.updateBackgroundPlay(!session.backgroundPlay) },
        onOpenChannel = onOpenChannel,
        modifier = modifier,
    )
}

@Composable
private fun YouTubePlayerContent(
    state: YoutubePlayerUiState,
    session: YoutubeSession,
    onBack: () -> Unit,
    onVerify: () -> Unit,
    onToggleBackgroundPlay: () -> Unit,
    onOpenChannel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val player = session.player
    // In-page full screen (like the film and anime player): locks landscape, hides the system bars
    // and shows the video edge to edge. Back leaves full screen first, then the player page.
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val couldGoFullscreen = player != null && !state.audioOnly
    BackHandler(enabled = fullscreen) { fullscreen = false }
    val effectiveBack = {
        if (fullscreen) fullscreen = false else onBack()
    }
    val toggleFullscreen = {
        if (couldGoFullscreen) fullscreen = !fullscreen
    }
    ImmersiveVideoEffect(enabled = player != null, immersive = fullscreen)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AnimoPalette.videoBlack),
    ) {
        when {
            player != null -> YouTubeStage(
                state = state,
                session = session,
                player = player,
                fullscreen = fullscreen,
                onToggleFullscreen = toggleFullscreen,
                onBack = effectiveBack,
                onVerify = onVerify,
                onToggleBackgroundPlay = onToggleBackgroundPlay,
                onOpenChannel = onOpenChannel,
                modifier = Modifier.fillMaxSize(),
            )
            state.error != null -> Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                ErrorState(
                    message = state.error,
                    onRetry = session.viewModel::retry,
                    extraLabel = stringResource(R.string.ui_youtube_verify),
                    onExtra = onVerify,
                    secondaryLabel = stringResource(R.string.ui_action_back),
                    onSecondary = effectiveBack,
                )
            }
            else -> {
                LoadingState(
                    modifier = Modifier.fillMaxSize(),
                    label = stringResource(R.string.ui_youtube_loading),
                )
                BackIcon(onBack = effectiveBack, modifier = Modifier.statusBarsPadding().padding(8.dp))
            }
        }
    }
}

@Composable
private fun BackIcon(onBack: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onBack, modifier = modifier) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.ui_action_back),
            tint = PlayerChrome.foreground,
        )
    }
}

@Composable
private fun YouTubeStage(
    state: YoutubePlayerUiState,
    session: YoutubeSession,
    player: ExoPlayer,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onVerify: () -> Unit,
    onToggleBackgroundPlay: () -> Unit,
    onOpenChannel: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val landscape = fullscreen || configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val inPip = rememberInPictureInPicture()
    val enterPip = rememberPipAction()

    val viewModel = session.viewModel
    val onRetry = viewModel::retry
    val onSelectQuality = viewModel::selectQuality
    val onToggleAudioOnly = viewModel::toggleAudioOnly
    val backgroundPlay = session.backgroundPlay
    val speed = session.speed
    val sleep = session.sleep
    val playbackError = session.playbackError

    var sheet by rememberSaveable(state.videoId) { mutableStateOf(YoutubeSheet.NONE) }
    var locked by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var unlockHint by remember(state.videoId) { mutableStateOf(false) }
    var moreTrayOpen by remember(state.videoId) { mutableStateOf(false) }
    var showRemaining by remember(state.videoId) { mutableStateOf(false) }
    var controlsVisible by remember(state.videoId) { mutableStateOf(true) }
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    // The ⋮ sheet and download target for the related / queued rows, kept across rotation.
    var sheetVideo by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    var downloadTarget by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    val hudState = rememberPlayerHudState()
    val surfaceState = remember(player) { PlayerSurfaceState(initialSpeed = session.speed) }

    DisposableEffect(player, surfaceState) {
        surfaceState.bind(
            togglePlayPause = session::togglePlayPause,
            seekTo = { positionMs -> player.seekTo(positionMs.coerceAtLeast(0L)) },
            skipBy = { deltaMs -> player.seekTo((player.currentPosition + deltaMs).coerceAtLeast(0L)) },
            pause = { player.pause() },
            stop = { player.stop() },
            setSpeed = { value -> player.setPlaybackSpeed(value) },
        )
        onDispose { surfaceState.unbind() }
    }

    LaunchedEffect(speed, surfaceState) { surfaceState.setSpeed(speed) }

    // host -> overlay: 4 Hz position/duration/buffered/playing/buffering, only while visible.
    val resumed = rememberIsResumed()
    LaunchedEffect(player, surfaceState, resumed) {
        if (!resumed) return@LaunchedEffect
        while (true) {
            val rawDuration = player.duration
            surfaceState.update(
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = if (rawDuration == C.TIME_UNSET) 0L else rawDuration.coerceAtLeast(0L),
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
            )
            delay(250L)
        }
    }

    // Let the screen sleep once the timer has stopped playback — including when coming back to
    // the page after the timer already fired.
    LaunchedEffect(session.sleepFired) {
        if (session.sleepFired > 0) {
            context.findActivity()?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val scrubbing = scrubPositionMs != null
    LaunchedEffect(controlsVisible, surfaceState.isPlaying, scrubbing, inPip) {
        if (!inPip && controlsVisible && surfaceState.isPlaying && !scrubbing) {
            delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    val videoSurface: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Box(
            modifier = surfaceModifier.background(AnimoPalette.videoBlack),
        ) {
            if (state.audioOnly) {
                YoutubeThumbnail(
                    url = state.thumbnailUrl,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(200.dp)
                        .clip(RoundedCornerShape(16.dp)),
                )
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setUseController(false)
                            subtitleView?.let { it.visibility = android.view.View.GONE }
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            setKeepContentOnPlayerReset(true)
                        }
                    },
                    update = { view ->
                        view.player = player
                        view.keepScreenOn = surfaceState.isPlaying
                        view.resizeMode = VideoFit.FIT.resizeMode
                    },
                    onRelease = { view -> view.player = null },
                )
            }
        }
    }

    val overlay: @Composable (Modifier) -> Unit = { overlayModifier ->
        Box(modifier = overlayModifier) {
            val captionText = if (
                !inPip && state.selectedCaptionTrack != null && state.captionCues.isNotEmpty()
            ) {
                YoutubeCaptions.activeCue(state.captionCues, scrubPositionMs ?: surfaceState.positionMs)
            } else {
                null
            }
            if (!inPip && !locked) {
                Box(
                    Modifier
                        .matchParentSize()
                        .playerGestures(
                            surfaceState = surfaceState,
                            hud = hudState,
                            onToggleControls = { controlsVisible = !controlsVisible },
                        ),
                )
                TapSeekIndicator(hud = hudState.current)
                PlayerGestureHud(
                    hud = hudState.current,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 24.dp),
                )
            }

            if (!inPip && !state.audioOnly && surfaceState.isBuffering && playbackError == null) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(30.dp),
                    color = PlayerChrome.foreground,
                    strokeWidth = 2.dp,
                )
            }

            if (!inPip && state.loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .then(if (landscape) Modifier.statusBarsPadding() else Modifier),
                    color = PlayerChrome.accent,
                    trackColor = PlayerChrome.controlFill,
                )
            }

            if (!inPip && locked) {
                YoutubeLockOverlay(
                    showUnlockHint = unlockHint,
                    onTapVideo = { unlockHint = true },
                    onUnlock = {
                        locked = false
                        unlockHint = false
                        controlsVisible = true
                    },
                    modifier = Modifier.matchParentSize(),
                )
            }

            if (!inPip && !locked && controlsVisible && playbackError == null) {
                // Top scrim + top bar (collapse, title in landscape, play/pause capsule, CC, PiP, gear).
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(YoutubeChrome.topScrim)
                        .then(if (landscape) Modifier else Modifier.statusBarsPadding()),
                ) {
                    YoutubeTopBar(
                        landscape = landscape,
                        title = state.title,
                        channel = state.channelName,
                        playing = surfaceState.isPlaying,
                        captionsOn = state.selectedCaptionTrack != null,
                        onCollapse = onBack,
                        onTogglePlayPause = { surfaceState.togglePlayPause() },
                        onToggleCaptions = {
                            if (state.selectedCaptionTrack != null) {
                                viewModel.selectCaption(null)
                            } else if (state.captionTracks.isNotEmpty()) {
                                viewModel.selectCaption(state.captionTracks.first())
                            } else {
                                sheet = YoutubeSheet.CAPTIONS
                            }
                        },
                        onPip = enterPip,
                        onSettings = { sheet = YoutubeSheet.MAIN },
                    )
                }

                // Centre transport: previous / play-pause / next.
                YoutubeCenterControls(
                    playing = surfaceState.isPlaying,
                    onPrevious = session::playPrevious,
                    onTogglePlayPause = { surfaceState.togglePlayPause() },
                    onNext = session::playNext,
                    modifier = Modifier.align(Alignment.Center),
                )

                // Bottom scrim behind the bottom chrome.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(if (landscape) 160.dp else 96.dp)
                        .background(YoutubeChrome.bottomScrim),
                )

                val shownPosition = scrubPositionMs ?: surfaceState.positionMs
                if (landscape) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            YoutubeTimeCapsule(
                                positionMs = shownPosition,
                                durationMs = surfaceState.durationMs,
                                showRemaining = showRemaining,
                                onToggle = { showRemaining = !showRemaining },
                            )
                            Spacer(Modifier.weight(1f))
                            YoutubeLandscapeActions(
                                state = state,
                                onLike = { viewModel.toggleLoved() },
                                onSave = { viewModel.toggleWatchLater(state.asVideo()) },
                                onShare = { shareYoutubeVideo(context, state.asVideo()) },
                                onMore = { sheet = YoutubeSheet.MAIN },
                                onMoreVideos = { moreTrayOpen = true },
                            )
                            Spacer(Modifier.width(4.dp))
                            YoutubeFullscreenButton(
                                fullscreen = true,
                                onClick = onToggleFullscreen,
                            )
                        }
                        YoutubeSeekBar(
                            positionMs = surfaceState.positionMs,
                            bufferedMs = surfaceState.bufferedMs,
                            durationMs = surfaceState.durationMs,
                            chapters = state.chapters,
                            onScrub = { scrubPositionMs = it },
                            onSeek = { target ->
                                surfaceState.seekTo(target)
                                scrubPositionMs = null
                            },
                        )
                    }
                } else {
                    YoutubeTimeCapsule(
                        positionMs = shownPosition,
                        durationMs = surfaceState.durationMs,
                        showRemaining = showRemaining,
                        onToggle = { showRemaining = !showRemaining },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = 44.dp),
                    )
                    if (!state.audioOnly) {
                        YoutubeFullscreenButton(
                            fullscreen = false,
                            onClick = onToggleFullscreen,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 8.dp, bottom = 44.dp),
                        )
                    }
                    YoutubeSeekBar(
                        positionMs = surfaceState.positionMs,
                        bufferedMs = surfaceState.bufferedMs,
                        durationMs = surfaceState.durationMs,
                        chapters = state.chapters,
                        onScrub = { scrubPositionMs = it },
                        onSeek = { target ->
                            surfaceState.seekTo(target)
                            scrubPositionMs = null
                        },
                        modifier = Modifier.align(Alignment.BottomCenter),
                        trackInset = 19.dp,
                    )
                }
            }

            // Captions stay on screen while the controls hide and sit just above the bottom chrome.
            if (captionText != null) {
                YoutubeCaptionsOverlay(
                    text = captionText,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = when {
                                locked -> if (landscape) 24.dp else 21.dp
                                controlsVisible && landscape -> 140.dp
                                controlsVisible -> 76.dp
                                landscape -> 24.dp
                                else -> 21.dp
                            },
                        ),
                )
            }

            if (playbackError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(16.dp))
                        .background(PlayerChrome.panel)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = PlayerChrome.foreground,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = playbackError ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = PlayerChrome.foreground,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onBack) {
                            Text(stringResource(R.string.ui_action_back), color = PlayerChrome.foregroundMuted)
                        }
                        TextButton(onClick = onVerify) {
                            Text(
                                stringResource(R.string.ui_youtube_verify),
                                color = PlayerChrome.foreground,
                            )
                        }
                        TextButton(onClick = onRetry) {
                            Text(
                                stringResource(R.string.ui_youtube_player_retry),
                                color = PlayerChrome.accent,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // An Up next switch that failed must be visible over the video too: in landscape
            // there is no watch-page panel to carry the message and its Retry button.
            val switchError = state.error
            if (!inPip && playbackError == null && switchError != null) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(16.dp))
                        .background(PlayerChrome.panel)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = PlayerChrome.foreground,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (state.failedVideo != null) {
                            stringResource(R.string.ui_youtube_switch_failed)
                        } else {
                            switchError
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = PlayerChrome.foreground,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onBack) {
                            Text(stringResource(R.string.ui_action_back), color = PlayerChrome.foregroundMuted)
                        }
                        TextButton(onClick = onRetry) {
                            Text(
                                stringResource(R.string.ui_youtube_player_retry),
                                color = PlayerChrome.accent,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }

    if (inPip) {
        videoSurface(modifier)
        return
    }

    YoutubeSettingsHost(
        sheet = sheet,
        landscape = landscape,
        state = state,
        speed = speed,
        backgroundPlay = backgroundPlay,
        sleepTimer = sleep,
        actions = YoutubeSheetActions(
            onSheetChange = { sheet = it },
            onDismiss = { sheet = YoutubeSheet.NONE },
            onSelectQuality = onSelectQuality,
            onSpeedChange = session::changeSpeed,
            onToggleBackgroundPlay = onToggleBackgroundPlay,
            onSelectSleep = sleep::select,
            onSelectCaption = viewModel::selectCaption,
            onToggleAutoplay = viewModel::setAutoplay,
            onToggleRepeat = viewModel::setRepeatVideo,
            onToggleShuffle = viewModel::setShuffleNext,
            onToggleCaptionsWhenMuted = viewModel::setCaptionsWhenMuted,
            onToggleAudioOnly = onToggleAudioOnly,
            onEnterPip = {
                sheet = YoutubeSheet.NONE
                enterPip()
            },
            onLock = {
                sheet = YoutubeSheet.NONE
                controlsVisible = false
                unlockHint = false
                locked = true
            },
        ),
    )



    if (landscape) {
        Box(modifier) {
            videoSurface(Modifier.fillMaxSize())
            overlay(Modifier.matchParentSize())
            if (moreTrayOpen) {
                YoutubeMoreVideosTray(
                    videos = state.related,
                    onPlay = { video ->
                        moreTrayOpen = false
                        viewModel.playVideo(video)
                    },
                    onDismiss = { moreTrayOpen = false },
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    } else {
        Column(
            modifier = modifier.background(MaterialTheme.colorScheme.background),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .aspectRatio(16f / 9f),
            ) {
                videoSurface(Modifier.matchParentSize())
                overlay(Modifier.matchParentSize())
            }
            YoutubePlayerPanel(
                state = state,
                sleepMinutes = sleep.minutes,
                backgroundPlay = backgroundPlay,
                onToggleAudioOnly = onToggleAudioOnly,
                onToggleBackgroundPlay = onToggleBackgroundPlay,
                onToggleSubscribed = viewModel::toggleSubscribed,
                onToggleLoved = { viewModel.toggleLoved() },
                onOpenChannel = { channelId -> onOpenChannel(channelId) },
                onOpenSettings = { sheet = YoutubeSheet.MAIN },
                onPlayVideo = viewModel::playVideo,
                onMore = { video -> sheetVideo = video },
                onClearQueue = viewModel::clearQueue,
                onRemoveFromQueue = viewModel::removeFromQueue,
                onRetry = onRetry,
                onRetryRelated = viewModel::loadRelated,
                modifier = Modifier
                    .fillMaxSize()
                    .offset(y = (-12).dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(MaterialTheme.colorScheme.background),
            )
        }
    }

    YoutubeVideoSheetHost(
        video = sheetVideo,
        music = state.audioOnly,
        lovedIds = state.lovedIds,
        watchLaterIds = state.watchLaterIds,
        watchedIds = emptySet(),
        playlists = state.playlists,
        actions = YoutubeVideoActionCallbacks(
            onWatchLater = { video -> viewModel.toggleWatchLater(video) },
            onToggleLove = { video, music -> viewModel.toggleLoved(video, music) },
            onIgnoreVideo = { video -> viewModel.ignoreVideo(video) },
            onReportVideo = { video -> viewModel.ignoreVideo(video) },
            onIgnoreChannel = { channelId -> viewModel.ignoreChannel(channelId) },
            onTogglePlaylist = { playlistId, video -> viewModel.toggleInPlaylist(playlistId, video) },
            onCreatePlaylist = { name, video -> viewModel.createPlaylist(name, video) },
            onPlayNext = { video ->
                viewModel.playNextInQueue(video)
                Toast.makeText(
                    context,
                    context.getString(R.string.ui_youtube_play_next_added),
                    Toast.LENGTH_SHORT,
                ).show()
            },
            onAddToQueue = { video ->
                viewModel.addToQueue(video)
                Toast.makeText(
                    context,
                    context.getString(R.string.ui_youtube_queued),
                    Toast.LENGTH_SHORT,
                ).show()
            },
        ),
        onDismiss = { sheetVideo = null },
        onDownload = { video -> downloadTarget = video },
        onShare = { video -> shareYoutubeVideo(context, video) },
        showNotInterested = true,
    )
    downloadTarget?.let { video ->
        YoutubeDownloadSheet(video = video, onDismiss = { downloadTarget = null })
    }
}
