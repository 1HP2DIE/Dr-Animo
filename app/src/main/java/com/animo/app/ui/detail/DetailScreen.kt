package com.animo.app.ui.detail

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.animo.app.di.ServiceLocator
import com.animo.app.download.DownloadEntry
import com.animo.app.download.DownloadStatus
import com.animo.app.ui.settings.DownloadQuality
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.ui.player.PlayerScreen
import com.animo.app.ui.player.PlayerScreenViewModel
import com.animo.app.ui.player.playerViewModelFactory
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.UiState
import com.animo.app.ui.common.BadgeTone
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.PreviewData
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.common.displayTitle
import com.animo.app.ui.common.formatClock
import com.animo.app.ui.common.formatScore
import com.animo.app.ui.common.initials
import com.animo.app.ui.common.isPlayable
import com.animo.app.ui.common.pickAudio
import com.animo.app.ui.common.supportsAudio
import com.animo.app.ui.settings.SettingsPreferences
import com.animo.app.ui.theme.AnimoPalette
import com.animo.app.ui.theme.AnimoTheme
import com.animo.app.ui.theme.LocalIsDarkTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val FullSpan: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

private val HeroShape = RoundedCornerShape(18.dp)
private val ResumeCardShape = RoundedCornerShape(14.dp)
private val PrimaryButtonShape = RoundedCornerShape(12.dp)

/**
 * Top padding for the detail grid.
 *
 * The inline player above owns the top status-bar inset, so the grid drops its own while a video
 * is up. Kept as a padding *value* (not a modifier swap): swapping left the grid stuck with the
 * old inset after playback started, costing a whole status bar of dead space under the player.
 */
internal fun detailGridTopInset(playerActive: Boolean, statusBarTop: Dp): Dp =
    if (playerActive) 0.dp else statusBarTop

/**
 * One grid cell's worth of state, resolved before the grid is built.
 *
 * The map lookups happen once per (episode list, progress) pair instead of once per cell per
 * recomposition, so scrolling a 1,000-episode season stays a pure draw of already-computed values.
 */
private data class EpisodeCell(
    val episode: Episode,
    val progress: EpisodeProgress?,
    val isCurrent: Boolean,
)

@Composable
fun DetailScreen(
    animeId: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDownloads: () -> Unit = {},
    /** A genre chip is a search: Browse opens with that genre already applied. */
    onOpenGenre: (String) -> Unit = {},
    /** Start this episode as soon as the page opens (resume from Home/Library). */
    autoplayEpisodeId: Long? = null,
    autoplayAudio: AudioTrack? = null,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current.applicationContext
    // The preference only seeds the audio chips; it is read here (not in the ViewModel) so the
    // ViewModel keeps its Context-free constructor.
    val preferences = remember(context) { SettingsPreferences(context) }
    val factory = remember(container, animeId, preferences) {
        detailViewModelFactory(
            animeId = animeId,
            repository = container.animeRepository,
            defaultAudio = preferences.defaultAudio,
        )
    }
    val viewModel: DetailViewModel = viewModel(factory = factory)
    val autoFullscreen by preferences.autoFullscreen.collectAsStateWithLifecycle(initialValue = false)

    // What the page is playing: (episode id, audio name). Saveable, so a rotation or process death
    // brings the video back instead of dropping the viewer onto the bare page.
    // The SUB/DUB choice belongs to this screen, not to the grid below it: the inline player lives
    // here, and it is the player that knows when an episode only has one of the two tracks.
    var pickedAudio by rememberSaveable(animeId) { mutableStateOf<AudioTrack?>(null) }
    // A chip tap while the video is already up has to change what is on screen — the player is the
    // only thing that can do that, so the page keeps a handle on it.
    var inlinePlayer by remember { mutableStateOf<PlayerScreenViewModel?>(null) }
    val pickAudio: (AudioTrack) -> Unit = { audio ->
        val player = inlinePlayer
        if (player == null) {
            // Nothing is playing: this sets the track the next tap will start with.
            pickedAudio = audio
        } else if (player.selectAudio(audio)) {
            pickedAudio = audio
        } else {
            // That track is not in this episode: stay on the one that is actually playing.
            pickedAudio = player.playingAudio() ?: pickedAudio
        }
    }
    var playing by rememberSaveable { mutableStateOf<Pair<Long, String>?>(null) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var autoplayConsumed by rememberSaveable { mutableStateOf(false) }

    val play: (Episode, AudioTrack) -> Unit = { episode, audio ->
        playing = episode.id to audio.name
        fullscreen = autoFullscreen
    }
    LaunchedEffect(autoplayEpisodeId, autoFullscreen) {
        if (autoplayConsumed || autoplayEpisodeId == null) return@LaunchedEffect
        autoplayConsumed = true
        playing = autoplayEpisodeId to (autoplayAudio ?: AudioTrack.SUB).name
        fullscreen = autoFullscreen
    }
    val closePlayer: () -> Unit = {
        playing = null
        fullscreen = false
    }

    Column(
        Modifier
            .then(modifier)
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // First child in both modes, so switching to full screen only changes its size: the same
        // ExoPlayer keeps playing instead of being rebuilt and re-buffered.
        //
        // The height is animated open: the page used to jump down by a whole video the instant play
        // was tapped. Closing is immediate on purpose — a shrinking exit would keep the audio
        // running under a video that is on its way out.
        val playerVisible = remember { MutableTransitionState(false) }
        playerVisible.targetState = playing != null
        AnimatedVisibility(
            visibleState = playerVisible,
            enter = expandVertically(
                animationSpec = tween(280, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ) + fadeIn(tween(220)),
            exit = ExitTransition.None,
        ) {
            playing?.let { (episodeId, audioName) ->
                val audio = AudioTrack.entries.firstOrNull { it.name == audioName } ?: AudioTrack.SUB
                val playerFactory = remember(container, animeId, episodeId, audio) {
                    playerViewModelFactory(
                        animeId = animeId,
                        episodeId = episodeId,
                        audio = audio,
                        animeRepository = container.animeRepository,
                        streamRepository = container.streamRepository,
                    )
                }
                val playerViewModel: PlayerScreenViewModel = viewModel(
                    key = "player-$animeId-$episodeId-$audioName",
                    factory = playerFactory,
                )
                // Hand the live player to this screen: a SUB/DUB tap has to switch what is already
                // playing, and only the player can do that.
                DisposableEffect(playerViewModel) {
                    inlinePlayer = playerViewModel
                    onDispose { if (inlinePlayer === playerViewModel) inlinePlayer = null }
                }
                PlayerScreen(
                    viewModel = playerViewModel,
                    // Full screen: back leaves full screen, or closes the player when the viewer
                    // chose to always watch full screen. Inline: the close button.
                    onBack = {
                        if (fullscreen && !autoFullscreen) fullscreen = false else closePlayer()
                    },
                    fullscreen = fullscreen,
                    onToggleFullscreen = { fullscreen = !fullscreen },
                    // Asleep: the video is already stopped; closing the inline player drops the
                    // last thing holding the screen awake.
                    onSleepTimerEnded = closePlayer,
                    onAudioChanged = { audio -> pickedAudio = audio },
                    modifier = if (fullscreen) {
                        Modifier.fillMaxSize()
                    } else {
                        // Inline, the video runs edge to edge behind the status bar: padding the box
                        // down by the status-bar inset left a dead black band above the picture.
                        // The inline controls pad themselves below the bar, and the player makes the
                        // status icons light while any video is on screen.
                        Modifier
                            .background(AnimoPalette.videoBlack)
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                    },
                )
            }
        }
        // Stays composed under a full-screen video (it just gets no height), so leaving full screen
        // lands on the same scroll position.
        DetailScreen(
            viewModel = viewModel,
            onBack = onBack,
            onPlayEpisode = play,
            playerActive = playing != null,
            playingEpisodeId = playing?.first,
            onOpenDownloads = onOpenDownloads,
            onOpenGenre = onOpenGenre,
            pickedAudio = pickedAudio,
            onPickAudio = pickAudio,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun DetailScreen(
    viewModel: DetailViewModel,
    onBack: () -> Unit,
    onPlayEpisode: (Episode, AudioTrack) -> Unit,
    modifier: Modifier = Modifier,
    /** The video sits above the page: no hero, no status-bar inset, no floating back row. */
    playerActive: Boolean = false,
    playingEpisodeId: Long? = null,
    onOpenDownloads: () -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    /** Chosen SUB/DUB, owned by the screen that also owns the player. `null` = follow the default. */
    pickedAudio: AudioTrack? = null,
    onPickAudio: (AudioTrack) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Lives outside the Content model so Loading/Empty/Error still know a refresh is running.
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    Box(
        Modifier
            .then(modifier)
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        when (val current = state) {
            UiState.Loading -> LoadingState()
            UiState.Empty -> EmptyState(
                title = stringResource(R.string.ui_detail_no_episodes_title),
                body = stringResource(R.string.ui_detail_not_found),
                icon = Icons.Rounded.SearchOff,
            )
            is UiState.Error -> ErrorState(
                message = current.message,
                onRetry = viewModel::refreshEpisodes,
                retrying = refreshing,
                secondaryLabel = stringResource(R.string.ui_action_back),
                onSecondary = onBack,
            )
            is UiState.Content -> DetailContent(
                model = current.data,
                onRefreshEpisodes = viewModel::refreshEpisodes,
                onBack = onBack,
                onPlayEpisode = onPlayEpisode,
                playerActive = playerActive,
                playingEpisodeId = playingEpisodeId,
                onOpenDownloads = onOpenDownloads,
                onOpenGenre = onOpenGenre,
                pickedAudio = pickedAudio,
                onPickAudio = onPickAudio,
            )
        }

        if (state !is UiState.Content) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.ui_action_back),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun DetailContent(
    model: DetailUiModel,
    onRefreshEpisodes: () -> Unit,
    onBack: () -> Unit,
    onPlayEpisode: (Episode, AudioTrack) -> Unit,
    playerActive: Boolean = false,
    playingEpisodeId: Long? = null,
    onOpenDownloads: () -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    pickedAudio: AudioTrack? = null,
    onPickAudio: (AudioTrack) -> Unit = {},
) {
    val anime = model.anime
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noSourceMessage = stringResource(R.string.ui_detail_no_source)
    val gridState: LazyGridState = rememberLazyGridState()

    // Two remembered flags instead of one nullable value: `rememberSaveable` can only store bundle
    // types, and a null supplier would throw on the first configuration change.
    var synopsisExpanded by rememberSaveable(anime.id) { mutableStateOf(false) }

    val collapsed by remember {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 1 || gridState.firstVisibleItemScrollOffset > 180
        }
    }
    val titleAlpha by animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "detail-title-alpha",
    )

    // ---- downloads ----
    val context = LocalContext.current
    val downloadEntries by ServiceLocator.downloads.entries.collectAsStateWithLifecycle()
    val downloadsById = remember(downloadEntries) { downloadEntries.associateBy { it.id } }
    val settings = remember(context) { SettingsPreferences(context.applicationContext) }
    val defaultDownloadQuality by settings.downloadQuality.collectAsStateWithLifecycle(initialValue = DownloadQuality.HD)
    var downloadEpisode by remember { mutableStateOf<Episode?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* the download runs either way; the permission only makes its progress visible */ }

    val sortedEpisodes = remember(model.episodes) { model.episodes.sortedBy { it.number } }

    // A finished refresh has to say so even when the episode list stayed the same — otherwise the
    // button looks like it did nothing. Errors are already spelled out under the episodes header.
    LaunchedEffect(model.refreshFinished) {
        if (model.refreshFinished == 0 || model.isRefreshingEpisodes || model.episodesError != null) {
            return@LaunchedEffect
        }
        snackbarHostState.showSnackbar(
            context.getString(
                if (sortedEpisodes.isEmpty()) R.string.ui_detail_refresh_empty else R.string.ui_detail_refresh_done,
            ),
        )
    }
    val resumeEpisode = sortedEpisodes.firstOrNull { it.id == playingEpisodeId } ?: model.resume?.episode
    val headerTarget = resumeEpisode ?: sortedEpisodes.firstOrNull()
    // Availability is a fact about one episode, not about the series: a show can ship a dub for its
    // first five episodes and nothing after, and the chips have to say so instead of offering a
    // track the current episode cannot start.
    val focusEpisode = resumeEpisode ?: sortedEpisodes.firstOrNull()
    val canSub = focusEpisode?.supportsAudio(AudioTrack.SUB) ?: model.hasSub
    val canDub = focusEpisode?.supportsAudio(AudioTrack.DUB) ?: model.hasDub

    // The persisted default is only the *initial* choice: once the viewer taps a chip — or the
    // player reports what it is actually playing — that wins. Always clamped to a track this
    // episode has, so a page whose focus moved to an older episode cannot show a dead chip.
    val selectedAudio = (pickedAudio ?: model.initialAudio).let { preferred ->
        when {
            focusEpisode == null || focusEpisode.supportsAudio(preferred) -> preferred
            canSub -> AudioTrack.SUB
            canDub -> AudioTrack.DUB
            else -> preferred
        }
    }

    // Derived once per emission, never per cell: the grid only reads these values.
    val episodeCells = remember(sortedEpisodes, model.progress, resumeEpisode) {
        sortedEpisodes.map { episode ->
            EpisodeCell(
                episode = episode,
                progress = model.progress[episode.id],
                isCurrent = episode.id == resumeEpisode?.id,
            )
        }
    }

    // Single stable handler for every episode cell — one allocation for the whole grid.
    val onEpisodeTap: (Episode) -> Unit = remember(
        selectedAudio,
        onPlayEpisode,
        scope,
        snackbarHostState,
        noSourceMessage,
    ) {
        { episode ->
            if (episode.isPlayable()) {
                onPlayEpisode(episode, episode.pickAudio(selectedAudio))
            } else {
                scope.launch { snackbarHostState.showSnackbar(noSourceMessage) }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        val gridTopInset = detailGridTopInset(
            playerActive = playerActive,
            statusBarTop = WindowInsets.statusBars.asPaddingValues(LocalDensity.current).calculateTopPadding(),
        )
        LazyVerticalGrid(
            // 160dp, not 104dp: the tile now carries a big number, a real title and up to three
            // audio badges, and three of those on a 393dp phone was the cramped grid this replaced.
            // Two columns on a phone, more on a tablet.
            columns = GridCells.Adaptive(minSize = 160.dp),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = gridTopInset)
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!playerActive) {
                item(key = "hero", span = FullSpan, contentType = "hero") {
                    DetailHero(anime = anime)
                }
            } else {
                item(key = "now-playing-title", span = FullSpan, contentType = "title") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = anime.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        com.animo.app.ui.common.FavoriteButton(animeId = anime.id)
                    }
                }
            }

            item(key = "meta", span = FullSpan, contentType = "meta") {
                MetaSection(
                    model = model,
                    canSub = canSub,
                    canDub = canDub,
                    selectedAudio = selectedAudio,
                    onSelectAudio = onPickAudio,
                    onPlayEpisode = onEpisodeTap,
                    onOpenGenre = onOpenGenre,
                )
            }

            if (anime.description.isNotBlank()) {
                item(key = "synopsis", span = FullSpan, contentType = "synopsis") {
                    SynopsisSection(
                        description = anime.description,
                        expanded = synopsisExpanded,
                        onToggle = { synopsisExpanded = !synopsisExpanded },
                    )
                }
            }

            model.resume?.let { resume ->
                item(key = "resume", span = FullSpan, contentType = "resume") {
                    ContinueWatchingSection(
                        episode = resume.episode,
                        progress = model.progress[resume.episode.id],
                        positionMs = resume.positionMs,
                        onClick = { onEpisodeTap(resume.episode) },
                    )
                }
            }

            item(key = "episodes-header", span = FullSpan, contentType = "header") {
                EpisodesHeader(
                    episodeCount = sortedEpisodes.size,
                    target = headerTarget,
                    isResume = resumeEpisode != null,
                    refreshing = model.isRefreshingEpisodes,
                    error = model.episodesError,
                    onPlayTarget = onEpisodeTap,
                    onRefresh = onRefreshEpisodes,
                )
            }

            if (episodeCells.isEmpty()) {
                item(key = "episodes-empty", span = FullSpan, contentType = "empty") {
                    EmptyState(
                        title = stringResource(R.string.ui_detail_no_episodes_title),
                        body = stringResource(R.string.ui_detail_no_episodes_body),
                        icon = Icons.Rounded.SearchOff,
                        actionLabel = stringResource(R.string.ui_detail_no_episodes_action),
                        onAction = onRefreshEpisodes,
                        actionBusy = model.isRefreshingEpisodes,
                        actionBusyLabel = stringResource(R.string.ui_detail_checking),
                    )
                }
            } else {
                items(
                    items = episodeCells,
                    key = { cell -> cell.episode.id },
                    contentType = { "episode" },
                ) { cell ->
                    val onClick = remember(cell.episode, onEpisodeTap) { { onEpisodeTap(cell.episode) } }
                    val audio = cell.episode.pickAudio(selectedAudio)
                    // The picked audio's download first; otherwise any language of this episode.
                    val entry = downloadsById[DownloadEntry.idOf(cell.episode.id, audio.name)]
                        ?: downloadEntries.firstOrNull { it.episodeId == cell.episode.id }
                    EpisodeTile(
                        modifier = Modifier.animateItem(),
                        episode = cell.episode,
                        progress = cell.progress,
                        isCurrent = cell.isCurrent,
                        showHindi = anime.isHindi,
                        // Which track this row will really start with, after any fallback.
                        playingAudio = audio,
                        onClick = onClick,
                        download = entry,
                        onDownload = {
                            // Always the sheet: a finished SUB still leaves DUB, Hindi… to download.
                            downloadEpisode = cell.episode
                        },
                    )
                }
            }
        }

        if (!playerActive) {
            DetailTopBar(
                title = anime.title,
                titleAlpha = titleAlpha,
                collapsed = collapsed,
                animeId = anime.id,
                refreshing = model.isRefreshingEpisodes,
                onBack = onBack,
                onOpenDownloads = onOpenDownloads,
            )
        }

        downloadEpisode?.let { episode ->
            val startedMessage = stringResource(R.string.ui_download_started, episode.number)
            DownloadOptionsSheet(
                animeId = anime.id,
                episode = episode,
                preferredAudio = episode.pickAudio(selectedAudio),
                defaultQuality = defaultDownloadQuality,
                downloadedKeys = downloadEntries
                    .filter { it.episodeId == episode.id && it.status != DownloadStatus.FAILED }
                    .map { it.id.substringAfter(':') }
                    .toSet(),
                onDownload = { requests ->
                    downloadEpisode = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    scope.launch {
                        requests.forEach { ServiceLocator.downloads.enqueue(anime, episode, it) }
                        snackbarHostState.showSnackbar(startedMessage)
                    }
                },
                onDismiss = { downloadEpisode = null },
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }
}

/**
 * Floating header over the detail grid: back, action icons, and the title that fades in once the
 * hero has scrolled away.
 *
 * Over the artwork the icons wear [AnimoPalette.onPoster] (the hero scrim is dark in both themes),
 * then cross over to the theme's `onSurface` once the solid bar appears behind them — using
 * `onSurface` over the poster made the buttons near-black on a dark hero in light mode.
 */
@Composable
private fun DetailTopBar(
    title: String,
    titleAlpha: Float,
    collapsed: Boolean,
    animeId: Int,
    refreshing: Boolean,
    onBack: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val iconTint by animateColorAsState(
        targetValue = if (collapsed) colors.onSurface else AnimoPalette.onPoster,
        animationSpec = tween(180),
        label = "detail-topbar-icon",
    )
    val barColor by animateColorAsState(
        targetValue = colors.background.copy(alpha = if (collapsed) 0.97f else 0f),
        animationSpec = tween(180),
        label = "detail-topbar-bg",
    )
    val refreshLabel = stringResource(R.string.ui_action_refresh)
    Column(
        Modifier
            .fillMaxWidth()
            .background(barColor)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.ui_action_back),
                    tint = iconTint,
                )
            }
            Text(
                text = title,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = titleAlpha }
                    .padding(end = 8.dp),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            com.animo.app.ui.common.FavoriteButton(animeId = animeId, tint = iconTint)
            IconButton(onClick = onOpenDownloads) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = stringResource(R.string.ui_downloads_title),
                    tint = iconTint,
                )
            }
            if (refreshing) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .size(16.dp)
                        .semantics { contentDescription = refreshLabel },
                    strokeWidth = 2.dp,
                    color = colors.primary,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.outlineVariant.copy(alpha = titleAlpha)),
        )
    }
}

/**
 * "Episodes / N episodes" plus the two things the section can do: jump straight back into the series
 * and re-fetch the list.
 *
 * `SectionHeader` carries exactly one action, so the resume button sits beside it instead of inside
 * it — the header keeps its own tick/title hierarchy and the buttons stay a single tap target each.
 */
@Composable
private fun EpisodesHeader(
    episodeCount: Int,
    target: Episode?,
    isResume: Boolean,
    refreshing: Boolean,
    error: String?,
    onPlayTarget: (Episode) -> Unit,
    onRefresh: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val refreshLabel = stringResource(R.string.ui_action_refresh)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SectionHeader(
                title = stringResource(R.string.ui_detail_episodes),
                subtitle = if (episodeCount == 0) {
                    null
                } else {
                    stringResource(R.string.label_episodes_count, episodeCount)
                },
                modifier = Modifier.weight(1f),
            )
            if (target != null) {
                FilledTonalButton(
                    onClick = { onPlayTarget(target) },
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
                        text = if (isResume) {
                            stringResource(R.string.ui_detail_resume, target.number)
                        } else {
                            stringResource(R.string.ui_detail_episodes_play, target.number)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
            IconButton(onClick = onRefresh, enabled = !refreshing) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .semantics { contentDescription = refreshLabel },
                        strokeWidth = 2.dp,
                        color = colors.primary,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = refreshLabel,
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
        if (error != null) {
            Text(
                text = stringResource(R.string.ui_detail_episodes_failed, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/**
 * Continue-watching card: a real play affordance, the episode name, how far in the viewer is and a
 * 4 dp progress track, all on one tap target.
 */
@Composable
private fun ContinueWatchingSection(
    episode: Episode,
    progress: EpisodeProgress?,
    positionMs: Long,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fraction = (progress?.fraction ?: 0f).coerceIn(0f, 1f)
    val percent = (fraction * 100f).roundToInt()
    val state = stringResource(R.string.ui_card_progress_state_episode, episode.number, percent)
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionHeader(title = stringResource(R.string.ui_home_continue))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ResumeCardShape)
                .background(colors.surfaceContainer)
                .border(1.dp, colors.primary.copy(alpha = 0.35f), ResumeCardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { stateDescription = state }
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = colors.onPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (episode.title.isNotBlank()) {
                    Text(
                        text = episode.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = stringResource(
                        R.string.ui_detail_resume_meta,
                        episode.number,
                        formatClock(positionMs),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.12f)),
                ) {
                    if (fraction > 0f) {
                        Box(
                            Modifier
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

/**
 * Compact episode cell: number, title (only when it says something the number does not), audio
 * badges, and how far the viewer got.
 *
 * Deliberately not a fixed-height tile: the old 96 dp cell reserved a weighted spacer between the
 * badges and the progress line, which read as a hole at the bottom of every episode. Here the
 * content defines the height and the progress line is the last 2 dp of the card.
 *
 * The DUB badge is rendered **only** when `episode.dubUrl != null` — `is_dub` on the parent anime is
 * an episode *count* and is absent on 73.7% of rows, so it can never be used to infer this. HINDI is
 * a title-level fact (the negative id space), which is why it is passed in rather than derived.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeTile(
    episode: Episode,
    progress: EpisodeProgress?,
    isCurrent: Boolean,
    showHindi: Boolean,
    onClick: () -> Unit,
    /** The track this row plays. The other badge stays muted so the list shows the choice. */
    playingAudio: AudioTrack = AudioTrack.SUB,
    modifier: Modifier = Modifier,
    download: DownloadEntry? = null,
    onDownload: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val playable = episode.isPlayable()
    val shape = MaterialTheme.shapes.medium
    val fraction = progress?.fraction
    val watched = progress?.isWatched == true
    val title = episode.displayTitle()
    val hasBadges = !episode.subUrl.isNullOrBlank() || episode.dubUrl != null || showHindi
    val stateText = when {
        watched -> stringResource(R.string.ui_detail_episodes_state_watched, episode.number)
        fraction != null -> stringResource(
            R.string.ui_detail_episodes_state_progress,
            episode.number,
            (fraction * 100f).roundToInt(),
        )
        else -> stringResource(R.string.ui_detail_episodes_state_unplayed, episode.number)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isCurrent) colors.primary.copy(alpha = 0.10f) else colors.surfaceContainer)
            .border(
                width = 1.dp,
                color = if (isCurrent) colors.primary.copy(alpha = 0.55f) else colors.outline.copy(alpha = 0.5f),
                shape = shape,
            )
            .clickable(enabled = playable, onClick = onClick)
            .semantics { stateDescription = stateText }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = episode.number.toString(),
                // Tabular figures keep "9" and "11" the same width, so a column of numbers reads as a
                // column instead of a ragged edge.
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                color = when {
                    !playable -> colors.onSurfaceVariant.copy(alpha = 0.45f)
                    isCurrent -> colors.primary
                    else -> colors.onSurface
                },
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            if (watched) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (playable && onDownload != null) {
                EpisodeDownloadButton(
                    episodeNumber = episode.number,
                    entry = download,
                    onClick = onDownload,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }

        if (episode.title.isNotBlank()) {
            // `displayTitle()` fabricates "Episode N" for the 5+ blank/duplicate rows in the
            // catalogue; when that is all a row has, the big number above already says it.
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (playable) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.55f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (hasBadges) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (!episode.subUrl.isNullOrBlank()) {
                    DetailBadge(
                        text = stringResource(R.string.label_sub),
                        tone = if (playingAudio == AudioTrack.SUB) BadgeTone.Accent else BadgeTone.Muted,
                    )
                }
                if (episode.dubUrl != null) {
                    DetailBadge(
                        text = stringResource(R.string.label_dub),
                        tone = if (playingAudio == AudioTrack.DUB) BadgeTone.Accent else BadgeTone.Muted,
                    )
                }
                if (showHindi) {
                    DetailBadge(text = stringResource(R.string.ui_detail_episodes_hindi), tone = BadgeTone.Amber)
                }
            }
        }

        // Always 3 dp tall so every cell in a row has the same height whether or not it was started.
        Box(
            Modifier
                .fillMaxWidth()
                .height(3.dp),
        ) {
            if (!watched) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.10f)),
                ) {
                    val safe = (fraction ?: 0f).coerceIn(0f, 1f)
                    if (safe > 0f) {
                        Box(
                            Modifier
                                .fillMaxWidth(safe)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                        )
                    }
                }
            }
        }
    }
}

/** Compact detail-page badge: one step larger than the shared PillBadge so tile and meta labels stay legible. */
@Composable
private fun DetailBadge(
    text: String,
    tone: BadgeTone,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 7.dp, vertical = 2.dp),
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
        modifier = box.padding(contentPadding),
        style = MaterialTheme.typography.labelMedium,
        color = content,
        maxLines = 1,
    )
}

@Composable
private fun DetailHero(anime: Anime) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(252.dp)
            .clip(HeroShape)
            .background(AnimoPalette.posterPlaceholder),
    ) {
        val art = anime.background.ifBlank { anime.poster }
        if (art.isNotBlank()) {
            AsyncImage(
                model = art,
                contentDescription = stringResource(R.string.ui_content_desc_backdrop, anime.title),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Box(Modifier.matchParentSize().background(AnimoPalette.backdropScrim))

        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .width(96.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (LocalIsDarkTheme.current) {
                            AnimoPalette.posterPlaceholder
                        } else {
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.surfaceContainerHigh,
                                    MaterialTheme.colorScheme.surfaceContainerHighest,
                                ),
                            )
                        },
                    )
                    // Artwork is dark in both themes, so its edge has to be light in both too.
                    .border(
                        1.dp,
                        AnimoPalette.onPoster.copy(alpha = 0.14f),
                        RoundedCornerShape(12.dp),
                    ),
            ) {
                Text(
                    text = anime.initials(),
                    modifier = Modifier.align(Alignment.Center),
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (LocalIsDarkTheme.current) {
                        AnimoPalette.onPosterSecondary.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    },
                )
                if (anime.poster.isNotBlank()) {
                    AsyncImage(
                        model = anime.poster,
                        contentDescription = stringResource(R.string.ui_content_desc_poster, anime.title),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = anime.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = AnimoPalette.onPoster,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (anime.native.isNotBlank()) {
                    Text(
                        text = anime.native,
                        style = MaterialTheme.typography.bodySmall,
                        color = AnimoPalette.onPosterSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (anime.alternative.isNotBlank()) {
                    Text(
                        text = anime.alternative,
                        style = MaterialTheme.typography.bodySmall,
                        color = AnimoPalette.onPosterSecondary.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetaSection(
    model: DetailUiModel,
    canSub: Boolean,
    canDub: Boolean,
    selectedAudio: AudioTrack,
    onSelectAudio: (AudioTrack) -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    onOpenGenre: (String) -> Unit = {},
) {
    val anime = model.anime
    val episodesLabel = stringResource(R.string.label_episodes_count, model.episodes.size)
    val metaChips = buildList {
        formatScore(anime.score)?.let { add("★ $it" to BadgeTone.Amber) }
        anime.year?.let { add(it.toString() to BadgeTone.Muted) }
        anime.type.takeIf { it.isNotBlank() }?.let { add(it to BadgeTone.Muted) }
        anime.status.takeIf { it.isNotBlank() }?.let { add(it to BadgeTone.Muted) }
        anime.rating
            .takeIf { it.isNotBlank() && !it.equals("None", true) && !it.equals("N/A", true) }
            ?.let { add(it to BadgeTone.Outlined) }
        if (model.episodes.isNotEmpty()) add(episodesLabel to BadgeTone.Accent)
    }
    val genres = remember(anime.genres) { anime.genres.distinct() }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (metaChips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                metaChips.forEach { (label, tone) ->
                    DetailBadge(
                        text = label,
                        tone = tone,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (genres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                genres.forEach { genre ->
                    GenreChip(label = genre, onClick = { onOpenGenre(genre) })
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val resume = model.resume
            val first = model.firstEpisode
            val playLabel = if (resume != null) {
                stringResource(R.string.ui_detail_resume, resume.episode.number)
            } else {
                stringResource(R.string.ui_detail_play)
            }
            Button(
                onClick = {
                    if (resume != null) onPlayEpisode(resume.episode) else first?.let(onPlayEpisode)
                },
                enabled = resume != null || first != null,
                shape = PrimaryButtonShape,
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
                    text = playLabel,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Only what this episode can actually start: a chip that cannot be honoured is worse
            // than no chip at all.
            if (canSub || canDub) {
                AudioSwitch(
                    canSub = canSub,
                    canDub = canDub,
                    selected = selectedAudio,
                    onSelect = onSelectAudio,
                )
            }
        }
    }
}

/** Genre chip: looks like the app's other chips, acts as a button, keeps a 48 dp touch target. */
@Composable
private fun GenreChip(
    label: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SuggestionChip(
        onClick = onClick,
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        },
        shape = RoundedCornerShape(50),
        colors = SuggestionChipDefaults.suggestionChipColors(
            containerColor = Color.Transparent,
            labelColor = colors.onSurfaceVariant,
        ),
        border = BorderStroke(1.dp, colors.outline),
    )
}

/** SUB / DUB segmented control: one 48 dp-tall pill, selected track filled with the accent tint. */
@Composable
private fun AudioSwitch(
    canSub: Boolean,
    canDub: Boolean,
    selected: AudioTrack,
    onSelect: (AudioTrack) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)
    Row(
        modifier = Modifier
            .height(48.dp)
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outline, shape)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (canSub) {
            AudioSegment(
                label = stringResource(R.string.label_sub),
                selected = selected == AudioTrack.SUB,
                onClick = { onSelect(AudioTrack.SUB) },
            )
        }
        if (canDub) {
            AudioSegment(
                label = stringResource(R.string.label_dub),
                selected = selected == AudioTrack.DUB,
                onClick = { onSelect(AudioTrack.DUB) },
            )
        }
    }
}

@Composable
private fun AudioSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(50))
            .background(if (selected) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun SynopsisSection(
    description: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val canExpand = description.length > 220
    Column(Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.ui_detail_synopsis))
        Spacer(Modifier.height(6.dp))
        Text(
            text = description,
            modifier = Modifier.animateContentSize(
                animationSpec = tween(durationMillis = 200),
                alignment = Alignment.TopStart,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (canExpand) {
            TextButton(
                onClick = onToggle,
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
                modifier = Modifier.padding(top = 2.dp),
            ) {
                Text(
                    text = stringResource(
                        if (expanded) R.string.ui_detail_read_less else R.string.ui_detail_read_more,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

/**
 * Preview only — every value is a literal, so it composes without a container, a ViewModel or Room.
 */
@Preview(name = "EpisodeTile", showBackground = true, backgroundColor = 0xFF0D1113, widthDp = 240)
@Composable
private fun EpisodeTilePreview() {
    AnimoTheme {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EpisodeTile(
                episode = PreviewData.episode,
                progress = EpisodeProgress(positionMs = 320_000L, durationMs = 1_440_000L),
                isCurrent = true,
                showHindi = false,
                onClick = {},
            )
            EpisodeTile(
                episode = PreviewData.episode.copy(id = 7L, number = 13, title = ""),
                progress = EpisodeProgress(positionMs = 1_410_000L, durationMs = 1_440_000L),
                isCurrent = false,
                showHindi = false,
                onClick = {},
            )
            EpisodeTile(
                episode = PreviewData.episode.copy(id = 8L, number = 1042, subUrl = null, dubUrl = "dub"),
                progress = null,
                isCurrent = false,
                showHindi = true,
                onClick = {},
            )
        }
    }
}
