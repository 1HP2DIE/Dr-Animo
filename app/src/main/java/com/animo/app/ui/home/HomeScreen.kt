package com.animo.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.ContinueWatchingItem
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.UiState
import com.animo.app.ui.browse.BrowseCategory
import com.animo.app.ui.common.AnimeCard
import com.animo.app.ui.common.ContinueWatchingCard
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.common.rememberAnimeClick
import com.animo.app.ui.shell.formatCount
import com.animo.app.ui.theme.AnimoPalette

private val GridColumns = GridCells.Adaptive(minSize = 112.dp)
private val GridGutter = 16.dp
private val PosterRailWidth = 112.dp
private val ContinueRailWidth = 196.dp
private val ContinueHeroHeight = 188.dp

@Composable
fun HomeScreen(
    onOpenAnime: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenBrowse: () -> Unit = {},
    onOpenHindi: () -> Unit = {},
    onOpenSchedule: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenCategory: (BrowseCategory) -> Unit = {},
    onOpenLanguage: (String) -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    onOpenCountry: (String) -> Unit = {},
    onOpenCinemeta: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val factory = remember(container) {
        homeViewModelFactory(container.animeRepository, providerSync = container.providerSync)
    }
    val viewModel: HomeViewModel = viewModel(factory = factory)
    HomeScreen(
        viewModel = viewModel,
        onOpenAnime = onOpenAnime,
        onOpenSearch = onOpenSearch,
        onOpenDownloads = onOpenDownloads,
        onOpenDrawer = onOpenDrawer,
        onOpenLibrary = onOpenLibrary,
        onOpenBrowse = onOpenBrowse,
        onOpenHindi = onOpenHindi,
        onOpenSchedule = onOpenSchedule,
        onOpenFavorites = onOpenFavorites,
        onOpenCategory = onOpenCategory,
        onOpenLanguage = onOpenLanguage,
        onOpenGenre = onOpenGenre,
        onOpenCountry = onOpenCountry,
        onOpenCinemeta = onOpenCinemeta,
        modifier = modifier,
    )
}

@Suppress("UNUSED_PARAMETER") // Language, genre and country are picked in Browse's filter sheet.
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenAnime: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    modifier: Modifier = Modifier,
    onOpenDrawer: () -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenBrowse: () -> Unit = {},
    onOpenHindi: () -> Unit = {},
    onOpenSchedule: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenCategory: (BrowseCategory) -> Unit = {},
    onOpenLanguage: (String) -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    onOpenCountry: (String) -> Unit = {},
    onOpenCinemeta: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val syncFailedTemplate = stringResource(R.string.ui_home_sync_failed)

    val repository = LocalAppContainer.current.animeRepository
    val syncState = (state as? UiState.Content)?.data?.sync?.state
    // Catalogue size for the "Browse all" button at the foot of the shelves.
    // Plain state + LaunchedEffect rather than produceState (same reason as before: lint cannot see
    // through the `by` delegate on a single-assignment producer and flags it as a bug).
    var counts by remember { mutableStateOf(CatalogueCounts()) }
    LaunchedEffect(repository, syncState) {
        counts = runCatching { repository.counts() }.getOrDefault(counts)
    }

    LaunchedEffect(viewModel, syncFailedTemplate) {
        viewModel.syncFailures.collect { cause ->
            snackbarHostState.showSnackbar(syncFailedTemplate.format(cause))
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            when (val current = state) {
                UiState.Loading -> HomeSkeleton()
                UiState.Empty -> HomePlaceholder(
                    onOpenDrawer = onOpenDrawer,
                    onOpenSearch = onOpenSearch,
                    onOpenDownloads = onOpenDownloads,
                    onOpenBrowse = onOpenBrowse,
                ) {
                    EmptyState(
                        title = stringResource(R.string.ui_home_empty_title),
                        body = stringResource(R.string.ui_home_empty_body),
                        icon = Icons.Rounded.CloudOff,
                        actionLabel = stringResource(R.string.ui_home_empty_action),
                        onAction = viewModel::refresh,
                    )
                }
                is UiState.Error -> HomePlaceholder(
                    onOpenDrawer = onOpenDrawer,
                    onOpenSearch = onOpenSearch,
                    onOpenDownloads = onOpenDownloads,
                    onOpenBrowse = onOpenBrowse,
                ) {
                    ErrorState(
                        message = current.message,
                        onRetry = viewModel::refresh,
                    )
                }
                is UiState.Content -> HomeContent(
                    model = current.data,
                    counts = counts,
                    onRefresh = viewModel::refresh,
                    onOpenAnime = onOpenAnime,
                    onOpenSearch = onOpenSearch,
                    onOpenDownloads = onOpenDownloads,
                    onOpenDrawer = onOpenDrawer,
                    onOpenLibrary = onOpenLibrary,
                    onOpenBrowse = onOpenBrowse,
                    onOpenHindi = onOpenHindi,
                    onOpenSchedule = onOpenSchedule,
                    onOpenFavorites = onOpenFavorites,
                    onOpenCategory = onOpenCategory,
                    onOpenCinemeta = onOpenCinemeta,
                )
            }
        }
    }
}

/** Top bar stays visible while the body is empty or failed — it is the app's only drawer entry point. */
@Composable
private fun HomePlaceholder(
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenBrowse: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        HomeTopBar(
            onOpenDrawer = onOpenDrawer,
            onOpenSearch = onOpenSearch,
            onOpenDownloads = onOpenDownloads,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Box(Modifier.weight(1f)) { content() }
        TextButton(onClick = onOpenBrowse, modifier = Modifier.padding(bottom = 8.dp)) {
            Text(stringResource(R.string.ui_home_browse_all))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    model: HomeUiModel,
    counts: CatalogueCounts,
    onRefresh: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenDrawer: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenBrowse: () -> Unit,
    onOpenHindi: () -> Unit,
    onOpenSchedule: () -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onOpenCategory: (BrowseCategory) -> Unit = {},
    onOpenCinemeta: () -> Unit = {},
) {
    val favoritesFlow = remember { ServiceLocator.favorites.observeFavorites() }
    val favorites by favoritesFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val scheduleFlow = remember { ServiceLocator.favorites.observeSchedule() }
    val week by scheduleFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val today = week.firstOrNull()?.slots.orEmpty()
    val airingTodayLabel = stringResource(R.string.ui_home_airing_today)
    val weekLabel = stringResource(R.string.ui_home_week)
    val favoritesLabel = stringResource(R.string.ui_home_favorites)
    val seeAll = stringResource(R.string.ui_home_see_all)
    val continueLabel = stringResource(R.string.ui_home_continue)
    val hindiLabel = stringResource(R.string.ui_home_hindi)
    val recentLabel = stringResource(R.string.ui_home_recent)
    val topRatedLabel = stringResource(R.string.ui_home_top_rated)
    val moviesLabel = stringResource(R.string.ui_home_movies)
    val emptyTitle = stringResource(R.string.ui_home_empty_title)
    val emptyBody = stringResource(R.string.ui_home_empty_body)
    val emptyAction = stringResource(R.string.ui_home_empty_action)

    PullToRefreshBox(
        isRefreshing = model.isRefreshing,
        onRefresh = onRefresh,
        state = rememberPullToRefreshState(),
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyVerticalGrid(
            columns = GridColumns,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = GridGutter,
                end = GridGutter,
                top = 0.dp,
                bottom = 28.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "top-bar", span = { GridItemSpan(maxLineSpan) }, contentType = "top-bar") {
                HomeTopBar(
                    onOpenDrawer = onOpenDrawer,
                    onOpenSearch = onOpenSearch,
                    onOpenDownloads = onOpenDownloads,
                )
            }

            item(key = "categories", span = { GridItemSpan(maxLineSpan) }, contentType = "categories") {
                HomeCategoryRow(onOpenCategory = onOpenCategory)
            }

            if (model.showSyncBanner) {
                item(key = "sync-banner", span = { GridItemSpan(maxLineSpan) }, contentType = "banner") {
                    SyncBanner(progress = model.sync)
                }
            }

            if (model.continueWatching.isNotEmpty()) {
                shelfHeader(
                    key = "continue-header",
                    title = continueLabel,
                    actionLabel = seeAll,
                    onAction = onOpenLibrary,
                )
                val latest = model.continueWatching.first()
                item(key = "continue-latest", span = { GridItemSpan(maxLineSpan) }, contentType = "continue-latest") {
                    ContinueHeroCard(
                        item = latest,
                        onClick = rememberAnimeClick(latest.anime.id, onOpenAnime),
                    )
                }
                val earlier = model.continueWatching.drop(1)
                if (earlier.isNotEmpty()) {
                    shelfRail(
                        key = "continue-rail",
                        items = earlier,
                        contentType = "continue",
                        itemKey = { "continue-${it.anime.id}" },
                    ) { item ->
                        ContinueWatchingCard(
                            anime = item.anime,
                            onClick = rememberAnimeClick(item.anime.id, onOpenAnime),
                            modifier = Modifier.width(ContinueRailWidth),
                            episodeNumber = item.episodeNumber,
                            progress = item.fraction,
                        )
                    }
                }
            }

            if (today.isNotEmpty()) {
                shelfHeader(
                    key = "airing-header",
                    title = airingTodayLabel,
                    actionLabel = weekLabel,
                    onAction = onOpenSchedule,
                )
                shelfRail(
                    key = "airing-rail",
                    items = today,
                    contentType = "airing",
                    itemKey = { "airing-${it.anime.id}-${it.airAtSec}" },
                ) { slot ->
                    AiringCard(
                        slot = slot,
                        onClick = rememberAnimeClick(slot.anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                    )
                }
            }

            if (favorites.isNotEmpty()) {
                shelfHeader(
                    key = "favorites-header",
                    title = favoritesLabel,
                    actionLabel = seeAll,
                    onAction = onOpenFavorites,
                )
                shelfRail(
                    key = "favorites-rail",
                    items = favorites.take(20),
                    contentType = "poster",
                    itemKey = { "favorite-${it.id}" },
                ) { anime ->
                    AnimeCard(
                        anime = anime,
                        onClick = rememberAnimeClick(anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                        titleLines = 2,
                    )
                }
            }

            if (model.hindi.isNotEmpty()) {
                shelfHeader(
                    key = "hindi-header",
                    title = hindiLabel,
                    actionLabel = seeAll,
                    onAction = onOpenHindi,
                )
                shelfRail(
                    key = "hindi-rail",
                    items = model.hindi,
                    contentType = "poster",
                    itemKey = { "hindi-${it.id}" },
                ) { anime ->
                    AnimeCard(
                        anime = anime,
                        onClick = rememberAnimeClick(anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                        titleLines = 2,
                    )
                }
            }

            if (model.movies.isNotEmpty()) {
                shelfHeader(
                    key = "movies-header",
                    title = moviesLabel,
                    actionLabel = seeAll,
                    onAction = onOpenCinemeta,
                )
                shelfRail(
                    key = "movies-rail",
                    items = model.movies,
                    contentType = "poster",
                    itemKey = { "movie-${it.id}" },
                ) { anime ->
                    AnimeCard(
                        anime = anime,
                        onClick = rememberAnimeClick(anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                        titleLines = 2,
                    )
                }
            }

            if (model.recent.isNotEmpty()) {
                shelfHeader(
                    key = "recent-header",
                    title = recentLabel,
                    actionLabel = seeAll,
                    onAction = onOpenBrowse,
                )
                shelfRail(
                    key = "recent-rail",
                    items = model.recent,
                    contentType = "poster",
                    itemKey = { "recent-${it.id}" },
                ) { anime ->
                    AnimeCard(
                        anime = anime,
                        onClick = rememberAnimeClick(anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                        titleLines = 2,
                    )
                }
            }

            if (model.topRated.isNotEmpty()) {
                shelfHeader(
                    key = "rating-header",
                    title = topRatedLabel,
                )
                shelfRail(
                    key = "rating-rail",
                    items = model.topRated,
                    contentType = "poster",
                    itemKey = { "rating-${it.id}" },
                ) { anime ->
                    AnimeCard(
                        anime = anime,
                        onClick = rememberAnimeClick(anime.id, onOpenAnime),
                        modifier = Modifier.width(PosterRailWidth),
                        titleLines = 2,
                    )
                }
            }

            item(key = "browse-all", span = { GridItemSpan(maxLineSpan) }, contentType = "cta") {
                BrowseAllCta(counts = counts, onOpenBrowse = onOpenBrowse)
            }

            if (model.isEmpty) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    EmptyState(
                        title = emptyTitle,
                        body = emptyBody,
                        icon = Icons.Rounded.CloudOff,
                        actionLabel = emptyAction,
                        onAction = onRefresh,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- categories

/**
 * The category shortcuts under the top bar, as one row of chips. Each is a live preset over the local
 * catalogue; Categories opens Browse's filter sheet (the genre/category chooser).
 */
@Composable
private fun HomeCategoryRow(
    onOpenCategory: (BrowseCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = BrowseCategory.entries
    val rowLabel = stringResource(R.string.ui_category_row_label)
    LazyRow(
        modifier = modifier.semantics { contentDescription = rowLabel },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(categories, key = { it.key }, contentType = { "category" }) { category ->
            CategoryChip(category = category, onClick = { onOpenCategory(category) })
        }
    }
}

@Composable
private fun CategoryChip(
    category: BrowseCategory,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(category.labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------- shelf helpers

/** Poster plus its air time today; an episode already out shows the accent "Out" label. */
@Composable
private fun AiringCard(
    slot: com.animo.app.domain.model.AiringSlot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The platform's own time format, so a 24-hour setting is respected and a locale that puts the
    // day period first is not printed as "18:30 PM".
    val context = androidx.compose.ui.platform.LocalContext.current
    val timeFormat = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val time = remember(slot.airAtSec, timeFormat) {
        timeFormat.format(java.util.Date(slot.airAtSec * 1_000L))
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AnimeCard(anime = slot.anime, onClick = onClick, titleLines = 2)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (slot.aired) stringResource(R.string.ui_schedule_aired) else time,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (slot.aired) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
            slot.episode?.let {
                Text(
                    text = stringResource(R.string.ui_home_airing_episode, it),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.shelfHeader(
    key: String,
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            actionLabel = actionLabel,
            onAction = onAction,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private fun <T> androidx.compose.foundation.lazy.grid.LazyGridScope.shelfRail(
    key: String,
    items: List<T>,
    contentType: String,
    itemKey: (T) -> Any,
    card: @Composable (T) -> Unit,
) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "rail") {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
        ) {
            items(
                items = items,
                key = itemKey,
                contentType = { contentType },
            ) { item ->
                Box(Modifier.animateItem()) { card(item) }
            }
        }
    }
}

// ---------------------------------------------------------------- top bar

/** Carries the entry points that are not in the bottom bar: drawer, search and downloads. */
@Composable
private fun HomeTopBar(
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onOpenDrawer) {
            Icon(Icons.Rounded.Menu, contentDescription = stringResource(R.string.ui_drawer_open))
        }
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        IconButton(onClick = onOpenSearch) {
            Icon(Icons.Rounded.Search, contentDescription = stringResource(R.string.ui_home_search))
        }
        IconButton(onClick = onOpenDownloads) {
            Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.ui_downloads_title))
        }
    }
}

// ---------------------------------------------------------------- continue watching

/**
 * The most recent title as a large card with its progress and a Resume button.
 *
 * The copy sits on artwork, so it uses the theme-independent on-poster colours.
 */
@Composable
private fun ContinueHeroCard(
    item: ContinueWatchingItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    val art = item.anime.background.ifBlank { item.anime.poster }
    val fraction = item.fraction
    val episode = if (item.episodeNumber > 0) {
        stringResource(R.string.home_continue_episode, item.episodeNumber)
    } else {
        null
    }
    val timeLeft = if (fraction != null) {
        val minutes = ((item.durationMs - item.positionMs) / 60_000L).coerceAtLeast(1L).toInt()
        stringResource(R.string.home_continue_left, minutes)
    } else {
        null
    }
    val meta = listOfNotNull(episode, timeLeft).joinToString(" · ")

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ContinueHeroHeight)
            .clip(shape)
            .background(AnimoPalette.posterPlaceholder)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.BottomStart,
    ) {
        if (art.isNotBlank()) {
            AsyncImage(
                model = art,
                contentDescription = stringResource(R.string.ui_content_desc_backdrop, item.anime.title),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = item.anime.title,
                style = MaterialTheme.typography.titleLarge,
                color = AnimoPalette.onPoster,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = AnimoPalette.onPoster,
                    maxLines = 1,
                )
            }
            if (fraction != null) {
                LinearProgressIndicator(
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = AnimoPalette.onPoster.copy(alpha = 0.25f),
                )
            }
            Button(onClick = onClick) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.action_resume),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- footer

@Composable
private fun BrowseAllCta(counts: CatalogueCounts, onOpenBrowse: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        FilledTonalButton(
            onClick = onOpenBrowse,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (counts.total > 0) {
                    stringResource(R.string.ui_home_browse_all_count, formatCount(counts.total))
                } else {
                    stringResource(R.string.ui_home_browse_all)
                },
                style = MaterialTheme.typography.labelLarge,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                modifier = Modifier.padding(start = 6.dp).size(18.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- sync banner

@Composable
private fun SyncBanner(progress: SyncProgress) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    val fraction = if (progress.total > 0) {
        (progress.done.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val headline = when (progress.state) {
        SyncState.THROTTLED -> stringResource(
            R.string.ui_sync_throttled_progress,
            progress.done,
            progress.total,
        )
        else -> stringResource(R.string.ui_sync_progress, progress.done, progress.total)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(shape)
            .background(colors.primary.copy(alpha = 0.08f))
            .border(1.dp, colors.primary.copy(alpha = 0.22f), shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            color = colors.primary,
            strokeWidth = 2.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = headline,
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
                maxLines = 2,
            )
            if (progress.message.isNotBlank()) {
                Text(
                    text = progress.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            LinearProgressIndicator(
                gapSize = 0.dp,
                drawStopIndicator = {},
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                color = colors.primary,
                trackColor = colors.onSurface.copy(alpha = 0.10f),
            )
        }
    }
}
