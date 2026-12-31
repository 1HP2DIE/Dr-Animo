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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.animo.app.domain.model.Providers
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.UiState
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.formatClock
import com.animo.app.ui.common.formatScore
import com.animo.app.ui.common.isPlayable
import com.animo.app.ui.common.pickAudio
import com.animo.app.ui.common.supportsAudio
import com.animo.app.ui.settings.SettingsPreferences
import com.animo.app.ui.theme.AnimoPalette
import java.util.Locale
import kotlinx.coroutines.launch

private val HeroHeight = 300.dp
private val TopBarHeight = 57.dp
private val ChipShape = RoundedCornerShape(50)
private val PrimaryButtonShape = RoundedCornerShape(14.dp)

/** Side inset for everything but the full-bleed hero. */
private val PageInset = Modifier.padding(horizontal = 16.dp)

/**
 * Top padding for the detail list.
 *
 * The inline player above owns the top status-bar inset, so the list drops its own while a video
 * is up. Kept as a padding *value* (not a modifier swap): swapping left the list stuck with the
 * old inset after playback started, costing a whole status bar of dead space under the player.
 */
internal fun detailGridTopInset(playerActive: Boolean, statusBarTop: Dp): Dp =
    if (playerActive) 0.dp else statusBarTop

/**
 * One episode row's worth of state, resolved before the list is built.
 *
 * The map lookups happen once per (episode list, progress) pair instead of once per row per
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
    // The SUB/DUB choice belongs to this screen, not to the page below it: the inline player lives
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
                        // The player starts below the status bar: the strip above it is the page's own
                        // status bar area (theme background, theme-coloured icons), never a black band.
                        // Inside the 16:9 box the top row carries back + title, so no space is wasted.
                        Modifier
                            .background(MaterialTheme.colorScheme.background)
                            .statusBarsPadding()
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
            coveredByPlayer = fullscreen && playing != null,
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
    /** A full-screen video hides the page, so Back belongs to the player, not to selection mode. */
    coveredByPlayer: Boolean = false,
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
                coveredByPlayer = coveredByPlayer,
                onSetWatched = viewModel::setWatched,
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
    coveredByPlayer: Boolean = false,
    onSetWatched: (List<Long>, Boolean) -> Unit = { _, _ -> },
) {
    val anime = model.anime
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val noSourceMessage = stringResource(R.string.ui_detail_no_source)
    val listState: LazyListState = rememberLazyListState()

    // Two remembered flags instead of one nullable value: `rememberSaveable` can only store bundle
    // types, and a null supplier would throw on the first configuration change.
    var synopsisExpanded by rememberSaveable(anime.id) { mutableStateOf(false) }

    val collapsed by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 180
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
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* denied save to the Downloads folder reports a readable error on the row */ }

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
    // ---- seasons ----
    // Multi-season rows arrive as one flat list whose titles carry the markers (`S2 · Ep 5`); the
    // grid below works on one season at a time.
    val seasons = remember(sortedEpisodes) { episodeSeasons(sortedEpisodes) }
    val hasSeasons = seasons.size > 1
    var pickedSeason by rememberSaveable(anime.id) { mutableStateOf<Int?>(null) }
    // `null` follows the resume / playing episode's season; a tapped chip stays until playback moves on.
    val activeSeason = pickedSeason?.takeIf { it in seasons }
        ?: resumeEpisode?.takeIf { hasSeasons }?.let(::episodeSeason)?.takeIf { it in seasons }
        ?: seasons.firstOrNull() ?: 1
    val seasonList = remember(sortedEpisodes, activeSeason, seasons.size) {
        seasonEpisodes(sortedEpisodes, activeSeason, seasons.size)
    }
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

    // Derived once per emission, never per row: the list only reads these values.
    val episodeCells = remember(seasonList, model.progress, resumeEpisode) {
        seasonList.map { episode ->
            EpisodeCell(
                episode = episode,
                progress = model.progress[episode.id],
                isCurrent = episode.id == resumeEpisode?.id,
            )
        }
    }

    // ---- ranges, sort and jump ----
    val ranges = remember(seasonList) { episodeRanges(seasonList) }
    val ranged = ranges.size > 1
    var newestFirst by rememberSaveable(anime.id) { mutableStateOf(false) }
    // `null` follows the resume / playing episode; a tapped range stays until playback moves on.
    var pickedRange by rememberSaveable(anime.id) { mutableStateOf<Int?>(null) }
    var followedPlayingId by rememberSaveable(anime.id) { mutableStateOf(playingEpisodeId) }
    LaunchedEffect(playingEpisodeId) {
        if (playingEpisodeId == followedPlayingId) return@LaunchedEffect
        followedPlayingId = playingEpisodeId
        if (playingEpisodeId != null) {
            pickedRange = null
            // Playback moved to another season: let the grid follow it instead of fighting the chip.
            val played = sortedEpisodes.firstOrNull { it.id == playingEpisodeId }
            if (played != null && pickedSeason != null && episodeSeason(played) != pickedSeason) {
                pickedSeason = null
            }
        }
    }
    val focusIndex = remember(seasonList, resumeEpisode) {
        seasonList.indexOfFirst { it.id == resumeEpisode?.id }
    }
    val currentRange = (
        pickedRange
            ?: if (focusIndex >= 0) focusIndex / EPISODE_RANGE_SIZE else if (newestFirst) ranges.lastIndex else 0
        ).coerceIn(0, ranges.lastIndex.coerceAtLeast(0))
    val visibleCells = remember(episodeCells, ranges, currentRange, newestFirst) {
        val range = ranges.getOrNull(currentRange)
        val slice = if (range == null) emptyList() else episodeCells.subList(range.start, range.end)
        if (newestFirst) slice.asReversed() else slice
    }
    /** Row (within the visible range) a jump still has to scroll to. */
    var pendingJump by remember { mutableStateOf<Int?>(null) }

    // ---- selection ----
    // `null` = not selecting.
    var selection by rememberSaveable(anime.id) { mutableStateOf<LongArray?>(null) }
    val selecting = selection != null
    val selectedIds = remember(selection) { selection?.toHashSet() ?: emptySet<Long>() }
    var actionsEpisodeId by remember { mutableStateOf<Long?>(null) }
    BackHandler(enabled = selecting && !coveredByPlayer) { selection = null }

    /** Episodes that already have a download, finished or on its way. */
    val takenIds = remember(downloadEntries) {
        downloadEntries.filter { it.status != DownloadStatus.FAILED }.mapTo(HashSet()) { it.episodeId }
    }
    val selectedEpisodes = remember(seasonList, selectedIds) {
        seasonList.filter { it.id in selectedIds }
    }
    val selectedDownloads = remember(selectedEpisodes, takenIds) {
        selectedEpisodes.filter { it.isPlayable() && it.id !in takenIds }
    }
    // Marking moves the resume point, which must not pull the list to another range.
    val mark: (List<Episode>, Boolean) -> Unit = { episodes, watched ->
        pickedRange = currentRange
        onSetWatched(episodes.map { it.id }, watched)
    }
    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Android 7-9 needs WRITE_EXTERNAL_STORAGE to save into the public Downloads folder; a
        // picked folder (Settings) needs no permission at all.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    val queueMany: (List<Episode>) -> Unit = { episodes ->
        requestNotifications()
        ServiceLocator.downloads.enqueueMany(anime, episodes, selectedAudio, defaultDownloadQuality.targetHeight)
        val message = context.resources.getQuantityString(R.plurals.ui_detail_queued, episodes.size, episodes.size)
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    // Single stable handler for every episode row — one allocation for the whole list.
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

    val hasSynopsis = anime.description.isNotBlank()
    val hasGenres = anime.genres.isNotEmpty()
    val hasControls = episodeCells.isNotEmpty() && (!selecting || ranged)
    val showSeasons = hasSeasons && !selecting
    // Items above the first episode row, for jumping to one.
    val leadingItems = if (selecting) {
        if (hasControls) 1 else 0
    } else {
        listOf(!playerActive, true, hasSynopsis, hasGenres, true, showSeasons, hasControls).count { it }
    }
    // The floating top bar covers the top of the list, so a jump stops below it.
    val jumpOffset = if (playerActive || selecting) 0 else with(LocalDensity.current) { TopBarHeight.roundToPx() }
    LaunchedEffect(pendingJump) {
        val row = pendingJump ?: return@LaunchedEffect
        listState.scrollToItem(leadingItems + row, -jumpOffset)
        pendingJump = null
    }
    // While the inline player runs, the playing episode sits right under it, so the next one is
    // in reach without scrolling. Keyed on playback only: the viewer's own scrolling is left alone.
    LaunchedEffect(playerActive, playingEpisodeId, seasonList) {
        if (!playerActive || selecting || seasonList.size <= EPISODE_FOLLOW_THRESHOLD) return@LaunchedEffect
        val playing = seasonList.firstOrNull { it.id == playingEpisodeId } ?: return@LaunchedEffect
        val jump = findEpisodeJump(seasonList, playing.number, newestFirst) ?: return@LaunchedEffect
        pickedRange = jump.range
        // Newest first puts the next episode above the playing one, so keep that row visible too.
        pendingJump = if (newestFirst) (jump.row - 1).coerceAtLeast(0) else jump.row
    }

    val subLabel = audioChipLabel(anime, AudioTrack.SUB)
    val dubLabel = audioChipLabel(anime, AudioTrack.DUB)
    val episodeCount = stringResource(R.string.label_episodes_count, model.episodes.size)
    val listSummary = when {
        model.episodes.isEmpty() -> null
        !canSub && !canDub -> episodeCount
        else -> stringResource(
            R.string.ui_detail_list_summary,
            episodeCount,
            if (selectedAudio == AudioTrack.DUB) dubLabel else subLabel,
        )
    }
    /** Space between page sections; episode rows sit closer together. */
    val sectionGap = Modifier.padding(top = 10.dp)

    Box(Modifier.fillMaxSize()) {
        val gridTopInset = detailGridTopInset(
            playerActive = playerActive,
            statusBarTop = WindowInsets.statusBars.asPaddingValues(LocalDensity.current).calculateTopPadding(),
        )
        // The selection bars are siblings of the list, not overlays, so they never cover a row.
        Column(Modifier.fillMaxSize()) {
            if (selecting) {
                SelectionTopBar(
                    count = selectedIds.size,
                    onCancel = { selection = null },
                    onSelectAll = {
                        selection = (selectedIds + visibleCells.map { it.episode.id }).toLongArray()
                    },
                    modifier = if (playerActive) Modifier else Modifier.statusBarsPadding(),
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(top = if (selecting) 0.dp else gridTopInset)
                    .then(if (selecting) Modifier else Modifier.navigationBarsPadding()),
                contentPadding = PaddingValues(top = if (playerActive) 12.dp else 0.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Selecting is about the rows alone, so the page above them steps aside.
                if (!selecting) {
                    // While the inline player is up, the title, back arrow and heart live on the player's
                    // own top row — repeating them here would push the actions a row further down.
                    if (!playerActive) {
                        item(key = "hero", contentType = "hero") {
                            DetailHero(anime = anime, meta = metaLine(model))
                        }
                    }

                    item(key = "meta", contentType = "meta") {
                        MetaSection(
                            model = model,
                            showMetaLine = playerActive,
                            canSub = canSub,
                            canDub = canDub,
                            selectedAudio = selectedAudio,
                            onSelectAudio = onPickAudio,
                            onPlayEpisode = onEpisodeTap,
                            modifier = sectionGap.then(PageInset),
                        )
                    }

                    if (hasSynopsis) {
                        item(key = "synopsis", contentType = "synopsis") {
                            SynopsisSection(
                                description = anime.description,
                                expanded = synopsisExpanded,
                                onToggle = { synopsisExpanded = !synopsisExpanded },
                                modifier = sectionGap.then(PageInset),
                            )
                        }
                    }

                    if (hasGenres) {
                        item(key = "genres", contentType = "genres") {
                            GenreSection(
                                genres = anime.genres,
                                onOpenGenre = onOpenGenre,
                                modifier = sectionGap.then(PageInset),
                            )
                        }
                    }

                    item(key = "episodes-header", contentType = "header") {
                        EpisodesHeader(
                            summary = listSummary,
                            refreshing = model.isRefreshingEpisodes,
                            error = model.episodesError,
                            onRefresh = onRefreshEpisodes,
                            onSelect = if (episodeCells.isEmpty()) {
                                null
                            } else {
                                {
                                    pickedRange = currentRange
                                    selection = LongArray(0)
                                }
                            },
                            newestFirst = newestFirst,
                            onToggleSort = if (ranges.size > 1 || episodeCells.isEmpty()) {
                                null
                            } else {
                                { newestFirst = !newestFirst }
                            },
                            modifier = sectionGap.then(PageInset),
                        )
                    }
                }

                if (showSeasons) {
                    item(key = "season-chips", contentType = "seasons") {
                        SeasonChips(
                            seasons = seasons,
                            selected = activeSeason,
                            onSelect = { season ->
                                pickedSeason = season
                                pickedRange = null
                                pendingJump = null
                            },
                            modifier = sectionGap.then(PageInset),
                        )
                    }
                }

                if (hasControls) {
                    item(key = "episode-controls", contentType = "controls") {
                        EpisodeControls(
                            ranges = ranges,
                            selectedRange = currentRange,
                            newestFirst = newestFirst,
                            showJumpAndSort = !selecting,
                            onSelectRange = { pickedRange = it },
                            onToggleSort = { newestFirst = !newestFirst },
                            onJump = { number ->
                                val jump = findEpisodeJump(seasonList, number, newestFirst)
                                if (jump != null) {
                                    pickedRange = jump.range
                                    pendingJump = jump.row
                                }
                                jump != null
                            },
                        )
                    }
                }

                if (episodeCells.isEmpty()) {
                    item(key = "episodes-empty", contentType = "empty") {
                        Box(sectionGap.then(PageInset)) {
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
                    }
                } else {
                    items(
                        items = visibleCells,
                        key = { cell -> cell.episode.id },
                        contentType = { "episode" },
                    ) { cell ->
                        val id = cell.episode.id
                        val onClick = remember(cell.episode, onEpisodeTap) { { onEpisodeTap(cell.episode) } }
                        val audio = cell.episode.pickAudio(selectedAudio)
                        // The picked audio's download first; otherwise any language of this episode.
                        val entry = downloadsById[DownloadEntry.idOf(id, audio.name)]
                            ?: downloadEntries.firstOrNull { it.episodeId == id }
                        EpisodeRow(
                            modifier = Modifier.animateItem().padding(horizontal = 8.dp),
                            episode = cell.episode,
                            progress = cell.progress,
                            isCurrent = cell.isCurrent,
                            // Only said when this row will not start with the track named in the header.
                            otherAudioLabel = if (audio != selectedAudio && cell.episode.supportsAudio(audio)) {
                                if (audio == AudioTrack.DUB) dubLabel else subLabel
                            } else {
                                null
                            },
                            selected = if (selecting) id in selectedIds else null,
                            onClick = if (selecting) {
                                {
                                    selection = (if (id in selectedIds) selectedIds - id else selectedIds + id)
                                        .toLongArray()
                                }
                            } else {
                                onClick
                            },
                            onLongClick = { actionsEpisodeId = id },
                            download = entry,
                            onDownload = {
                                // Always the sheet: a finished SUB still leaves DUB, Hindi… to download.
                                downloadEpisode = cell.episode
                            },
                        )
                    }
                }
            }
            if (selecting) {
                SelectionBottomBar(
                    watchedEnabled = selectedEpisodes.isNotEmpty(),
                    downloadCount = selectedDownloads.size,
                    onMarkWatched = {
                        mark(selectedEpisodes, true)
                        selection = null
                    },
                    onDownload = {
                        queueMany(selectedDownloads)
                        selection = null
                    },
                )
            }
        }

        if (!playerActive && !selecting) {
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

        actionsEpisodeId?.let { id ->
            val index = sortedEpisodes.indexOfFirst { it.id == id }
            if (index < 0) return@let
            val episode = sortedEpisodes[index]
            val watched = model.progress[id]?.isWatched == true
            val next = nextToDownload(sortedEpisodes, index, takenIds)
            EpisodeActionsSheet(
                episode = episode,
                watched = watched,
                canDownloadNext = next.isNotEmpty(),
                onToggleWatched = { mark(listOf(episode), !watched) },
                onMarkUpTo = {
                    // Already watched ones keep their own place in the history.
                    mark(
                        sortedEpisodes.subList(0, index + 1).filter { model.progress[it.id]?.isWatched != true },
                        true,
                    )
                },
                onDownloadNext = { queueMany(next) },
                onSelect = {
                    pickedRange = currentRange
                    selection = (selectedIds + id).toLongArray()
                },
                onDismiss = { actionsEpisodeId = null },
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
                    requestNotifications()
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
 * Floating header over the detail list: back, action icons, and the title that fades in once the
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
    // Dark discs keep the icons legible over any artwork; they fade out once the solid bar is there.
    val discColor by animateColorAsState(
        targetValue = Color.Black.copy(alpha = if (collapsed) 0f else 0.55f),
        animationSpec = tween(180),
        label = "detail-topbar-disc",
    )
    val disc = Modifier
        .padding(horizontal = 2.dp)
        .background(discColor, CircleShape)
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
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = disc) {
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
            com.animo.app.ui.common.FavoriteButton(animeId = animeId, modifier = disc, tint = iconTint)
            IconButton(onClick = onOpenDownloads, modifier = disc) {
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

/** "Episodes" heading with its count and audio, Select, re-fetch, and why a fetch failed. */
@Composable
private fun EpisodesHeader(
    summary: String?,
    refreshing: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onSelect: (() -> Unit)?,
    newestFirst: Boolean,
    /** `null` when the sort toggle sits with the range controls instead. */
    onToggleSort: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val refreshLabel = stringResource(R.string.ui_action_refresh)
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.ui_detail_episodes),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                )
                if (summary != null) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (onSelect != null) {
                TextButton(onClick = onSelect) {
                    Text(
                        text = stringResource(R.string.ui_detail_select),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            if (onToggleSort != null) {
                IconButton(onClick = onToggleSort) {
                    Icon(
                        imageVector = Icons.Rounded.SwapVert,
                        contentDescription = stringResource(
                            if (newestFirst) R.string.ui_detail_sort_newest else R.string.ui_detail_sort_oldest,
                        ),
                        tint = if (newestFirst) colors.primary else colors.onSurfaceVariant,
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

/** "★ 9.03 · 2024 · TV · 28 episodes", skipping whatever the row does not know. */
@Composable
private fun metaLine(model: DetailUiModel): String {
    val anime = model.anime
    val episodes = stringResource(R.string.label_episodes_count, model.episodes.size)
    return listOfNotNull(
        formatScore(anime.score)?.let { "★ $it" },
        anime.year?.toString(),
        anime.type.takeIf { it.isNotBlank() },
        episodes.takeIf { model.episodes.isNotEmpty() },
    ).joinToString(" · ")
}

/** Full-bleed backdrop fading into the page, with the title and meta line on its lower edge. */
@Composable
private fun DetailHero(anime: Anime, meta: String) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxWidth()
            .height(HeroHeight)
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
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to colors.background.copy(alpha = 0.15f),
                        0.55f to colors.background.copy(alpha = 0.55f),
                        1f to colors.background,
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = anime.title,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface,
                )
            }
        }
    }
}

/** The primary Play/Resume button with the audio choices under it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetaSection(
    model: DetailUiModel,
    /** The hero is hidden under an inline player, so the meta line moves down here. */
    showMetaLine: Boolean,
    canSub: Boolean,
    canDub: Boolean,
    selectedAudio: AudioTrack,
    onSelectAudio: (AudioTrack) -> Unit,
    onPlayEpisode: (Episode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showMetaLine) {
            val meta = metaLine(model)
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val resume = model.resume
        val first = model.firstEpisode
        val playLabel = if (resume != null) {
            stringResource(
                R.string.ui_detail_resume_position,
                resume.episode.number,
                formatClock(resume.positionMs),
            )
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
                .fillMaxWidth()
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

        // Only what this episode can actually start: a chip that cannot be honoured is worse than
        // no chip at all.
        if (canSub || canDub) {
            FlowRow(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canSub) {
                    AudioChip(
                        label = audioChipLabel(model.anime, AudioTrack.SUB),
                        selected = selectedAudio == AudioTrack.SUB,
                        onClick = { onSelectAudio(AudioTrack.SUB) },
                    )
                }
                if (canDub) {
                    AudioChip(
                        label = audioChipLabel(model.anime, AudioTrack.DUB),
                        selected = selectedAudio == AudioTrack.DUB,
                        onClick = { onSelectAudio(AudioTrack.DUB) },
                    )
                }
            }
        }
    }
}

/**
 * Spelled-out name of a track. Only the original catalogue is known to mean "Japanese with
 * subtitles" and "English dub"; elsewhere the single stream is named by the row's own language, and
 * by plain Sub / Dub when the catalogue does not say.
 */
@Composable
private fun audioChipLabel(anime: Anime, track: AudioTrack): String {
    val original = anime.providerId.ifBlank { Providers.idFor(anime.id) } == Providers.ORIGINAL
    if (track == AudioTrack.DUB) {
        return stringResource(if (original) R.string.ui_detail_audio_english_dub else R.string.ui_detail_audio_dub)
    }
    if (original) return stringResource(R.string.ui_detail_audio_japanese_sub)
    if (anime.isHindi) return stringResource(R.string.ui_detail_audio_hindi)
    val language = anime.language
        ?.takeIf { it.isNotBlank() }
        ?.let { Locale.forLanguageTag(it).displayLanguage }
    return language ?: stringResource(R.string.ui_detail_audio_sub)
}

@Composable
private fun AudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .height(40.dp)
            .clip(ChipShape)
            .background(if (selected) colors.primary else Color.Transparent)
            .border(1.dp, if (selected) colors.primary else colors.outline, ChipShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) colors.onPrimary else colors.onSurface,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenreSection(
    genres: List<String>,
    onOpenGenre: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val distinct = remember(genres) { genres.distinct() }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        distinct.forEach { genre ->
            GenreChip(label = genre, onClick = { onOpenGenre(genre) })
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

@Composable
private fun SynopsisSection(
    description: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Measured, not guessed from the length: only offer "Read more" when lines were really cut.
    var overflowed by remember(description) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Text(
            text = description,
            modifier = Modifier.animateContentSize(
                animationSpec = tween(durationMillis = 200),
                alignment = Alignment.TopStart,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflowed = it.hasVisualOverflow },
        )
        if (overflowed || expanded) {
            TextButton(
                onClick = onToggle,
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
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
