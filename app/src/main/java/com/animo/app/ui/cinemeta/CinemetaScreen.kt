package com.animo.app.ui.cinemeta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.animo.app.R
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.ContentKind
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.UiState
import com.animo.app.ui.common.AnimeCard
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.PosterGridSkeleton
import com.animo.app.ui.common.rememberAnimeClick
import com.animo.app.ui.contentOrNull

/** Trigger the next page when the last visible cell is this close to the end of the list. */
private const val LOAD_MORE_LOOKAHEAD = 12

/**
 * Full Cinemeta catalogue: every local movie/TV row with load-more paging and a kind filter.
 *
 * Reached from the Home "Movies & TV" shelf's See all action. [onOpenAnime] hands a card to the
 * existing detail flow, same hook Browse uses.
 */
@Composable
fun CinemetaScreen(
    onBack: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container = LocalAppContainer.current
    val factory = remember(container) {
        cinemetaViewModelFactory(container.animeRepository)
    }
    val viewModel: CinemetaViewModel = viewModel(factory = factory)

    val selectedKind by viewModel.selectedKind.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val hasMore by viewModel.hasMore.collectAsStateWithLifecycle()

    CinemetaScreenContent(
        results = results,
        hasMore = hasMore,
        selectedKind = selectedKind,
        onKindSelected = viewModel::setKind,
        onBack = onBack,
        onLoadMore = viewModel::loadMore,
        onRetry = viewModel::retry,
        onOpenAnime = onOpenAnime,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CinemetaScreenContent(
    results: UiState<List<Anime>>,
    hasMore: Boolean,
    selectedKind: ContentKind?,
    onKindSelected: (ContentKind?) -> Unit,
    onBack: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    val items = results.contentOrNull.orEmpty()
    val loadedCount by rememberUpdatedState(items.size)
    val canLoadMore by rememberUpdatedState(hasMore)

    // Re-arms on every distinct "last visible index". Appending a page does not change it, so this
    // never chains into an accidental full-catalog download.
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { lastVisible ->
                if (canLoadMore && lastVisible >= loadedCount - LOAD_MORE_LOOKAHEAD) {
                    onLoadMore()
                }
            }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.ui_home_movies),
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.ui_action_back),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize(),
        ) {
            KindChipRow(
                selectedKind = selectedKind,
                onKindSelected = onKindSelected,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (val state = results) {
                    UiState.Loading -> PosterGridSkeleton()
                    UiState.Empty -> EmptyState(
                        title = stringResource(R.string.cinemeta_empty_title),
                        body = stringResource(R.string.cinemeta_empty_body),
                        icon = Icons.Rounded.Movie,
                    )
                    is UiState.Error -> ErrorState(
                        message = state.message,
                        onRetry = onRetry,
                    )
                    is UiState.Content -> CinemetaGrid(
                        items = state.data,
                        hasMore = hasMore,
                        gridState = gridState,
                        onOpenAnime = onOpenAnime,
                    )
                }
            }
        }
    }
}

@Composable
private fun KindChipRow(
    selectedKind: ContentKind?,
    onKindSelected: (ContentKind?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        KindChip(
            label = stringResource(R.string.cinemeta_filter_all),
            selected = selectedKind == null,
            onClick = { onKindSelected(null) },
        )
        KindChip(
            label = stringResource(R.string.cinemeta_filter_movies),
            selected = selectedKind == ContentKind.MOVIE,
            onClick = { onKindSelected(ContentKind.MOVIE) },
        )
        KindChip(
            label = stringResource(R.string.cinemeta_filter_series),
            selected = selectedKind == ContentKind.SERIES,
            onClick = { onKindSelected(ContentKind.SERIES) },
        )
    }
}

@Composable
private fun KindChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        shape = RoundedCornerShape(50),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        },
        colors = FilterChipDefaults.filterChipColors(
            containerColor = colors.onSurface.copy(alpha = 0.04f),
            labelColor = colors.onSurfaceVariant,
            selectedContainerColor = colors.primary.copy(alpha = 0.16f),
            selectedLabelColor = colors.primary,
        ),
    )
}

@Composable
private fun CinemetaGrid(
    items: List<Anime>,
    hasMore: Boolean,
    gridState: LazyGridState,
    onOpenAnime: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        modifier = modifier.fillMaxSize(),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(
            items = items,
            key = { anime -> anime.id },
            contentType = { "poster" },
        ) { anime ->
            AnimeCard(
                anime = anime,
                onClick = rememberAnimeClick(anime.id, onOpenAnime),
            )
        }

        if (hasMore) {
            item(
                key = "load-more",
                span = { GridItemSpan(maxLineSpan) },
                contentType = "loading",
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                }
            }
        }
    }
}
