@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.ui.youtube

import android.content.res.Configuration
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.player.Media3Factory
import com.animo.app.player.YoutubeBackgroundService
import com.animo.app.player.YoutubePlaybackBridge
import com.animo.app.ui.common.BadgeTone
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SectionHeader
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
import com.animo.app.youtube.YoutubePlayback
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeVideo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
 * Portrait shows the video at the top with the title and controls below; landscape (and PiP) give
 * the video the whole screen. Tap toggles the chrome, double-tap seeks ±10 s, long-press scrubs,
 * vertical drags handle volume/brightness, and the quality / speed / music-mode controls live both
 * in the overlay and under the video.
 */
@Composable
fun YouTubePlayerScreen(
    videoId: String,
    audioOnly: Boolean,
    title: String,
    channel: String,
    startMs: Long = 0L,
    onBack: () -> Unit,
    onPrevious: () -> Unit = onBack,
    onVerify: () -> Unit,
    onPlayRelated: (YoutubeVideo) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { ServiceLocator.youtubeClient }
    val prefs = remember(context) { YoutubePreferences(context) }
    val webFallback: suspend (String) -> com.animo.app.youtube.YoutubeStreamInfo? = remember {
        { id -> ServiceLocator.youtubeWebResolver.resolve(id) }
    }
    val factory = remember(client, webFallback, prefs, videoId, audioOnly, title, channel, startMs) {
        youtubePlayerViewModelFactory(
            client,
            webFallback,
            prefs,
            videoId,
            audioOnly,
            title,
            channel,
            startMs,
        )
    }
    val viewModel: YoutubePlayerViewModel = viewModel(
        key = "yt-player-$videoId",
        factory = factory,
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val backgroundPlay by prefs.backgroundPlay.collectAsStateWithLifecycle(initialValue = true)
    val scope = rememberCoroutineScope()

    // Returning from the verify page: the browser store now holds the user's cookies, so resolve
    // again with a fresh visitor id instead of reusing the session that was refused.
    var awaitingVerify by rememberSaveable { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingVerify) {
                awaitingVerify = false
                viewModel.retryWithFreshSession()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    YouTubePlayerContent(
        state = state,
        onBack = onBack,
        onRetry = viewModel::retry,
        onSelectQuality = viewModel::selectQuality,
        onToggleAudioOnly = viewModel::toggleAudioOnly,
        onVerify = {
            awaitingVerify = true
            onVerify()
        },
        onProgress = viewModel::recordProgress,
        onPlayRelated = onPlayRelated,
        onPrevious = onPrevious,
        onNextVideo = viewModel::playNextVideo,
        onPreviousVideo = viewModel::playPreviousVideo,
        onRetryRelated = viewModel::loadRelated,
        backgroundPlay = backgroundPlay,
        onToggleBackgroundPlay = {
            scope.launch { prefs.setBackgroundPlay(!backgroundPlay) }
        },
        modifier = modifier,
    )
}

@Composable
internal fun YouTubePlayerContent(
    state: YoutubePlayerUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectQuality: (Int?) -> Unit,
    onToggleAudioOnly: () -> Unit,
    onVerify: () -> Unit = {},
    onProgress: (Long, Long, Boolean) -> Unit = { _, _, _ -> },
    onPlayRelated: (YoutubeVideo) -> Unit = {},
    onPrevious: () -> Unit = onBack,
    onNextVideo: () -> Unit = {},
    onPreviousVideo: () -> Boolean = { false },
    onRetryRelated: () -> Unit = {},
    backgroundPlay: Boolean = true,
    onToggleBackgroundPlay: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val playback = state.playback
    ImmersiveVideoEffect(enabled = playback != null, immersive = false)
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AnimoPalette.videoBlack),
    ) {
        when {
            playback != null -> YouTubeStage(
                state = state,
                playback = playback,
                onBack = onBack,
                onRetry = onRetry,
                onSelectQuality = onSelectQuality,
                onToggleAudioOnly = onToggleAudioOnly,
                onVerify = onVerify,
                onProgress = onProgress,
                onPlayRelated = onPlayRelated,
                onPrevious = onPrevious,
                onNextVideo = onNextVideo,
                onPreviousVideo = onPreviousVideo,
                onRetryRelated = onRetryRelated,
                backgroundPlay = backgroundPlay,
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
                    onRetry = onRetry,
                    extraLabel = stringResource(R.string.ui_youtube_verify),
                    onExtra = onVerify,
                    secondaryLabel = stringResource(R.string.ui_action_back),
                    onSecondary = onBack,
                )
            }
            else -> {
                LoadingState(
                    modifier = Modifier.fillMaxSize(),
                    label = stringResource(R.string.ui_youtube_loading),
                )
                BackIcon(onBack = onBack, modifier = Modifier.statusBarsPadding().padding(8.dp))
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
    playback: YoutubePlayback,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectQuality: (Int?) -> Unit,
    onToggleAudioOnly: () -> Unit,
    onVerify: () -> Unit,
    onProgress: (Long, Long, Boolean) -> Unit,
    onPlayRelated: (YoutubeVideo) -> Unit,
    onPrevious: () -> Unit,
    onNextVideo: () -> Unit,
    onPreviousVideo: () -> Boolean,
    onRetryRelated: () -> Unit,
    backgroundPlay: Boolean,
    onToggleBackgroundPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val inPip = rememberInPictureInPicture()
    val enterPip = rememberPipAction()

    val sourceKey = remember(
        playback.videoUrl,
        playback.audioUrl,
        playback.hlsUrl,
        state.reloadToken,
    ) { "${playback.videoUrl}|${playback.audioUrl}|${playback.hlsUrl}|${state.reloadToken}" }

    var speed by rememberSaveable { mutableStateOf(1f) }
    var settingsOpen by rememberSaveable(state.videoId) { mutableStateOf(false) }
    var controlsVisible by remember(sourceKey) { mutableStateOf(true) }
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    var playbackError by remember(sourceKey) { mutableStateOf<String?>(null) }
    val hudState = rememberPlayerHudState()
    val sleep = rememberSaveable(saver = SleepTimerState.Saver) { SleepTimerState() }
    var sleepFired by rememberSaveable { mutableIntStateOf(0) }
    val latestBackgroundPlay = rememberUpdatedState(backgroundPlay)

    // One player for the whole video: a quality/audio-mode change swaps only the media source
    // so the player view, gesture state and position survive (no reset to 0).
    val player = remember {
        Media3Factory.buildYoutubePlayer(
            context = context.applicationContext,
            videoUrl = playback.videoUrl,
            audioUrl = playback.audioUrl,
            hlsUrl = playback.hlsUrl,
        )
    }
    val surfaceState = remember { PlayerSurfaceState(initialSpeed = speed) }
    var initialSeekApplied by remember { mutableStateOf(false) }
    var appliedSourceKey by remember { mutableStateOf(sourceKey) }
    val latestSpeed = rememberUpdatedState(speed)
    val latestOnProgress = rememberUpdatedState(onProgress)
    val latestPrevious = rememberUpdatedState(onPrevious)
    val latestNextVideo = rememberUpdatedState(onNextVideo)
    val latestPreviousVideo = rememberUpdatedState(onPreviousVideo)

    DisposableEffect(player) {
        YoutubePlaybackBridge.attach(
            context = context.applicationContext,
            player = player,
            onNext = { latestNextVideo.value() },
            onPrevious = {
                if (!latestPreviousVideo.value()) latestPrevious.value()
            },
        )
        onDispose { YoutubePlaybackBridge.detach(player) }
    }

    LaunchedEffect(state.title, state.channelName) {
        YoutubePlaybackBridge.updateMeta(state.title, state.channelName)
    }

    DisposableEffect(player, surfaceState) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) playbackError = null
                if (playbackState == Player.STATE_ENDED) {
                    YoutubeBackgroundService.stop(context)
                    val duration = player.duration
                    if (duration > 0L) {
                        latestOnProgress.value(
                            player.currentPosition.coerceAtLeast(0L),
                            duration,
                            true,
                        )
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.message ?: error.errorCodeName
            }
        }
        player.addListener(listener)
        player.setPlaybackSpeed(latestSpeed.value)
        surfaceState.bind(
            togglePlayPause = { if (player.isPlaying) player.pause() else player.play() },
            seekTo = { positionMs -> player.seekTo(positionMs.coerceAtLeast(0L)) },
            skipBy = { deltaMs -> player.seekTo((player.currentPosition + deltaMs).coerceAtLeast(0L)) },
            pause = { player.pause() },
            stop = { player.stop() },
            setSpeed = { value -> player.setPlaybackSpeed(value) },
        )
        player.prepare()
        if (!initialSeekApplied && state.startPositionMs > 0L) {
            player.seekTo(state.startPositionMs)
            initialSeekApplied = true
        }
        player.playWhenReady = true
        onDispose {
            val duration = player.duration
            if (duration > 0L) {
                latestOnProgress.value(
                    player.currentPosition.coerceAtLeast(0L),
                    duration,
                    true,
                )
            }
            YoutubeBackgroundService.stop(context)
            surfaceState.unbind()
            player.removeListener(listener)
            player.release()
        }
    }

    // Quality / Music-mode changes: swap the source in place at the current timestamp, keeping
    // play/pause and speed. The PlayerView keeps the last frame until the new source is ready.
    LaunchedEffect(player, sourceKey) {
        if (sourceKey == appliedSourceKey) return@LaunchedEffect
        if (YoutubePlaybackBridge.consumeExternalSwitch(sourceKey)) {
            appliedSourceKey = sourceKey
            return@LaunchedEffect
        }
        val resumePosition = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        val keepSpeed = latestSpeed.value
        val duration = player.duration
        if (duration > 0L) {
            latestOnProgress.value(resumePosition, duration, true)
        }
        Media3Factory.switchYoutubeSource(
            player = player,
            context = context.applicationContext,
            videoUrl = playback.videoUrl,
            audioUrl = playback.audioUrl,
            hlsUrl = playback.hlsUrl,
            startPositionMs = resumePosition,
        )
        player.setPlaybackSpeed(keepSpeed)
        player.playWhenReady = wasPlaying
        appliedSourceKey = sourceKey
    }

    // host -> overlay: 4 Hz position/duration/buffered/playing/buffering.
    LaunchedEffect(player, surfaceState) {
        var tick = 0
        while (true) {
            val rawDuration = player.duration
            val position = player.currentPosition.coerceAtLeast(0L)
            val duration = if (rawDuration == C.TIME_UNSET) 0L else rawDuration.coerceAtLeast(0L)
            surfaceState.update(
                positionMs = position,
                durationMs = duration,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
            )
            // Save watch progress roughly every 5 s (ViewModel also throttles its writes).
            if (tick % 20 == 0 && duration > 0L && player.playbackState == Player.STATE_READY) {
                latestOnProgress.value(position, duration, false)
            }
            tick++
            delay(250L)
        }
    }

    LaunchedEffect(speed) { surfaceState.setSpeed(speed) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        var wasPlaying = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    wasPlaying = player.isPlaying
                    val duration = player.duration
                    if (duration > 0L) {
                        latestOnProgress.value(
                            player.currentPosition.coerceAtLeast(0L),
                            duration,
                            true,
                        )
                    }
                    if (wasPlaying) {
                        if (latestBackgroundPlay.value) {
                            YoutubeBackgroundService.start(context, state.title, state.channelName)
                        } else {
                            player.pause()
                        }
                    }
                }
                Lifecycle.Event.ON_START -> {
                    YoutubeBackgroundService.stop(context)
                    if (wasPlaying) {
                        wasPlaying = false
                        player.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Sleep timer: wall-clock countdown, or "end of video" polling. Re-picking the same preset
    // restarts it because the effect keys on the selection token too.
    LaunchedEffect(sleep.minutes, sleep.token) {
        when (sleep.minutes) {
            null -> Unit
            0 -> {
                while (true) {
                    delay(500L)
                    val duration = surfaceState.durationMs
                    if (duration > 0L && surfaceState.positionMs >= duration - 1_000L) {
                        sleep.disarm()
                        sleepFired++
                        break
                    }
                }
            }
            else -> {
                var last = SystemClock.elapsedRealtime()
                while (true) {
                    delay(1_000L)
                    val now = SystemClock.elapsedRealtime()
                    val elapsed = now - last
                    last = now
                    if (sleep.tick(elapsed)) {
                        sleepFired++
                        break
                    }
                }
            }
        }
    }

    LaunchedEffect(sleepFired) {
        if (sleepFired == 0) return@LaunchedEffect
        val duration = surfaceState.durationMs
        if (duration > 0L) {
            latestOnProgress.value(surfaceState.positionMs, duration, true)
        }
        surfaceState.stop()
        YoutubeBackgroundService.stop(context)
        context.findActivity()?.window?.clearFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
        Toast.makeText(
            context.applicationContext,
            context.getString(R.string.ui_youtube_sleep_ended),
            Toast.LENGTH_SHORT,
        ).show()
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
                AsyncImage(
                    model = state.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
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
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(PlayerChrome.controlFill)
                        .clickable { surfaceState.togglePlayPause() },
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
                                contentDescription = null,
                                tint = PlayerChrome.foreground,
                            )
                        }
                        IconButton(onClick = { surfaceState.togglePlayPause() }) {
                            Icon(
                                imageVector = if (surfaceState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = PlayerChrome.foreground,
                            )
                        }
                        IconButton(onClick = { surfaceState.skipBy(10_000L) }) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = null,
                                tint = PlayerChrome.foreground,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        MusicModeChip(
                            audioOnly = state.audioOnly,
                            onClick = onToggleAudioOnly,
                            overlay = true,
                        )
                        Spacer(Modifier.width(4.dp))
                        if (!state.audioOnly) {
                            QualityControl(
                                state = state,
                                onSelectQuality = onSelectQuality,
                                overlay = true,
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        SpeedControl(
                            speed = speed,
                            onSpeedChange = { speed = it },
                            overlay = true,
                        )
                    }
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
            onSpeedChange = { speed = it },
            onSelectQuality = onSelectQuality,
            onToggleAudioOnly = onToggleAudioOnly,
            backgroundPlay = backgroundPlay,
            onToggleBackgroundPlay = onToggleBackgroundPlay,
            sleepTimer = sleep,
            onSelectSleep = sleep::select,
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
            PlayerInfoPanel(
                state = state,
                surfaceState = surfaceState,
                sleepMinutes = sleep.minutes,
                onToggleAudioOnly = onToggleAudioOnly,
                onPlayRelated = onPlayRelated,
                onRetryRelated = onRetryRelated,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerInfoPanel(
    state: YoutubePlayerUiState,
    surfaceState: PlayerSurfaceState,
    sleepMinutes: Int?,
    onToggleAudioOnly: () -> Unit,
    onPlayRelated: (YoutubeVideo) -> Unit,
    onRetryRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val activeQuality = state.activeQuality?.label
    val metaChips = buildList {
        val channel = state.channelName.ifBlank { "YouTube" }
        add(channel to BadgeTone.Muted)
        if (state.info?.isLive == true) {
            add(stringResource(R.string.ui_youtube_live) to BadgeTone.Danger)
        } else {
            val durationSeconds = state.info?.lengthSeconds?.takeIf { it > 0 }
            if (durationSeconds != null) {
                add(
                    com.animo.app.youtube.formatYoutubeDuration(durationSeconds) to
                        BadgeTone.Muted,
                )
            }
        }
        if (activeQuality != null) add(activeQuality to BadgeTone.Accent)
        if (state.audioOnly) add(stringResource(R.string.ui_youtube_player_music_mode) to BadgeTone.Accent)
        if (state.related.isNotEmpty()) {
            add(
                stringResource(R.string.ui_youtube_up_next_count, state.related.size) to
                    BadgeTone.Accent,
            )
        }
        if (sleepMinutes != null) {
            add(
                if (sleepMinutes == 0) {
                    stringResource(R.string.ui_youtube_sleep_chip_end)
                } else {
                    stringResource(R.string.ui_youtube_sleep_chip_min, sleepMinutes)
                } to BadgeTone.Amber,
            )
        }
    }
    val firstRelated = state.related.firstOrNull()
    val showContinue = surfaceState.durationMs > 0L &&
        (surfaceState.positionMs >= 5_000L || state.startPositionMs > 0L)
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (metaChips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                metaChips.forEach { (label, tone) ->
                    YoutubeMetaBadge(text = label, tone = tone)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    if (firstRelated != null) {
                        onPlayRelated(firstRelated)
                    } else {
                        surfaceState.seekTo(0L)
                        if (!surfaceState.isPlaying) surfaceState.togglePlayPause()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (firstRelated != null) R.string.ui_youtube_play_next
                        else R.string.ui_youtube_replay,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Music mode is the YouTube equivalent of the anime page's SUB/DUB circular toggle.
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (state.audioOnly) colors.primary.copy(alpha = 0.18f) else colors.surfaceContainer)
                    .border(1.dp, if (state.audioOnly) colors.primary else colors.outline, CircleShape)
                    .clickable(onClick = onToggleAudioOnly),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = stringResource(R.string.ui_youtube_player_music_mode),
                    tint = if (state.audioOnly) colors.primary else colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (showContinue) {
            ContinueWatchingCardYt(
                state = state,
                surfaceState = surfaceState,
                onClick = { surfaceState.togglePlayPause() },
            )
        }

        UpNextSection(
            state = state,
            firstRelated = firstRelated,
            onPlayRelated = onPlayRelated,
            onRetryRelated = onRetryRelated,
        )
    }
}

/** Styled like the anime detail page's Continue-watching card. */
@Composable
private fun ContinueWatchingCardYt(
    state: YoutubePlayerUiState,
    surfaceState: PlayerSurfaceState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val duration = surfaceState.durationMs
    val fraction = if (duration > 0L) {
        (surfaceState.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else {
        0f
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionHeader(title = stringResource(R.string.ui_youtube_continue_watching))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.primary.copy(alpha = 0.35f), shape)
                .clickable(onClick = onClick)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (surfaceState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = state.activeQuality?.label ?: state.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.ui_youtube_watching_meta,
                        formatClock(surfaceState.positionMs),
                        state.activeQuality?.label ?: "Auto",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.12f)),
                ) {
                    if (fraction > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                        )
                    }
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpNextSection(
    state: YoutubePlayerUiState,
    firstRelated: YoutubeVideo?,
    onPlayRelated: (YoutubeVideo) -> Unit,
    onRetryRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SectionHeader(
                title = stringResource(R.string.ui_youtube_up_next),
                subtitle = if (state.related.isNotEmpty()) {
                    stringResource(R.string.ui_youtube_up_next_count, state.related.size)
                } else {
                    null
                },
                modifier = Modifier.weight(1f),
            )
            if (firstRelated != null) {
                FilledTonalButton(
                    onClick = { onPlayRelated(firstRelated) },
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_play_next),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
            IconButton(onClick = onRetryRelated, enabled = !state.relatedLoading) {
                if (state.relatedLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.ui_youtube_refresh),
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        if (state.relatedError != null && state.related.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ui_youtube_related_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetryRelated) {
                    Text(stringResource(R.string.ui_youtube_player_retry))
                }
            }
        } else if (state.relatedLoading && state.related.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = colors.primary,
                )
            }
        } else if (state.related.isNotEmpty()) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                // Leave a little slack so rounding/density never pushes the second column onto a
                // new row (the two tiles plus the 12dp gap must fit inside maxWidth).
                val tileWidth = (maxWidth - 20.dp) / 2
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    state.related.forEachIndexed { index, video ->
                        YtRelatedTile(
                            video = video,
                            index = index,
                            first = index == 0,
                            width = tileWidth,
                            onClick = { onPlayRelated(video) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YtRelatedTile(
    video: YoutubeVideo,
    index: Int,
    first: Boolean,
    width: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier
            .width(width)
            .clip(shape)
            .background(if (first) colors.primary.copy(alpha = 0.10f) else colors.surfaceContainer)
            .border(
                width = 1.dp,
                color = if (first) colors.primary.copy(alpha = 0.55f) else colors.outline.copy(alpha = 0.5f),
                shape = shape,
            )
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(colors.surfaceContainerHigh),
        ) {
            if (!video.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
            Text(
                text = (index + 1).toString().padStart(2, '0'),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            video.durationText?.let { duration ->
                Text(
                    text = duration,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xCC000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                video.channelName?.takeIf { it.isNotBlank() },
                video.viewsText?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (first) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(colors.primary.copy(alpha = 0.8f)),
            )
        }
    }
}

@Composable
private fun YoutubeMetaBadge(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val background = when (tone) {
        BadgeTone.Accent -> colors.primary.copy(alpha = 0.16f)
        BadgeTone.Muted -> colors.onSurface.copy(alpha = 0.07f)
        BadgeTone.Outlined -> Color.Transparent
        BadgeTone.Danger -> colors.error.copy(alpha = 0.16f)
        BadgeTone.Amber -> colors.tertiary.copy(alpha = 0.16f)
    }
    val content = when (tone) {
        BadgeTone.Accent -> colors.primary
        BadgeTone.Muted -> colors.onSurfaceVariant
        BadgeTone.Outlined -> colors.onSurfaceVariant
        BadgeTone.Danger -> colors.error
        BadgeTone.Amber -> colors.tertiary
    }
    val shape = RoundedCornerShape(6.dp)
    var box = modifier
        .clip(shape)
        .background(background)
    if (tone == BadgeTone.Outlined) {
        box = box.border(1.dp, colors.outline, shape)
    }
    Text(
        text = text,
        modifier = box.padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = content,
        maxLines = 1,
    )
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

                SettingsSectionLabel("Playback")
                SettingsToggleRow(
                    icon = Icons.Rounded.GraphicEq,
                    title = stringResource(R.string.ui_youtube_background_play),
                    subtitle = stringResource(R.string.ui_youtube_background_play_hint),
                    checked = backgroundPlay,
                    onClick = onToggleBackgroundPlay,
                )
                SettingsToggleRow(
                    icon = Icons.Rounded.MusicNote,
                    title = stringResource(R.string.ui_youtube_player_music_mode),
                    subtitle = stringResource(R.string.ui_youtube_music_mode_hint),
                    checked = state.audioOnly,
                    onClick = onToggleAudioOnly,
                )
                SettingsActionRow(
                    icon = Icons.Rounded.PictureInPictureAlt,
                    title = stringResource(R.string.ui_youtube_player_pip),
                    subtitle = stringResource(R.string.ui_youtube_pip_hint),
                    onClick = onEnterPip,
                )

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

private fun qualityLabel(state: YoutubePlayerUiState, compact: Boolean): String {
    val active = state.activeQuality
    return when {
        compact -> active?.label ?: "Auto"
        state.selectedHeight == null && active != null -> "Auto (${active.label})"
        else -> active?.label ?: "Auto"
    }
}

@Composable
private fun QualityControl(
    state: YoutubePlayerUiState,
    onSelectQuality: (Int?) -> Unit,
    overlay: Boolean,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        if (overlay) {
            PlayerChip(
                text = qualityLabel(state, compact = true),
                onClick = { open = true },
                modifier = Modifier.size(OverlayChipWidth, OverlayChipHeight),
            )
        } else {
            AssistChip(
                onClick = { open = true },
                label = { Text(qualityLabel(state, compact = false)) },
                leadingIcon = { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) },
            )
        }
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
    overlay: Boolean,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        if (overlay) {
            PlayerChip(
                text = formatSpeed(speed),
                onClick = { open = true },
                modifier = Modifier.size(OverlayChipWidth, OverlayChipHeight),
            )
        } else {
            AssistChip(
                onClick = { open = true },
                label = { Text(formatSpeed(speed)) },
                leadingIcon = {
                    Icon(Icons.Rounded.Speed, null, modifier = Modifier.size(16.dp))
                },
            )
        }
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
    overlay: Boolean,
    modifier: Modifier = Modifier,
) {
    if (overlay) {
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
    } else {
        FilterChip(
            selected = audioOnly,
            onClick = onClick,
            label = { Text(stringResource(R.string.ui_youtube_player_music_mode)) },
            modifier = modifier,
        )
    }
}

/** Small translucent control used inside the video overlay. */
@Composable
private fun PlayerChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    active: Boolean = false,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) PlayerChrome.accent else PlayerChrome.controlFill)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) PlayerChrome.onAccent else PlayerChrome.foreground,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) PlayerChrome.onAccent else PlayerChrome.foreground,
            maxLines = 1,
        )
    }
}
