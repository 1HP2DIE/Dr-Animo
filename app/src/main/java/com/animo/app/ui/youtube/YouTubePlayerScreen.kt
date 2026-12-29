@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.ui.youtube

import android.content.res.Configuration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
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
import com.animo.app.ui.common.formatClock
import com.animo.app.ui.player.ImmersiveVideoEffect
import com.animo.app.ui.player.SleepTimerState
import com.animo.app.ui.player.PlayerChrome
import com.animo.app.ui.player.PlayerGestureHud
import com.animo.app.ui.player.PlayerSeekBar
import com.animo.app.ui.player.PlayerSurfaceState
import com.animo.app.ui.player.TapSeekIndicator
import com.animo.app.ui.player.VideoFit
import com.animo.app.ui.player.playerGestures
import com.animo.app.ui.player.rememberInPictureInPicture
import com.animo.app.ui.player.rememberPipAction
import com.animo.app.ui.player.rememberPlayerHudState
import com.animo.app.ui.theme.AnimoPalette
import com.animo.app.youtube.YoutubeCaptionTrack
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

    var settingsOpen by rememberSaveable(state.videoId) { mutableStateOf(false) }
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
            if (!inPip) {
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

            if (!inPip && controlsVisible && playbackError == null) {
                // Top scrim + back / title / PiP.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(AnimoPalette.playerTopScrim)
                        .statusBarsPadding(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BackIcon(onBack = onBack)
                        Text(
                            text = state.title,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            style = MaterialTheme.typography.titleMedium,
                            color = PlayerChrome.foreground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!state.audioOnly) {
                            IconButton(onClick = onToggleFullscreen) {
                                Icon(
                                    imageVector = if (fullscreen) Icons.Rounded.FullscreenExit
                                    else Icons.Rounded.Fullscreen,
                                    contentDescription = stringResource(
                                        if (fullscreen) R.string.ui_player_exit_fullscreen
                                        else R.string.ui_player_fullscreen,
                                    ),
                                    tint = PlayerChrome.foreground,
                                )
                            }
                        }
                        IconButton(onClick = enterPip) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.ui_youtube_player_pip),
                                tint = PlayerChrome.foreground,
                            )
                        }
                        IconButton(onClick = { settingsOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.ui_youtube_player_settings),
                                tint = PlayerChrome.foreground,
                            )
                        }
                    }
                }

                // Center play/pause.
                val playPauseLabel = stringResource(
                    if (surfaceState.isPlaying) R.string.ui_youtube_pause else R.string.ui_youtube_play,
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(PlayerChrome.controlFill)
                        .clickable { surfaceState.togglePlayPause() }
                        .semantics {
                            role = Role.Button
                            contentDescription = playPauseLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (surfaceState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = PlayerChrome.foreground,
                        modifier = Modifier.size(32.dp),
                    )
                }

                // Bottom scrim: seek bar + transport + quality/speed/music controls.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(AnimoPalette.playerBottomScrim)
                        .then(if (landscape) Modifier.navigationBarsPadding() else Modifier)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    val shownPosition = scrubPositionMs ?: surfaceState.positionMs
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = formatClock(shownPosition),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlayerChrome.foreground,
                        )
                        PlayerSeekBar(
                            positionMs = surfaceState.positionMs,
                            bufferedMs = surfaceState.bufferedMs,
                            durationMs = surfaceState.durationMs,
                            onScrub = { scrubPositionMs = it },
                            onSeek = { target ->
                                surfaceState.seekTo(target)
                                scrubPositionMs = null
                            },
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                        )
                        Text(
                            text = formatClock(surfaceState.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlayerChrome.foreground,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { surfaceState.skipBy(-10_000L) }) {
                            Icon(
                                imageVector = Icons.Rounded.Replay10,
                                contentDescription = stringResource(R.string.ui_youtube_rewind),
                                tint = PlayerChrome.foreground,
                            )
                        }
                        IconButton(onClick = { surfaceState.togglePlayPause() }) {
                            Icon(
                                imageVector = if (surfaceState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(
                                    if (surfaceState.isPlaying) R.string.ui_youtube_pause else R.string.ui_youtube_play,
                                ),
                                tint = PlayerChrome.foreground,
                            )
                        }
                        IconButton(onClick = { surfaceState.skipBy(10_000L) }) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = stringResource(R.string.ui_youtube_forward),
                                tint = PlayerChrome.foreground,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (!state.local) {
                            MusicModeChip(
                                audioOnly = state.audioOnly,
                                onClick = onToggleAudioOnly,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        if (!state.audioOnly) {
                            QualityControl(
                                state = state,
                                onSelectQuality = onSelectQuality,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        SpeedControl(
                            speed = speed,
                            onSpeedChange = session::changeSpeed,
                        )
                    }
                }
            }

            // Captions stay on screen while the controls hide and sit just above the bottom bar.
            if (captionText != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = 24.dp,
                            end = 24.dp,
                            bottom = if (controlsVisible) {
                                if (landscape) 112.dp else 110.dp
                            } else {
                                36.dp
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = captionText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xCC000000))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

    if (settingsOpen) {
        YouTubeSettingsDialog(
            state = state,
            speed = speed,
            onSpeedChange = session::changeSpeed,
            onSelectQuality = onSelectQuality,
            onToggleAudioOnly = onToggleAudioOnly,
            backgroundPlay = backgroundPlay,
            onToggleBackgroundPlay = onToggleBackgroundPlay,
            sleepTimer = sleep,
            onSelectSleep = sleep::select,
            onSelectCaption = viewModel::selectCaption,
            onToggleAutoplay = viewModel::setAutoplay,
            onToggleRepeat = viewModel::setRepeatVideo,
            onToggleShuffle = viewModel::setShuffleNext,
            onEnterPip = {
                settingsOpen = false
                enterPip()
            },
            onDismiss = { settingsOpen = false },
        )
    }

    if (landscape) {
        Box(modifier) {
            videoSurface(Modifier.fillMaxSize())
            overlay(Modifier.matchParentSize())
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
                onOpenSettings = { settingsOpen = true },
                onPlayVideo = viewModel::playVideo,
                onMore = { video -> sheetVideo = video },
                onClearQueue = viewModel::clearQueue,
                onRemoveFromQueue = viewModel::removeFromQueue,
                onRetry = onRetry,
                onRetryRelated = viewModel::loadRelated,
                modifier = Modifier.fillMaxSize(),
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

/** Playback settings dialog: grouped choices + full-width toggles matching the app's settings style. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YouTubeSettingsDialog(
    state: YoutubePlayerUiState,
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    onSelectQuality: (Int?) -> Unit,
    onToggleAudioOnly: () -> Unit,
    backgroundPlay: Boolean,
    onToggleBackgroundPlay: () -> Unit,
    sleepTimer: SleepTimerState,
    onSelectSleep: (Int?) -> Unit,
    onSelectCaption: (YoutubeCaptionTrack?) -> Unit,
    onToggleAutoplay: (Boolean) -> Unit,
    onToggleRepeat: (Boolean) -> Unit,
    onToggleShuffle: (Boolean) -> Unit,
    onEnterPip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceContainer,
            tonalElevation = 4.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.ui_youtube_player_settings),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                        )
                        if (state.title.isNotBlank()) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.ui_player_menu_close),
                            tint = colors.onSurfaceVariant,
                        )
                    }
                }

                SettingsSectionLabel(stringResource(R.string.ui_youtube_player_quality))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val default = state.info?.defaultQuality()
                    SettingsChoiceChip(
                        label = if (default != null) {
                            stringResource(R.string.ui_youtube_player_auto_quality, default.label)
                        } else {
                            stringResource(R.string.ui_youtube_player_quality)
                        },
                        selected = state.selectedHeight == null,
                        onClick = { onSelectQuality(null) },
                    )
                    state.qualities.forEach { quality ->
                        SettingsChoiceChip(
                            label = quality.label,
                            selected = state.selectedHeight == quality.height,
                            onClick = { onSelectQuality(quality.height) },
                        )
                    }
                }

                SettingsSectionLabel(stringResource(R.string.ui_youtube_player_speed))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaybackSpeeds.forEach { option ->
                        SettingsChoiceChip(
                            label = formatSpeed(option),
                            selected = speed == option,
                            onClick = { onSpeedChange(option) },
                        )
                    }
                }

                SettingsSectionLabel(stringResource(R.string.ui_youtube_player_playback))
                SettingsToggleRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = stringResource(R.string.ui_youtube_background_play),
                    subtitle = stringResource(R.string.ui_youtube_background_play_hint),
                    checked = backgroundPlay,
                    onClick = onToggleBackgroundPlay,
                )
                // A downloaded file has no separate audio track, so music mode does not apply.
                if (!state.local) {
                    SettingsToggleRow(
                        icon = Icons.Rounded.MusicNote,
                        title = stringResource(R.string.ui_youtube_player_music_mode),
                        subtitle = stringResource(R.string.ui_youtube_music_mode_hint),
                        checked = state.audioOnly,
                        onClick = onToggleAudioOnly,
                    )
                }
                SettingsActionRow(
                    icon = Icons.Rounded.PictureInPictureAlt,
                    title = stringResource(R.string.ui_youtube_player_pip),
                    subtitle = stringResource(R.string.ui_youtube_pip_hint),
                    onClick = onEnterPip,
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.PlayArrow,
                    title = stringResource(R.string.ui_youtube_player_autoplay),
                    subtitle = stringResource(R.string.ui_youtube_player_autoplay_hint),
                    checked = state.autoplay,
                    onClick = { onToggleAutoplay(!state.autoplay) },
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.Repeat,
                    title = stringResource(R.string.ui_youtube_player_repeat),
                    subtitle = stringResource(R.string.ui_youtube_player_repeat_hint),
                    checked = state.repeatVideo,
                    onClick = { onToggleRepeat(!state.repeatVideo) },
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.Shuffle,
                    title = stringResource(R.string.ui_youtube_player_shuffle),
                    subtitle = stringResource(R.string.ui_youtube_player_shuffle_hint),
                    checked = state.shuffleNext,
                    onClick = { onToggleShuffle(!state.shuffleNext) },
                )

                if (state.captionTracks.isNotEmpty() || state.selectedCaptionTrack != null) {
                    SettingsSectionLabel(
                        text = stringResource(R.string.ui_youtube_player_captions),
                        icon = Icons.Rounded.Subtitles,
                    )
                    if (state.captionLoading) {
                        Text(
                            text = stringResource(R.string.ui_youtube_player_captions_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.primary,
                        )
                    }
                    SettingsCaptionRow(
                        title = stringResource(R.string.ui_youtube_player_captions_off),
                        selected = state.selectedCaptionTrack == null,
                        onClick = { onSelectCaption(null) },
                    )
                    state.captionTracks.forEach { track ->
                        SettingsCaptionRow(
                            title = captionTrackLabel(track),
                            selected = state.selectedCaptionTrack == track,
                            onClick = { onSelectCaption(track) },
                        )
                    }
                }

                SettingsSectionLabel(
                    text = stringResource(R.string.ui_youtube_sleep_timer),
                    icon = Icons.Rounded.Bedtime,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SettingsChoiceChip(
                        label = stringResource(R.string.ui_youtube_sleep_off),
                        selected = sleepTimer.minutes == null,
                        onClick = { onSelectSleep(null) },
                    )
                    YoutubeSleepMinutes.forEach { minutes ->
                        val label = if (minutes == 0) {
                            stringResource(R.string.ui_youtube_sleep_end)
                        } else {
                            stringResource(R.string.ui_youtube_sleep_minutes, minutes)
                        }
                        SettingsChoiceChip(
                            label = label,
                            selected = sleepTimer.minutes == minutes,
                            onClick = { onSelectSleep(minutes) },
                        )
                    }
                }
                sleepTimer.minutes?.let { mode ->
                    val hint = if (mode == 0) {
                        stringResource(R.string.ui_youtube_sleep_left_end)
                    } else {
                        stringResource(
                            R.string.ui_youtube_sleep_left,
                            sleepTimer.minutesLeft.coerceAtLeast(1),
                        )
                    }
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Row(
        modifier = modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.18f) else colors.surfaceContainerHigh)
            .border(
                1.dp,
                if (selected) colors.primary.copy(alpha = 0.65f) else colors.outline.copy(alpha = 0.45f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.primary else colors.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (checked) colors.primary.copy(alpha = 0.08f) else colors.surfaceContainerHigh)
            .border(
                1.dp,
                if (checked) colors.primary.copy(alpha = 0.35f) else colors.outline.copy(alpha = 0.35f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (checked) colors.primary.copy(alpha = 0.16f) else colors.onSurface.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** One caption track row: whole row clickable, a check mark on the selected one. */
@Composable
private fun SettingsCaptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.08f) else colors.surfaceContainerHigh)
            .border(
                1.dp,
                if (selected) colors.primary.copy(alpha = 0.35f) else colors.outline.copy(alpha = 0.35f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** "English" or "English (auto)" for an auto-generated track; the language code when unnamed. */
@Composable
private fun captionTrackLabel(track: YoutubeCaptionTrack): String {
    val name = track.name.ifBlank { track.languageCode }
    return if (track.autoGenerated) {
        stringResource(R.string.ui_youtube_player_captions_auto, name)
    } else {
        name
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerHigh)
            .border(1.dp, colors.outline.copy(alpha = 0.35f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.onSurface.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

// ---------------------------------------------------------------- player controls

@Composable
private fun qualityLabel(state: YoutubePlayerUiState): String =
    state.activeQuality?.label ?: stringResource(R.string.ui_youtube_player_auto)

@Composable
private fun QualityControl(
    state: YoutubePlayerUiState,
    onSelectQuality: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        PlayerChip(
            text = qualityLabel(state),
            onClick = { open = true },
            modifier = Modifier.size(OverlayChipWidth, OverlayChipHeight),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val default = state.info?.defaultQuality()
            DropdownMenuItem(
                text = {
                    Text(
                        if (default != null) {
                            stringResource(R.string.ui_youtube_player_auto_quality, default.label)
                        } else {
                            stringResource(R.string.ui_youtube_player_quality)
                        },
                    )
                },
                onClick = {
                    onSelectQuality(null)
                    open = false
                },
                trailingIcon = {
                    if (state.selectedHeight == null) Icon(Icons.Rounded.Check, null)
                },
            )
            state.qualities.forEach { quality ->
                DropdownMenuItem(
                    text = { Text(quality.label) },
                    onClick = {
                        onSelectQuality(quality.height)
                        open = false
                    },
                    trailingIcon = {
                        if (state.selectedHeight == quality.height) Icon(Icons.Rounded.Check, null)
                    },
                )
            }
        }
    }
}

private fun formatSpeed(speed: Float): String {
    val rounded = (speed * 100f).toInt() / 100f
    return if (rounded == rounded.toInt().toFloat()) "${rounded.toInt()}x" else "${rounded}x"
}

@Composable
private fun SpeedControl(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        PlayerChip(
            text = formatSpeed(speed),
            onClick = { open = true },
            modifier = Modifier.size(OverlayChipWidth, OverlayChipHeight),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            PlaybackSpeeds.forEach { option ->
                DropdownMenuItem(
                    text = { Text(formatSpeed(option)) },
                    onClick = {
                        onSpeedChange(option)
                        open = false
                    },
                    trailingIcon = {
                        if (speed == option) Icon(Icons.Rounded.Check, null)
                    },
                )
            }
        }
    }
}

@Composable
private fun MusicModeChip(
    audioOnly: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Icon-only in the video bar: the row already carries three transport controls, and a
    // full label pushed the speed chip off the edge on a 360 dp screen.
    Box(
        modifier = modifier
            .size(OverlayChipWidth, OverlayChipHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(if (audioOnly) PlayerChrome.accent else PlayerChrome.controlFill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = stringResource(R.string.ui_youtube_player_music_mode),
            tint = if (audioOnly) PlayerChrome.onAccent else PlayerChrome.foreground,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Small translucent control used inside the video overlay. */
@Composable
private fun PlayerChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(PlayerChrome.controlFill)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = PlayerChrome.foreground,
            maxLines = 1,
        )
    }
}
