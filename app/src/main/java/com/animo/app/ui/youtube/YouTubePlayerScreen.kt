@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.animo.app.ui.youtube

import android.content.res.Configuration
import android.view.ViewGroup
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.common.formatClock
import com.animo.app.ui.player.ImmersiveVideoEffect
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

private const val CONTROLS_AUTO_HIDE_MS = 3_000L

private val PlaybackSpeeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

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
        onRetryRelated = viewModel::loadRelated,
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
    onRetryRelated: () -> Unit = {},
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
                onRetryRelated = onRetryRelated,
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
    onRetryRelated: () -> Unit,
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
    var controlsVisible by remember(sourceKey) { mutableStateOf(true) }
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    var playbackError by remember(sourceKey) { mutableStateOf<String?>(null) }
    val hudState = rememberPlayerHudState()

    // One player for the whole video: a quality/audio-mode change swaps only the media source
    // so the player view, gesture state and position survive (no reset to 0).
    val player = remember(state.videoId) {
        Media3Factory.buildYoutubePlayer(
            context = context.applicationContext,
            videoUrl = playback.videoUrl,
            audioUrl = playback.audioUrl,
            hlsUrl = playback.hlsUrl,
        )
    }
    val surfaceState = remember(state.videoId) { PlayerSurfaceState(initialSpeed = speed) }
    var initialSeekApplied by remember(state.videoId) { mutableStateOf(false) }
    var appliedSourceKey by remember(state.videoId) { mutableStateOf(sourceKey) }
    val latestSpeed = rememberUpdatedState(speed)
    val latestOnProgress = rememberUpdatedState(onProgress)

    DisposableEffect(player, surfaceState) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) playbackError = null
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
            surfaceState.unbind()
            player.removeListener(listener)
            player.release()
        }
    }

    // Quality / Music-mode changes: swap the source in place at the current timestamp, keeping
    // play/pause and speed. The PlayerView keeps the last frame until the new source is ready.
    LaunchedEffect(player, sourceKey) {
        if (sourceKey == appliedSourceKey) return@LaunchedEffect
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
                    if (wasPlaying) player.pause()
                }
                Lifecycle.Event.ON_START -> {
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
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = PlayerChrome.foreground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (state.channelName.isNotBlank()) {
                                Text(
                                    text = state.channelName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PlayerChrome.foregroundMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (state.audioOnly) {
                            Text(
                                text = stringResource(R.string.ui_youtube_player_music_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = PlayerChrome.foregroundMuted,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                        }
                        IconButton(onClick = enterPip) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = stringResource(R.string.ui_youtube_player_pip),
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
                        Spacer(Modifier.width(6.dp))
                        if (!state.audioOnly) {
                            QualityControl(
                                state = state,
                                onSelectQuality = onSelectQuality,
                                overlay = true,
                            )
                            Spacer(Modifier.width(6.dp))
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
                speed = speed,
                onSpeedChange = { speed = it },
                onSelectQuality = onSelectQuality,
                onToggleAudioOnly = onToggleAudioOnly,
                onEnterPip = enterPip,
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
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    onSelectQuality: (Int?) -> Unit,
    onToggleAudioOnly: () -> Unit,
    onEnterPip: () -> Unit,
    onPlayRelated: (YoutubeVideo) -> Unit,
    onRetryRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = state.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.channelName.isNotBlank()) {
            Text(
                text = state.channelName,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = state.audioOnly,
                onClick = onToggleAudioOnly,
                label = { Text(stringResource(R.string.ui_youtube_player_music_mode)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
            if (!state.audioOnly) {
                QualityControl(
                    state = state,
                    onSelectQuality = onSelectQuality,
                    overlay = false,
                )
            }
            SpeedControl(
                speed = speed,
                onSpeedChange = onSpeedChange,
                overlay = false,
            )
            AssistChip(
                onClick = onEnterPip,
                label = { Text(stringResource(R.string.ui_youtube_player_pip)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.PictureInPictureAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
        if (state.audioOnly) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.ui_youtube_player_music_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RelatedSection(
            state = state,
            onPlayRelated = onPlayRelated,
            onRetryRelated = onRetryRelated,
        )
    }
}

@Composable
private fun RelatedSection(
    state: YoutubePlayerUiState,
    onPlayRelated: (YoutubeVideo) -> Unit,
    onRetryRelated: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.related.isEmpty() && !state.relatedLoading && state.relatedError == null) return
    Column(modifier = modifier.padding(top = 18.dp)) {
        SectionHeader(
            title = stringResource(R.string.ui_youtube_up_next),
            actionLabel = if (state.relatedError != null && state.related.isEmpty()) {
                stringResource(R.string.ui_youtube_player_retry)
            } else {
                null
            },
            onAction = if (state.relatedError != null && state.related.isEmpty()) {
                onRetryRelated
            } else {
                null
            },
        )
        when {
            state.relatedLoading && state.related.isEmpty() -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            state.related.isEmpty() && state.relatedError != null -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ui_youtube_related_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetryRelated) {
                    Text(stringResource(R.string.ui_youtube_player_retry))
                }
            }
            else -> {
                state.related.forEach { video ->
                    YoutubeVideoRow(
                        video = video,
                        onClick = { onPlayRelated(video) },
                        modifier = Modifier.padding(horizontal = 0.dp),
                    )
                }
            }
        }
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
            PlayerChip(text = qualityLabel(state, compact = true), onClick = { open = true })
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
                icon = Icons.Rounded.Speed,
                onClick = { open = true },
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
                .size(38.dp)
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
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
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
