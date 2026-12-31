package com.animo.app.ui.youtube

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.LoadingState
import com.animo.app.ui.common.SearchField
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.shell.AnimoTopBar
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeSearchFilters
import com.animo.app.youtube.YoutubeVideo

/**
 * YouTube hub: Home, Videos, Music, Subs and Love behind its own bottom bar, with Search and
 * History opening from the top bar and channel management from Subs.
 *
 * Rows open the native player — music rows open it in audio-only mode. Channels are added by
 * pasting a link / `@handle` / `UC…` id (resolved directly) or by typing a name (channel search).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YouTubeScreen(
    onOpenChannel: (YoutubeChannel) -> Unit,
    onPlay: (video: YoutubeVideo, audioOnly: Boolean) -> Unit,
    onResume: (video: YoutubeVideo, positionMs: Long) -> Unit,
    onExpandPlayer: (YoutubePlayerUiState) -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val client = remember { ServiceLocator.youtubeClient }
    val prefs = remember(context) { YoutubePreferences(context) }
    val factory = remember(client, prefs) { youtubeViewModelFactory(client, prefs) }
    val viewModel: YoutubeViewModel = viewModel(factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Above a keyboard the bar would only eat the little room the page has left.
    val keyboardOpen = WindowInsets.isImeVisible

    WithYoutubeMiniPlayer(
        onExpand = onExpandPlayer,
        modifier = modifier,
        // Full-screen History and Watch later have their own page chrome; above a keyboard the
        // bar would only eat the little room the page has left.
        bottomBar = if (
            keyboardOpen ||
            state.page == YoutubeHubPage.HISTORY ||
            state.page == YoutubeHubPage.WATCH_LATER
        ) {
            null
        } else {
            { YoutubeHubBar(selected = state.tab, onSelect = viewModel::onTabChange) }
        },
    ) { contentModifier ->
        YouTubeScreenContent(
            state = state,
            onTabChange = viewModel::onTabChange,
            onQueryChange = viewModel::onQueryChange,
            onSearch = viewModel::search,
            onPickSuggestion = viewModel::pickSuggestion,
            onFillSuggestion = viewModel::fillSuggestion,
            onRemoveRecentSearch = viewModel::removeRecentSearch,
            onClearRecentSearches = viewModel::clearRecentSearches,
            onOpenSearch = viewModel::openSearch,
            onOpenChannels = viewModel::openChannels,
            onOpenHistory = viewModel::openHistory,
            onOpenWatchLater = viewModel::openWatchLater,
            onClosePage = viewModel::closePage,
            onCategoryChange = viewModel::onCategoryChange,
            onMoodChange = viewModel::onMoodChange,
            onAddInputChange = viewModel::onAddInputChange,
            onAddChannel = viewModel::addChannel,
            onSubscribe = viewModel::subscribe,
            onUnsubscribe = viewModel::unsubscribe,
            onOpenChannel = onOpenChannel,
            onPlay = { video, audioOnly ->
                viewModel.rememberQuery()
                onPlay(video, audioOnly)
            },
            onResume = { video, positionMs ->
                viewModel.rememberQuery()
                onResume(video, positionMs)
            },
            onRemoveHistory = viewModel::removeHistory,
            onRemoveHistoryMany = viewModel::removeHistory,
            onClearHistory = viewModel::clearHistory,
            onRefreshHome = viewModel::refreshHome,
            onToggleLove = viewModel::toggleLoved,
            onToggleWatchLater = viewModel::toggleWatchLater,
            onIgnoreVideo = viewModel::ignoreVideo,
            onReportVideo = viewModel::reportVideo,
            onIgnoreChannel = viewModel::ignoreChannel,
            onUndoIgnore = viewModel::undoIgnore,
            onUndoHistory = viewModel::undoHistoryRemoval,
            onHistoryPausedChange = viewModel::setHistoryPaused,
            onClearMessage = viewModel::clearMessage,
            onSetSearchFilters = viewModel::setSearchFilters,
            onResetSearchFilters = viewModel::resetSearchFilters,
            onRemoveWatchLater = viewModel::removeWatchLater,
            onRemoveFromPlaylist = viewModel::removeFromPlaylist,
            onRenamePlaylist = viewModel::renamePlaylist,
            onDeletePlaylist = viewModel::deletePlaylist,
            onTogglePlaylist = viewModel::toggleInPlaylist,
            onCreatePlaylist = { name, video -> viewModel.createPlaylist(name, video) },
            onPlayNextInQueue = viewModel::playNextInQueue,
            onAddToQueue = viewModel::addToQueue,
            onOpenDrawer = onOpenDrawer,
            modifier = contentModifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YouTubeScreenContent(
    state: YoutubeUiState,
    onTabChange: (YoutubeTab) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onAddInputChange: (String) -> Unit,
    onAddChannel: () -> Unit,
    onSubscribe: (YoutubeChannel) -> Unit,
    onUnsubscribe: (YoutubeChannel) -> Unit,
    onOpenChannel: (YoutubeChannel) -> Unit,
    onPlay: (YoutubeVideo, Boolean) -> Unit,
    onResume: (YoutubeVideo, Long) -> Unit = { video, _ -> onPlay(video, false) },
    onPickSuggestion: (String) -> Unit = { onQueryChange(it); onSearch() },
    onFillSuggestion: (String) -> Unit = onQueryChange,
    onRemoveRecentSearch: (String) -> Unit = {},
    onClearRecentSearches: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenChannels: () -> Unit = {},
    onOpenHistory: () -> Unit = {},
    onOpenWatchLater: () -> Unit = {},
    onClosePage: () -> Unit = {},
    onCategoryChange: (YoutubeCategory) -> Unit = {},
    onMoodChange: (YoutubeMood) -> Unit = {},
    onRemoveHistory: (String) -> Unit = {},
    onRemoveHistoryMany: (Set<String>) -> Unit = {},
    onClearHistory: () -> Unit = {},
    onRefreshHome: () -> Unit = {},
    onToggleLove: (YoutubeVideo, Boolean) -> Unit = { _, _ -> },
    onToggleWatchLater: (YoutubeVideo) -> Unit = {},
    onIgnoreVideo: (YoutubeVideo) -> Unit = {},
    onReportVideo: (YoutubeVideo) -> Unit = {},
    onIgnoreChannel: (String) -> Unit = {},
    onUndoIgnore: (String) -> Unit = {},
    onUndoHistory: () -> Unit = {},
    onHistoryPausedChange: (Boolean) -> Unit = {},
    onClearMessage: () -> Unit = {},
    onSetSearchFilters: (YoutubeSearchFilters) -> Unit = {},
    onResetSearchFilters: () -> Unit = {},
    onRemoveWatchLater: (Set<String>) -> Unit = {},
    onRemoveFromPlaylist: (String, Set<String>) -> Unit = { _, _ -> },
    onRenamePlaylist: (String, String) -> Unit = { _, _ -> },
    onDeletePlaylist: (String) -> Unit = {},
    onTogglePlaylist: (String, YoutubeVideo) -> Unit = { _, _ -> },
    onCreatePlaylist: (String, YoutubeVideo) -> Unit = { _, _ -> },
    onPlayNextInQueue: (YoutubeVideo) -> Unit = {},
    onAddToQueue: (YoutubeVideo) -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // The ⋮ sheet on a hub row: the YouTube-style action list for one video. [sheetMusic] says
    // whether it is a song, which the love list remembers. Both targets are saveable so rotating
    // with a sheet open keeps it open.
    var sheetVideo by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    var sheetMusic by rememberSaveable { mutableStateOf(false) }
    // "Not interested" belongs to feed surfaces only, never to Love or the saved lists.
    var sheetShowNotInterested by rememberSaveable { mutableStateOf(true) }
    var downloadTarget by rememberSaveable(stateSaver = youtubeVideoSaver) {
        mutableStateOf<YoutubeVideo?>(null)
    }
    val lovedIds = remember(state.loved) { state.loved.map { it.video.id }.toSet() }
    val watchLaterIds = remember(state.watchLater) { state.watchLater.map { it.id }.toSet() }
    val watchedIds = remember(state.history) { state.history.map { it.video.id }.toSet() }
    val snackbarHostState = remember { SnackbarHostState() }
    // Keeps each home's scroll position while a sub-page covers it.
    val homeStates = rememberSaveableStateHolder()

    val sheetActions = YoutubeVideoActionCallbacks(
        onWatchLater = onToggleWatchLater,
        onToggleLove = onToggleLove,
        onIgnoreVideo = onIgnoreVideo,
        onReportVideo = onReportVideo,
        onIgnoreChannel = onIgnoreChannel,
        onTogglePlaylist = onTogglePlaylist,
        onCreatePlaylist = onCreatePlaylist,
        onPlayNext = onPlayNextInQueue,
        onAddToQueue = onAddToQueue,
        onRemoveHistory = { video -> onRemoveHistory(video.id) },
    )

    // Snackbar text is resolved in composition: the state carries only the string resource.
    val message = state.message
    val messageText = message?.let { msg ->
        if (msg.formatArg != null) {
            stringResource(msg.textRes, msg.formatArg)
        } else {
            stringResource(msg.textRes)
        }
    }
    val undoLabel = stringResource(R.string.ui_youtube_undo)
    LaunchedEffect(message, messageText) {
        if (message == null || messageText == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = messageText,
            actionLabel = if (message.canUndo) undoLabel else null,
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            message.undoVideoId?.let(onUndoIgnore)
            if (message.undoHistory) onUndoHistory()
        }
        onClearMessage()
    }

    // Back leaves a sub-page first, then returns to the Home tab, then leaves YouTube.
    BackHandler(enabled = state.page != YoutubeHubPage.HOME || state.tab != YoutubeTab.HOME) {
        if (state.page != YoutubeHubPage.HOME) onClosePage() else onTabChange(YoutubeTab.HOME)
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (state.page == YoutubeHubPage.HISTORY) {
            YoutubeHistoryScreen(
                history = state.history,
                onBack = onClosePage,
                onWatch = { item -> onResume(item.video, if (item.resumable) item.positionMs else 0L) },
                onRemoveMany = onRemoveHistoryMany,
                onClearAll = onClearHistory,
                historyPaused = state.historyPaused,
                onHistoryPausedChange = onHistoryPausedChange,
                lovedIds = lovedIds,
                watchLaterIds = watchLaterIds,
                playlists = state.playlists,
                actions = sheetActions,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (state.page == YoutubeHubPage.WATCH_LATER) {
            YoutubeLibraryScreen(
                watchLater = state.watchLater,
                playlists = state.playlists,
                lovedIds = lovedIds,
                watchLaterIds = watchLaterIds,
                watchedIds = watchedIds,
                onBack = onClosePage,
                onPlay = { video -> onPlay(video, false) },
                onPlayAll = { playlist ->
                    val first = playlist.videos.firstOrNull()
                    if (first != null) {
                        // The rest of the playlist follows the first in the live session's queue.
                        val session = YoutubeSessionHolder.current?.takeIf { it.player != null }
                        if (session != null) {
                            playlist.videos.drop(1).forEach { session.viewModel.addToQueue(it) }
                        }
                        onPlay(first, false)
                    }
                },
                onRemoveWatchLater = onRemoveWatchLater,
                onRemoveFromPlaylist = onRemoveFromPlaylist,
                onRenamePlaylist = onRenamePlaylist,
                onDeletePlaylist = onDeletePlaylist,
                actions = sheetActions,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    when (state.page) {
                        YoutubeHubPage.SEARCH -> SearchTopBar(
                            state = state,
                            onQueryChange = onQueryChange,
                            onSearch = onSearch,
                            onBack = onClosePage,
                        )
                        YoutubeHubPage.CHANNELS -> TopAppBar(
                            title = { Text(stringResource(R.string.ui_youtube_hub_channels)) },
                            navigationIcon = { BackButton(onClick = onClosePage) },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = Color.Transparent,
                                titleContentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
                        else -> AnimoTopBar(
                            title = stringResource(R.string.ui_youtube_title),
                            onOpenDrawer = onOpenDrawer,
                            actions = {
                                TopBarAction(Icons.Rounded.Search, R.string.ui_action_search, onOpenSearch)
                                TopBarAction(
                                    Icons.Rounded.WatchLater,
                                    R.string.ui_youtube_watch_later,
                                    onOpenWatchLater,
                                )
                                TopBarAction(
                                    Icons.Rounded.History,
                                    R.string.ui_youtube_history_title,
                                    onOpenHistory,
                                )
                            },
                        )
                    }
                },
            ) { innerPadding ->
                val pageModifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                when (state.page) {
                    YoutubeHubPage.SEARCH -> SearchPage(
                        state = state,
                        onSearch = onSearch,
                        onPickSuggestion = onPickSuggestion,
                        onFillSuggestion = onFillSuggestion,
                        onRemoveRecentSearch = onRemoveRecentSearch,
                        onClearRecentSearches = onClearRecentSearches,
                        onSetSearchFilters = onSetSearchFilters,
                        onResetSearchFilters = onResetSearchFilters,
                        onPlay = onPlay,
                        onMore = { video ->
                            sheetShowNotInterested = true
                            sheetMusic = state.tab == YoutubeTab.MUSIC
                            sheetVideo = video
                        },
                        modifier = pageModifier,
                    )
                    YoutubeHubPage.CHANNELS -> ChannelsTab(
                        state = state,
                        onAddInputChange = onAddInputChange,
                        onAddChannel = onAddChannel,
                        onSubscribe = onSubscribe,
                        onUnsubscribe = onUnsubscribe,
                        onOpenChannel = onOpenChannel,
                        modifier = pageModifier,
                    )
                    else -> Box(modifier = pageModifier) {
                        homeStates.SaveableStateProvider(state.tab.name) {
                            when (state.tab) {
                                YoutubeTab.HOME -> YoutubeFeedHome(
                                    state = state,
                                    onPlay = { video -> onPlay(video, false) },
                                    onResume = onResume,
                                    onMore = { video ->
                                        sheetShowNotInterested = true
                                        sheetMusic = false
                                        sheetVideo = video
                                    },
                                    onOpenHistory = onOpenHistory,
                                    onRefresh = onRefreshHome,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                YoutubeTab.VIDEOS -> YoutubeVideoHome(
                                    state = state,
                                    onCategoryChange = onCategoryChange,
                                    onPlay = { video -> onPlay(video, false) },
                                    onMore = { video ->
                                        sheetShowNotInterested = true
                                        sheetMusic = false
                                        sheetVideo = video
                                    },
                                    onRefresh = onRefreshHome,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                YoutubeTab.MUSIC -> YoutubeMusicHome(
                                    state = state,
                                    onMoodChange = onMoodChange,
                                    onPlay = { video -> onPlay(video, true) },
                                    onMore = { video ->
                                        sheetShowNotInterested = true
                                        sheetMusic = true
                                        sheetVideo = video
                                    },
                                    onRefresh = onRefreshHome,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                YoutubeTab.SUBS -> YoutubeSubsHome(
                                    state = state,
                                    onOpenChannel = onOpenChannel,
                                    onManageChannels = onOpenChannels,
                                    onPlay = { video -> onPlay(video, false) },
                                    onMore = { video ->
                                        sheetShowNotInterested = true
                                        sheetMusic = false
                                        sheetVideo = video
                                    },
                                    onRefresh = onRefreshHome,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                YoutubeTab.LOVE -> YoutubeLoveHome(
                                    items = state.loved,
                                    onPlay = { item -> onPlay(item.video, item.music) },
                                    onMore = { item ->
                                        sheetShowNotInterested = false
                                        sheetMusic = item.music
                                        sheetVideo = item.video
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
        // The floating mini player sits over the bottom-right corner, so an Undo snackbar has to
        // clear it (198dp tile + 8dp dock padding + 8dp gap); otherwise the tap lands on the tile.
        val miniPlayerVisible = YoutubeSessionHolder.current?.player != null
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .then(if (miniPlayerVisible) Modifier.padding(bottom = 214.dp) else Modifier),
        )
    }

    YoutubeVideoSheetHost(
        video = sheetVideo,
        music = sheetMusic,
        lovedIds = lovedIds,
        watchLaterIds = watchLaterIds,
        watchedIds = watchedIds,
        playlists = state.playlists,
        actions = sheetActions,
        onDismiss = { sheetVideo = null },
        onDownload = { video -> downloadTarget = video },
        onShare = { video -> shareYoutubeVideo(context, video) },
        showNotInterested = sheetShowNotInterested,
    )

    downloadTarget?.let { video ->
        YoutubeDownloadSheet(video = video, onDismiss = { downloadTarget = null })
    }
}

@Composable
private fun TopBarAction(icon: ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(imageVector = icon, contentDescription = stringResource(label))
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = stringResource(R.string.ui_action_back),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- search mode

@Composable
private fun SearchTopBar(
    state: YoutubeUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onBack: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(onClick = onBack)
        SearchField(
            value = state.query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            placeholder = stringResource(
                if (state.tab == YoutubeTab.MUSIC) R.string.ui_youtube_search_music
                else R.string.ui_youtube_search_videos,
            ),
            // Coming back from the player to a finished search must not pop the keyboard.
            autoFocus = state.query.isEmpty(),
            onSearch = onSearch,
        )
    }
}

@Composable
private fun SearchPage(
    state: YoutubeUiState,
    onSearch: () -> Unit,
    onPickSuggestion: (String) -> Unit,
    onFillSuggestion: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onSetSearchFilters: (YoutubeSearchFilters) -> Unit,
    onResetSearchFilters: () -> Unit,
    onPlay: (YoutubeVideo, Boolean) -> Unit,
    onMore: (YoutubeVideo) -> Unit,
    modifier: Modifier = Modifier,
) {
    val musicMode = state.tab == YoutubeTab.MUSIC
    Box(modifier = modifier) {
        when {
            state.query.isBlank() && state.recentSearches.isNotEmpty() -> RecentSearchesPane(
                searches = state.recentSearches,
                onPick = onPickSuggestion,
                onRemove = onRemoveRecentSearch,
                onClear = onClearRecentSearches,
                modifier = Modifier.fillMaxSize(),
            )
            state.query.isNotBlank() && !state.queryCommitted &&
                state.suggestions.isNotEmpty() -> SuggestionsPane(
                query = state.query,
                suggestions = state.suggestions,
                onPick = onPickSuggestion,
                onFill = onFillSuggestion,
                modifier = Modifier.fillMaxSize(),
            )
            else -> Column(Modifier.fillMaxSize()) {
                if (state.queryCommitted && !musicMode) {
                    YoutubeSearchFilterRow(
                        filters = state.searchFilters,
                        onFiltersChange = onSetSearchFilters,
                        onReset = onResetSearchFilters,
                    )
                }
                if (state.searching && state.results.isNotEmpty()) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                VideoResults(
                    state = state,
                    musicMode = musicMode,
                    onRetry = onSearch,
                    onPlay = { video -> onPlay(video, musicMode) },
                    onMore = onMore,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun VideoResults(
    state: YoutubeUiState,
    musicMode: Boolean,
    onRetry: () -> Unit,
    onPlay: (YoutubeVideo) -> Unit,
    onMore: (YoutubeVideo) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val results = state.visibleResults
    when {
        state.searching && results.isEmpty() -> LoadingState(
            modifier = modifier,
            label = stringResource(R.string.ui_youtube_loading),
        )
        state.error != null -> ErrorState(
            message = state.error,
            onRetry = onRetry,
            modifier = modifier,
        )
        results.isNotEmpty() -> LazyColumn(
            modifier = modifier,
            contentPadding = PaddingValues(top = 4.dp, bottom = 32.dp),
        ) {
            items(items = results, key = { it.id }) { video ->
                YoutubeVideoRow(
                    video = video,
                    square = musicMode,
                    showChannelAvatar = !musicMode,
                    onClick = { onPlay(video) },
                    onMore = { onMore(video) },
                )
            }
        }
        state.searched -> EmptyState(
            modifier = modifier,
            title = stringResource(R.string.ui_youtube_no_results_title),
            body = stringResource(R.string.ui_youtube_no_results_body),
        )
        else -> EmptyState(
            modifier = modifier,
            title = stringResource(
                if (musicMode) R.string.ui_youtube_tab_music else R.string.ui_youtube_empty_title,
            ),
            body = stringResource(
                if (musicMode) R.string.ui_youtube_empty_music_body
                else R.string.ui_youtube_empty_videos_body,
            ),
            icon = Icons.Rounded.PlayCircle,
        )
    }
}

// ---------------------------------------------------------------- search panes

/** Blank search box with past queries under "Recent searches" — tap to run, ✕ to forget one. */
@Composable
private fun RecentSearchesPane(
    searches: List<String>,
    onPick: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        item(key = "recent-searches-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ui_youtube_recent_searches),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.ui_youtube_clear_all))
                }
            }
        }
        items(items = searches, key = { "recent-search-$it" }) { query ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(query) }
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = query,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 14.dp),
                )
                IconButton(onClick = { onRemove(query) }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.ui_youtube_remove_search),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** Completions while typing: magnifier, bold completion, and the fill-arrow that copies it. */
@Composable
private fun SuggestionsPane(
    query: String,
    suggestions: List<String>,
    onPick: (String) -> Unit,
    onFill: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        items(
            items = suggestions,
            key = { "suggestion-${it.lowercase()}" },
        ) { text ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(text) }
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(14.dp))
                SuggestionText(
                    query = query,
                    suggestion = text,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 14.dp),
                )
                IconButton(onClick = { onFill(text) }) {
                    Icon(
                        imageVector = Icons.Rounded.NorthWest,
                        contentDescription = stringResource(R.string.ui_youtube_fill_search),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** One suggestion: typed prefix plain, the completion bold — YouTube's completion look. */
@Composable
private fun SuggestionText(
    query: String,
    suggestion: String,
    modifier: Modifier = Modifier,
) {
    val typed = query.trim()
    val match = remember(typed, suggestion) { YoutubeHistoryRules.matchRange(typed, suggestion) }
    val text = remember(typed, suggestion, match) {
        buildAnnotatedString {
            if (typed.isNotEmpty() && suggestion.startsWith(typed, ignoreCase = true)) {
                append(suggestion.substring(0, typed.length))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(suggestion.substring(typed.length))
                }
            } else if (match != null) {
                append(suggestion.substring(0, match.first))
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(suggestion.substring(match.first, match.last + 1))
                }
                append(suggestion.substring(match.last + 1))
            } else {
                append(suggestion)
            }
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun ChannelsTab(
    state: YoutubeUiState,
    onAddInputChange: (String) -> Unit,
    onAddChannel: () -> Unit,
    onSubscribe: (YoutubeChannel) -> Unit,
    onUnsubscribe: (YoutubeChannel) -> Unit,
    onOpenChannel: (YoutubeChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "add-row") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SearchField(
                    value = state.addInput,
                    onValueChange = onAddInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = stringResource(R.string.ui_youtube_add_channel_hint),
                    onSearch = onAddChannel,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onAddChannel,
                    enabled = state.addInput.isNotBlank() && !state.adding,
                ) {
                    if (state.adding) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = LocalContentColor.current,
                        )
                    } else {
                        Text(stringResource(R.string.ui_youtube_add))
                    }
                }
            }
        }

        state.addMessage?.let { message ->
            item(key = "add-message") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
        }
        state.addError?.let { message ->
            item(key = "add-error") {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                )
            }
        }

        if (state.channelHits.isNotEmpty()) {
            item(key = "hits-header") {
                SectionHeader(
                    title = stringResource(R.string.ui_youtube_found_channels),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(items = state.channelHits, key = { "hit-${it.id}" }) { channel ->
                val added = state.channels.any { it.id == channel.id }
                YoutubeChannelRow(
                    channel = channel,
                    onClick = { if (added) onOpenChannel(channel) else onSubscribe(channel) },
                    trailing = {
                        if (added) {
                            OutlinedButton(onClick = { onUnsubscribe(channel) }) {
                                Text(stringResource(R.string.ui_youtube_added))
                            }
                        } else {
                            Button(onClick = { onSubscribe(channel) }) {
                                Text(stringResource(R.string.ui_youtube_add))
                            }
                        }
                    },
                )
            }
        }

        item(key = "channels-header") {
            SectionHeader(
                title = stringResource(R.string.ui_youtube_your_channels),
                modifier = Modifier.padding(top = 10.dp),
            )
        }

        if (state.channels.isEmpty()) {
            item(key = "channels-empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_no_channels_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.ui_youtube_no_channels_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(items = state.channels, key = { "channel-${it.id}" }) { channel ->
                YoutubeChannelRow(
                    channel = channel,
                    onClick = { onOpenChannel(channel) },
                    trailing = {
                        IconButton(onClick = { onUnsubscribe(channel) }) {
                            Icon(
                                imageVector = Icons.Rounded.RemoveCircleOutline,
                                contentDescription = stringResource(R.string.ui_youtube_remove),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- shared rows

/**
 * One video row: 16:9 thumbnail (1:1 for music), title, channel / views / age.
 * With [showChannelAvatar] the meta becomes the search-result shape the YouTube app uses — a
 * small avatar beside the channel name and a second line for views · age.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun YoutubeVideoRow(
    video: YoutubeVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    square: Boolean = false,
    showChannelAvatar: Boolean = false,
    onMore: (() -> Unit)? = null,
    selected: Boolean = false,
    showCheckbox: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 16.dp, end = if (onMore != null) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showCheckbox) {
            Checkbox(checked = selected, onCheckedChange = null)
        }
        Box(
            modifier = Modifier
                .width(if (square) 92.dp else 138.dp)
                .then(if (square) Modifier.aspectRatio(1f) else Modifier.aspectRatio(16f / 9f))
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            YoutubeThumbnail(
                url = video.thumbnailUrl,
                modifier = Modifier.matchParentSize(),
            )
            VideoDurationPill(
                text = video.durationText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val channel = video.channelName?.takeIf { it.isNotBlank() }
            if (showChannelAvatar && channel != null) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    YoutubeAvatar(url = null, title = channel, size = 22.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = channel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val sub = listOfNotNull(
                    video.viewsText?.takeIf { it.isNotBlank() },
                    video.publishedText?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (sub.isNotBlank()) {
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            } else {
                val meta = listOfNotNull(video.channelName, video.viewsText, video.publishedText)
                    .filter { it.isNotBlank() }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
        if (onMore != null) {
            IconButton(onClick = onMore) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.ui_youtube_more_actions),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One channel row: avatar, title, handle / subscribers, optional trailing action. */
@Composable
internal fun YoutubeChannelRow(
    channel: YoutubeChannel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YoutubeAvatar(
            url = channel.thumbnailUrl,
            title = channel.title,
            size = 46.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = channel.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(channel.handle, channel.subscribersText)
                .filter { it.isNotBlank() }
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!channel.description.isNullOrBlank()) {
                Text(
                    text = channel.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

@Composable
internal fun YoutubeAvatar(
    url: String?,
    title: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = title.trim().take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
