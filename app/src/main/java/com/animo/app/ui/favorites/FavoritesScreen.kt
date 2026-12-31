package com.animo.app.ui.favorites

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.Anime
import com.animo.app.ui.common.AnimeCard
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ListSelectionBar
import com.animo.app.ui.common.SearchField
import com.animo.app.ui.library.ListChip
import com.animo.app.ui.shell.AnimoTopBar
import kotlinx.coroutines.launch

/** Selected anime ids survive rotation. */
private val favoriteSelectionSaver = listSaver<Set<Int>, Int>(
    save = { it.toList() },
    restore = { it.toSet() },
)

private enum class FavoritesSort { Recent, Az }

/**
 * Every hearted title: newest first or A–Z, searchable, and long-press selectable to remove several
 * at once (with Undo). Removal asks for confirmation first.
 */
@Composable
fun FavoritesScreen(
    onOpenDrawer: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val repository = remember { ServiceLocator.favorites }
    val flow = remember { repository.observeFavorites() }
    val favorites: List<Anime>? by flow.collectAsState(initial = null)

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val removedMessage = stringResource(R.string.lists_favorites_removed)
    val undoLabel = stringResource(R.string.lists_undo)

    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf(FavoritesSort.Recent) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable(stateSaver = favoriteSelectionSaver) {
        mutableStateOf(emptySet<Int>())
    }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }

    val exitSelection: () -> Unit = {
        selecting = false
        selected = emptySet()
    }
    BackHandler(enabled = selecting) { exitSelection() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            val list = favorites
            if (selecting) {
                val allSelected = list != null && list.isNotEmpty() && selected.size == list.size
                ListSelectionBar(
                    count = selected.size,
                    allSelected = allSelected,
                    onCancel = exitSelection,
                    onToggleAll = {
                        selected = if (allSelected) {
                            emptySet()
                        } else {
                            list.orEmpty().map { it.id }.toSet()
                        }
                    },
                    onRemove = { confirmRemove = true },
                )
            } else {
                AnimoTopBar(
                    title = stringResource(R.string.ui_favorites_title),
                    onOpenDrawer = onOpenDrawer,
                )
            }

            if (list == null) return@Column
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

            val visible = remember(list, query, sort) {
                val needle = query.trim()
                val filtered = if (needle.isEmpty()) {
                    list
                } else {
                    list.filter { it.title.contains(needle, ignoreCase = true) }
                }
                when (sort) {
                    FavoritesSort.Recent -> filtered
                    FavoritesSort.Az -> filtered.sortedWith { a, b ->
                        String.CASE_INSENSITIVE_ORDER.compare(a.title, b.title)
                    }
                }
            }

            val gridState = rememberLazyGridState()
            val selectSort: (FavoritesSort) -> Unit = { value ->
                sort = value
                // Keyed items would otherwise keep the old first title in view after a re-sort.
                scope.launch { gridState.scrollToItem(0) }
            }
            // Typing in the search box narrows the grid; show matches from the top.
            LaunchedEffect(query) {
                if (query.isNotEmpty()) scope.launch { gridState.scrollToItem(0) }
            }

            SearchField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = stringResource(R.string.lists_favorites_search),
            )

            Row(
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ListChip(
                    label = stringResource(R.string.lists_favorites_sort_recent),
                    selected = sort == FavoritesSort.Recent,
                    onClick = { selectSort(FavoritesSort.Recent) },
                )
                ListChip(
                    label = stringResource(R.string.lists_sort_az),
                    selected = sort == FavoritesSort.Az,
                    onClick = { selectSort(FavoritesSort.Az) },
                )
            }

            if (visible.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.lists_favorites_no_match_title),
                    body = stringResource(R.string.lists_favorites_no_match_body),
                    icon = Icons.Rounded.FavoriteBorder,
                )
                return@Column
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(visible, key = { it.id }) { anime ->
                    val toggle: () -> Unit = {
                        selected = if (anime.id in selected) selected - anime.id else selected + anime.id
                    }
                    AnimeCard(
                        anime = anime,
                        onClick = {
                            if (selecting) toggle() else onOpenAnime(anime.id)
                        },
                        onLongClick = {
                            if (selecting) {
                                toggle()
                            } else {
                                selecting = true
                                selected = setOf(anime.id)
                            }
                        },
                        selected = selecting && anime.id in selected,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(220),
                            fadeOutSpec = tween(160),
                        ),
                        titleLines = 1,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        )
    }

    if (confirmRemove) {
        val list = favorites.orEmpty()
        // Grid order, so Undo restores the "Recently added" order as it was.
        val targets = list.filter { it.id in selected }.map { it.id }
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = {
                Text(pluralStringResource(R.plurals.lists_remove_favorites_title, targets.size, targets.size))
            },
            text = { Text(stringResource(R.string.lists_remove_favorites_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        exitSelection()
                        if (targets.isEmpty()) return@TextButton
                        scope.launch {
                            repository.remove(targets)
                            val result = snackbarHostState.showSnackbar(
                                message = removedMessage,
                                actionLabel = undoLabel,
                                duration = SnackbarDuration.Short,
                            )
                            if (result == SnackbarResult.ActionPerformed) repository.restore(targets)
                        }
                    },
                ) {
                    Text(stringResource(R.string.lists_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = false }) {
                    Text(stringResource(R.string.lists_cancel))
                }
            },
        )
    }
}
