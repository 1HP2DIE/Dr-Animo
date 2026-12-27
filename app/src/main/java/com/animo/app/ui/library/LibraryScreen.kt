package com.animo.app.ui.library

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.util.Locale
import kotlinx.coroutines.launch
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.domain.repo.HistoryEntry
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.LocalAppContainerOrNull
import com.animo.app.ui.UiState
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.common.PillBadge
import com.animo.app.ui.common.PosterGridSkeleton
import com.animo.app.ui.common.PreviewData
import com.animo.app.ui.common.SectionHeader
import com.animo.app.ui.common.initials
import com.animo.app.ui.shell.AnimoTopBar
import com.animo.app.ui.theme.AnimoPalette
import com.animo.app.ui.theme.AnimoTheme

/**
 * Library: "Watching" resume list and "History", both derived from progress rows.
 *
 * Read-only by design — there is deliberately no "remove from history" affordance here.
 */
@Composable
fun LibraryScreen(
    modifier: Modifier = Modifier,
    onOpenAnime: (Int) -> Unit = {},
    onResume: (animeId: Int, episodeId: Long, audio: AudioTrack) -> Unit = { _, _, _ -> },
    onBrowse: () -> Unit = {},
    onOpenDrawer: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val factory = remember(container) { libraryViewModelFactory(container.animeRepository) }
    val viewModel: LibraryViewModel = viewModel(factory = factory)

    val state by viewModel.state.collectAsStateWithLifecycle()
    val resolving by viewModel.resolving.collectAsStateWithLifecycle()

    val currentOnOpenAnime by rememberUpdatedState(onOpenAnime)
    val currentOnResume by rememberUpdatedState(onResume)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is LibraryEvent.Resume -> currentOnResume(event.animeId, event.episodeId, event.audio)
                is LibraryEvent.OpenDetail -> currentOnOpenAnime(event.animeId)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        AnimoTopBar(
            title = stringResource(R.string.ui_tab_library),
            onOpenDrawer = onOpenDrawer,
        )
        Box(modifier = Modifier.fillMaxSize()) {
            when (val current = state) {
                UiState.Loading -> PosterGridSkeleton()
                UiState.Empty -> LibraryEmptyState(onBrowse)
                is UiState.Error -> ErrorState(message = current.message)
                is UiState.Content -> LibraryContent(
                    model = current.data,
                    resolving = resolving,
                    onResume = { anime -> viewModel.resume(anime) },
                    onResumeHistory = { entry -> viewModel.resumeHistory(entry) },
                    onOpenAnime = onOpenAnime,
                    onBrowse = onBrowse,
                )
            }
        }
    }
}

@Composable
private fun LibraryEmptyState(onBrowse: () -> Unit) {
    EmptyState(
        title = stringResource(R.string.browse_library_empty_title),
        body = stringResource(R.string.browse_library_empty_body),
        icon = Icons.Rounded.VideoLibrary,
        actionLabel = stringResource(R.string.browse_library_empty_action),
        onAction = onBrowse,
    )
}

private enum class LibraryTab { Watching, History }

@Composable
private fun LibraryContent(
    model: LibraryUiModel,
    resolving: Int?,
    onResume: (Anime) -> Unit,
    onResumeHistory: (HistoryEntry) -> Unit,
    onOpenAnime: (Int) -> Unit,
    onBrowse: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(LibraryTab.Watching) }
    // One scroll position per tab, so switching chips does not carry an offset across.
    val watchingState = rememberLazyListState()
    val historyState = rememberLazyListState()
    // History is newest first, so the first entry of a series is the episode it would resume.
    val latest = remember(model.history) {
        model.history.distinctBy { it.animeId }.associateBy { it.animeId }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ListChip(
                label = stringResource(R.string.lists_tab_watching),
                selected = tab == LibraryTab.Watching,
                onClick = { tab = LibraryTab.Watching },
            )
            ListChip(
                label = stringResource(R.string.browse_library_history),
                selected = tab == LibraryTab.History,
                onClick = { tab = LibraryTab.History },
            )
        }

        when (tab) {
            LibraryTab.Watching -> if (model.continueWatching.isEmpty()) {
                LibraryEmptyState(onBrowse)
            } else {
                LazyColumn(
                    state = watchingState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(
                        items = model.continueWatching,
                        key = { anime -> "continue-${anime.id}" },
                        contentType = { "continue" },
                    ) { anime ->
                        WatchingRow(
                            anime = anime,
                            entry = latest[anime.id],
                            busy = resolving == anime.id,
                            onClick = { onResume(anime) },
                        )
                    }
                }
            }

            LibraryTab.History -> LazyColumn(
                state = historyState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (model.history.isNotEmpty()) {
                    item(key = "history-header", contentType = "header") {
                        SectionHeader(
                            title = stringResource(R.string.browse_library_history),
                            subtitle = stringResource(R.string.browse_library_history_count, model.history.size),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }

                    items(
                        items = model.history,
                        key = { entry -> "history-${entry.episodeId}" },
                        contentType = { "history" },
                    ) { entry ->
                        HistoryRowItem(
                            entry = entry,
                            busy = resolving == entry.animeId,
                            onClick = { onResumeHistory(entry) },
                        )
                    }
                }

                item(key = "all-header", contentType = "header") {
                    SectionHeader(
                        title = stringResource(R.string.browse_library_all),
                        subtitle = stringResource(R.string.browse_library_count, model.watched.size),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }

                items(
                    items = model.watched,
                    key = { anime -> "watched-${anime.id}" },
                    contentType = { "watched" },
                ) { anime ->
                    WatchedRow(
                        anime = anime,
                        onClick = { onOpenAnime(anime.id) },
                    )
                }
            }
        }
    }
}

/** Artwork, title, "E4 · 13 min left" and a progress bar; [entry] is `null` when nothing is stored. */
@Composable
private fun WatchingRow(
    anime: Anime,
    entry: HistoryEntry?,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val container = LocalAppContainerOrNull.current
    val scope = rememberCoroutineScope()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !busy, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 128.dp, height = 76.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = anime.initials(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            val art = anime.background.ifBlank { anime.poster }
            if (art.isNotBlank()) {
                AsyncImage(
                    model = art,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                    // Same poster recovery the cards do for a dead catalogue image.
                    onError = {
                        if (container != null && !anime.imdbId.isNullOrBlank()) {
                            scope.launch { container.resolvePoster(anime) }
                        }
                    },
                )
            }
            if (busy) {
                val label = stringResource(R.string.browse_library_resuming)
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
                        .semantics { contentDescription = label },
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

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = anime.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry != null) {
                val episode = entry.episodeNumber.takeIf { it > 0 }?.let { "E$it" }
                val timeLeft = if (entry.durationMs > 0L) {
                    val remainingMs = (entry.durationMs - entry.positionMs).coerceAtLeast(0L)
                    stringResource(R.string.lists_minutes_left, ((remainingMs + 59_999L) / 60_000L).toInt())
                } else {
                    null
                }
                val meta = listOfNotNull(episode, timeLeft).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                entry.fraction?.let { fraction -> ProgressBar(fraction) }
            }
        }
    }
}

@Composable
private fun ProgressBar(fraction: Float) {
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
        gapSize = 0.dp,
        drawStopIndicator = {},
    )
}

/** Poster thumb + title + meta, the "history" shape — dense enough to scan, no art-heavy card. */
@Composable
private fun WatchedRow(
    anime: Anime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.browse_library_open, anime.title)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .width(46.dp)
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(8.dp))
                .background(AnimoPalette.posterPlaceholder),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = anime.initials(),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            if (anime.poster.isNotBlank()) {
                AsyncImage(
                    model = anime.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = anime.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                anime.year?.let { year -> PillBadge(text = year.toString()) }
                anime.type.takeIf { it.isNotBlank() }?.let { type -> PillBadge(text = type) }
                if (anime.episodeCount > 0) {
                    PillBadge(
                        text = stringResource(R.string.label_episodes_count, anime.episodeCount),
                    )
                }
            }
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(2.dp))
    }
}

@Preview(name = "Library", showBackground = true, backgroundColor = 0xFF0D1113, widthDp = 390, heightDp = 800)
@Composable
private fun LibraryPreview() {
    AnimoTheme {
        LibraryContent(
            model = LibraryUiModel(
                continueWatching = listOf(
                    PreviewData.anime,
                    PreviewData.anime.copy(id = 2, title = "One Piece", poster = ""),
                ),
                watched = listOf(
                    PreviewData.anime,
                    PreviewData.anime.copy(id = 2, title = "One Piece", poster = "", year = 1999),
                    PreviewData.anime.copy(id = 3, title = "Mushishi", poster = "", year = 2005),
                ),
            ),
            resolving = null,
            onResume = {},
            onResumeHistory = {},
            onOpenAnime = {},
            onBrowse = {},
        )
    }
}

/**
 * One watched episode: which episode, how far, and when.
 *
 * The bar is the point of this row — the continue rail can only show one episode per series, so a
 * viewer who watched three of them had no way to see where each one stopped.
 */
@Composable
private fun HistoryRowItem(
    entry: HistoryEntry,
    busy: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = !busy, onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 54.dp, height = 74.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (entry.poster.isNotBlank()) {
                AsyncImage(
                    model = entry.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = entry.animeTitle.take(1).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.animeTitle,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = buildString {
                    if (entry.episodeNumber > 0) append("E${entry.episodeNumber}")
                    if (entry.episodeTitle.isNotBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(entry.episodeTitle)
                    }
                }.ifBlank { stringResource(R.string.browse_library_history_unknown_episode) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            entry.fraction?.let { fraction ->
                ProgressBar(fraction)
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text = buildString {
                    if (entry.durationMs > 0L) {
                        append(formatClock(entry.positionMs))
                        append(" / ")
                        append(formatClock(entry.durationMs))
                        entry.fraction?.let { append(" · ") }
                    } else if (entry.positionMs > 0L) {
                        append(formatClock(entry.positionMs))
                        append(" · ")
                    }
                    append(relativeAge(entry.updatedAtMs))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** `12:34`, or `1:02:03` past an hour. */
private fun formatClock(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/** "3 days ago" — composed once per row; a stale hint is cheaper than a ticking clock. */
private fun relativeAge(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    if (System.currentTimeMillis() - epochMs < 60_000L) return "just now"
    return DateUtils.getRelativeTimeSpanString(
        epochMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()
}
