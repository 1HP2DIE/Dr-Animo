package com.animo.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tv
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.FilterFacets
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.UiState
import com.animo.app.ui.browse.BrowseCategory
import com.animo.app.ui.browse.DramaGenres
import com.animo.app.ui.browse.countryLabel
import com.animo.app.ui.browse.languageLabel
import com.animo.app.ui.common.AnimeCard
import com.animo.app.ui.common.BrandHero
import com.animo.app.ui.common.ContinueWatchingCard
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.common.rememberAnimeClick
import com.animo.app.ui.shell.formatCount
import com.animo.app.ui.theme.AnimoPalette

private val GridColumns = GridCells.Adaptive(minSize = 112.dp)
private val GridGutter = 16.dp
private val HeroHeight = 208.dp
private val PosterRailWidth = 124.dp
private val ContinueRailWidth = 196.dp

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
    // Split counts, not a single total: the hero states how much of the catalogue is Hindi, and the
    // empty copy needs to know the original catalogue is still missing.
    // Plain state + LaunchedEffect rather than produceState (same reason as before: lint cannot see
    // through the `by` delegate on a single-assignment producer and flags it as a bug).
    var counts by remember { mutableStateOf(CatalogueCounts()) }
    LaunchedEffect(repository, syncState) {
        counts = runCatching { repository.counts() }.getOrDefault(counts)
    }

    // Language-wise and drama-genre shortcuts are derived from the live facet vocabulary, so a
    // language or genre only appears once the catalogue actually holds rows for it.
    val facetsFlow = remember(repository) { repository.observeFacets() }
    val facets by facetsFlow.collectAsStateWithLifecycle(initialValue = FilterFacets())
    val languages = remember(facets.languages) { facets.languages.sortedBy { languageLabel(it) } }
    val dramaGenres = remember(facets.genres) { DramaGenres.present(facets.genres) }
    val countries = remember(facets.countries) { facets.countries.sortedBy { countryLabel(it) } }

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
                    counts = counts,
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
                    counts = counts,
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
                    languages = languages,
                    dramaGenres = dramaGenres,
                    countries = countries,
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
                    onOpenLanguage = onOpenLanguage,
                    onOpenGenre = onOpenGenre,
                    onOpenCountry = onOpenCountry,
                    onOpenCinemeta = onOpenCinemeta,
                )
            }
        }
    }
}

/** Hero stays visible while the body is empty or failed — it is the app's only drawer entry point. */
@Composable
private fun HomePlaceholder(
    counts: CatalogueCounts,
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenBrowse: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        HomeHero(
            counts = counts,
            onOpenDrawer = onOpenDrawer,
            onOpenSearch = onOpenSearch,
            onOpenDownloads = onOpenDownloads,
            onOpenBrowse = onOpenBrowse,
            modifier = Modifier.padding(start = GridGutter, end = GridGutter),
        )
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    model: HomeUiModel,
    counts: CatalogueCounts,
    languages: List<String> = emptyList(),
    dramaGenres: List<String> = emptyList(),
    countries: List<String> = emptyList(),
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
    onOpenLanguage: (String) -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    onOpenCountry: (String) -> Unit = {},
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
    val hindiSubtitle = stringResource(R.string.ui_home_hindi_subtitle)
    val recentLabel = stringResource(R.string.ui_home_recent)
    val recentCount = stringResource(R.string.ui_home_recent_count, model.recent.size)
    val topRatedLabel = stringResource(R.string.ui_home_top_rated)
    val topRatedSubtitle = stringResource(R.string.ui_home_top_rated_subtitle)
    val moviesLabel = stringResource(R.string.ui_home_movies)
    val moviesSubtitle = stringResource(R.string.ui_home_movies_subtitle)
    val emptyTitle = stringResource(R.string.ui_home_empty_title)
    val emptyBody = stringResource(R.string.ui_home_empty_body)
    val emptyAction = stringResource(R.string.ui_home_empty_action)
    val languagesLabel = stringResource(R.string.ui_category_languages)
    val dramaGenresLabel = stringResource(R.string.ui_category_drama_genres)
    val countriesLabel = stringResource(R.string.ui_category_countries)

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
            item(key = "hero", span = { GridItemSpan(maxLineSpan) }, contentType = "hero") {
                HomeHero(
                    counts = counts,
                    onOpenDrawer = onOpenDrawer,
                    onOpenSearch = onOpenSearch,
                    onOpenDownloads = onOpenDownloads,
                    onOpenBrowse = onOpenBrowse,
                )
            }

            item(key = "categories", span = { GridItemSpan(maxLineSpan) }, contentType = "categories") {
                HomeCategoryRow(onOpenCategory = onOpenCategory)
            }

            if (languages.isNotEmpty()) {
                item(key = "languages", span = { GridItemSpan(maxLineSpan) }, contentType = "languages") {
                    HomeFacetRow(
                        label = languagesLabel,
                        values = languages,
                        itemLabel = ::languageLabel,
                        onSelect = onOpenLanguage,
                    )
                }
            }

            if (dramaGenres.isNotEmpty()) {
                item(key = "drama-genres", span = { GridItemSpan(maxLineSpan) }, contentType = "drama-genres") {
                    HomeFacetRow(
                        label = dramaGenresLabel,
                        values = dramaGenres,
                        itemLabel = { it },
                        onSelect = onOpenGenre,
                    )
                }
            }

            if (countries.isNotEmpty()) {
                item(key = "countries", span = { GridItemSpan(maxLineSpan) }, contentType = "countries") {
                    HomeFacetRow(
                        label = countriesLabel,
                        values = countries,
                        itemLabel = ::countryLabel,
                        onSelect = onOpenCountry,
                    )
                }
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
                shelfRail(
                    key = "continue-rail",
                    items = model.continueWatching,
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

            if (today.isNotEmpty()) {
                shelfHeader(
                    key = "airing-header",
                    title = airingTodayLabel,
                    subtitle = today.size.toString(),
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
                    subtitle = hindiSubtitle,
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
                        titleLines = 3,
                    )
                }
            }

            if (model.movies.isNotEmpty()) {
                shelfHeader(
                    key = "movies-header",
                    title = moviesLabel,
                    subtitle = moviesSubtitle,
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
                        titleLines = 3,
                    )
                }
            }

            if (model.recent.isNotEmpty()) {
                shelfHeader(
                    key = "recent-header",
                    title = recentLabel,
                    subtitle = recentCount,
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
                        titleLines = 3,
                    )
                }
            }

            if (model.topRated.isNotEmpty()) {
                shelfHeader(
                    key = "rating-header",
                    title = topRatedLabel,
                    subtitle = topRatedSubtitle,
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
                        titleLines = 3,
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
 * The six category shortcuts under the hero: Anime, Dubbed [EN], Hindi [Anime], Movies, Movies [HI]
 * and Categories. Each is a live preset over the local catalogue; the last opens Browse's filter
 * sheet (the genre/category chooser).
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
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(categories, key = { it.key }, contentType = { "category" }) { category ->
            CategoryTile(category = category, onClick = { onOpenCategory(category) })
        }
    }
}

@Composable
private fun CategoryTile(
    category: BrowseCategory,
    onClick: () -> Unit,
) {
    val icon = when (category) {
        BrowseCategory.ANIME -> Icons.Rounded.Tv
        BrowseCategory.DUBBED_EN -> Icons.Rounded.Translate
        BrowseCategory.HINDI_ANIME -> Icons.Rounded.Language
        BrowseCategory.MOVIES -> Icons.Rounded.Movie
        BrowseCategory.MOVIES_HI -> Icons.Rounded.Theaters
        BrowseCategory.DRAMAS -> Icons.Rounded.AutoStories
        BrowseCategory.CATEGORIES -> Icons.Rounded.Category
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = stringResource(category.labelRes),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------- language & genre shortcuts

/**
 * One horizontal shortcut row (languages or drama genres). Values are already filtered to what the
 * catalogue holds, so every tile opens a non-empty Browse result; the row is hidden when empty.
 */
@Composable
private fun HomeFacetRow(
    label: String,
    values: List<String>,
    itemLabel: (String) -> String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp),
        )
        LazyRow(
            modifier = Modifier.semantics { contentDescription = label },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
        ) {
            items(values, key = { it }, contentType = { "facet" }) { value ->
                FacetTile(text = itemLabel(value), onClick = { onSelect(value) })
            }
        }
    }
}

@Composable
private fun FacetTile(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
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
            modifier = Modifier.padding(top = 12.dp),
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

// ---------------------------------------------------------------- hero

/**
 * Top-anchored billboard: the card is flush with the status bar and carries the only two entry
 * points that are not in the bottom bar (drawer, search).
 *
 * The artwork is dark in every theme, so all copy here is [AnimoPalette.onHero] rather than a
 * colour-scheme role — that pair is what keeps light mode legible.
 */
@Composable
private fun HomeHero(
    counts: CatalogueCounts,
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenBrowse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(HeroHeight)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f), shape),
    ) {
        BrandHero(
            modifier = Modifier.fillMaxWidth(),
            height = HeroHeight,
            cornerRadius = 0.dp,
        )
        Box(Modifier.matchParentSize().background(AnimoPalette.heroScrim))
        Column(
            modifier = Modifier
                .matchParentSize()
                .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                HeroIconButton(onClick = onOpenDrawer, icon = Icons.Rounded.Menu, label = stringResource(R.string.ui_drawer_open))
                Spacer(Modifier.weight(1f))
                HeroIconButton(onClick = onOpenDownloads, icon = Icons.Rounded.Download, label = stringResource(R.string.ui_downloads_title))
                HeroIconButton(onClick = onOpenSearch, icon = Icons.Rounded.Search, label = stringResource(R.string.ui_home_search))
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.padding(start = 10.dp)) {
                Text(
                    text = stringResource(R.string.ui_home_hero_eyebrow),
                    style = MaterialTheme.typography.labelMedium,
                    color = AnimoPalette.accent,
                )
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = AnimoPalette.onHero,
                )
                Text(
                    text = if (counts.total > 0) {
                        stringResource(
                            R.string.ui_home_hero_counts,
                            formatCount(counts.original),
                            formatCount(counts.hindi),
                        )
                    } else {
                        stringResource(R.string.app_tagline)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = AnimoPalette.onHeroSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
                HeroBrowsePill(
                    label = stringResource(R.string.ui_home_browse_all),
                    onClick = onOpenBrowse,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun HeroIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    label: String,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .clip(CircleShape)
            .background(AnimoPalette.posterBadgeBg),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = AnimoPalette.onHero,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun HeroBrowsePill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(AnimoPalette.accent.copy(alpha = 0.92f))
            .border(1.dp, AnimoPalette.onHero.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = AnimoPalette.onAccent,
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = AnimoPalette.onAccent,
            modifier = Modifier.size(16.dp),
        )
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
