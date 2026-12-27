package com.animo.app.ui.favorites

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.Anime
import com.animo.app.ui.common.AnimeCard
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.rememberAnimeClick
import com.animo.app.ui.library.ListChip
import com.animo.app.ui.shell.AnimoTopBar
import kotlinx.coroutines.launch

/** Every hearted title, newest first or A–Z. */
@Composable
fun FavoritesScreen(
    onOpenDrawer: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val flow = remember { ServiceLocator.favorites.observeFavorites() }
    val favorites: List<Anime>? by flow.collectAsState(initial = null)

    Column(modifier.fillMaxSize()) {
        AnimoTopBar(
            title = stringResource(R.string.ui_favorites_title),
            onOpenDrawer = onOpenDrawer,
        )
        val list = favorites ?: return@Column
        if (list.isEmpty()) {
            EmptyState(
                title = stringResource(R.string.ui_favorites_empty_title),
                body = stringResource(R.string.ui_favorites_empty_body),
                icon = Icons.Rounded.FavoriteBorder,
                actionLabel = stringResource(R.string.browse_library_empty_action),
                onAction = onBrowse,
            )
            return@Column
        }
        var alphabetical by rememberSaveable { mutableStateOf(false) }
        val gridState = rememberLazyGridState()
        val scope = rememberCoroutineScope()
        val sorted = remember(list, alphabetical) {
            if (alphabetical) list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }) else list
        }
        val select: (Boolean) -> Unit = { value ->
            alphabetical = value
            // Keyed items would otherwise keep the old first title in view after a re-sort.
            scope.launch { gridState.scrollToItem(0) }
        }
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ListChip(
                label = stringResource(R.string.lists_sort_all),
                selected = !alphabetical,
                onClick = { select(false) },
            )
            ListChip(
                label = stringResource(R.string.lists_sort_az),
                selected = alphabetical,
                onClick = { select(true) },
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(sorted, key = { it.id }) { anime ->
                AnimeCard(
                    anime = anime,
                    onClick = rememberAnimeClick(anime.id, onOpenAnime),
                    modifier = Modifier.animateItem(
                        fadeInSpec = tween(220),
                        fadeOutSpec = tween(160),
                    ),
                    titleLines = 1,
                )
            }
        }
    }
}
