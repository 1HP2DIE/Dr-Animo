package com.animo.app.ui.detail

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.domain.model.Episode
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.download.DownloadEntry
import com.animo.app.ui.common.PreviewData
import com.animo.app.ui.common.displayTitle
import com.animo.app.ui.common.isPlayable
import com.animo.app.ui.theme.AnimoTheme
import kotlin.math.ceil
import kotlin.math.roundToInt

private val RowShape = RoundedCornerShape(12.dp)

/**
 * One compact episode row: number, title, how far the viewer got, and its download button — or, in
 * selection mode, a checkbox.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EpisodeRow(
    episode: Episode,
    progress: EpisodeProgress?,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: () -> Unit = {},
    /** Set only when this episode plays a different track than the one picked for the page. */
    otherAudioLabel: String? = null,
    /** `null` outside selection mode. */
    selected: Boolean? = null,
    download: DownloadEntry? = null,
    onDownload: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val playable = episode.isPlayable()
    val fraction = progress?.fraction
    val watched = progress?.isWatched == true
    val partial = fraction.takeUnless { watched }
    val dimmed = watched && !isCurrent
    val stateText = when {
        watched -> stringResource(R.string.ui_detail_episodes_state_watched, episode.number)
        fraction != null -> stringResource(
            R.string.ui_detail_episodes_state_progress,
            episode.number,
            (fraction * 100f).roundToInt(),
        )
        else -> stringResource(R.string.ui_detail_episodes_state_unplayed, episode.number)
    }
    val actionsLabel = stringResource(R.string.ui_detail_actions_label)
    val textColor = when {
        !playable -> colors.onSurfaceVariant.copy(alpha = 0.55f)
        dimmed -> colors.onSurfaceVariant
        else -> colors.onSurface
    }
    val interaction = if (selected == null) {
        // Long press works on every row; a tap only on one that can be played.
        Modifier.combinedClickable(
            onClick = { if (playable) onClick() },
            onLongClickLabel = actionsLabel,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onClick() })
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RowShape)
            .background(if (isCurrent || selected == true) colors.primary.copy(alpha = 0.10f) else Color.Transparent)
            .then(interaction)
            .semantics { stateDescription = stateText }
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (selected != null) {
            Checkbox(checked = selected, onCheckedChange = null)
        }
        Text(
            text = episode.number.toString(),
            modifier = Modifier.widthIn(min = 28.dp),
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
            color = if (isCurrent) colors.primary else textColor,
            maxLines = 1,
        )

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = episode.displayTitle(),
                style = MaterialTheme.typography.titleSmall,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (partial != null || otherAudioLabel != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (partial != null) {
                        Box(
                            Modifier
                                .width(96.dp)
                                .height(if (isCurrent) 4.dp else 2.dp)
                                .clip(CircleShape)
                                .background(colors.onSurface.copy(alpha = 0.10f)),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(partial)
                                    .height(4.dp)
                                    .background(colors.primary),
                            )
                        }
                        // A fraction implies a known duration.
                        if (isCurrent && progress != null) {
                            val minutes = ceil((progress.durationMs - progress.positionMs) / 60_000.0).toInt()
                            Text(
                                text = stringResource(R.string.ui_detail_minutes_left, minutes.coerceAtLeast(1)),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.primary,
                                maxLines = 1,
                            )
                        }
                    }
                    if (otherAudioLabel != null) {
                        Text(
                            text = otherAudioLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (watched) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
        if (selected == null && playable && onDownload != null) {
            EpisodeDownloadButton(
                episodeNumber = episode.number,
                entry = download,
                onClick = onDownload,
            )
        }
    }
}

/** Season filter chips above the episode list: `S1`, `S2` … Only shown when there is more than one season. */
@Composable
internal fun SeasonChips(
    seasons: List<Int>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(seasons.size) { position ->
            val season = seasons[position]
            val seasonLabel = stringResource(R.string.ui_detail_season, season)
            FilterChip(
                selected = season == selected,
                onClick = { onSelect(season) },
                label = { Text("S$season") },
                shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = colors.primary,
                    selectedLabelColor = colors.onPrimary,
                ),
                modifier = Modifier.semantics { contentDescription = seasonLabel },
            )
        }
    }
}

/** Range chips, jump field and sort toggle; all only when there is more than one range. */
@Composable
internal fun EpisodeControls(
    ranges: List<EpisodeRange>,
    selectedRange: Int,
    newestFirst: Boolean,
    showJumpAndSort: Boolean,
    onSelectRange: (Int) -> Unit,
    onToggleSort: () -> Unit,
    /** Returns false when there is no such episode. */
    onJump: (Int) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val ranged = ranges.size > 1
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (ranged) {
            val order = if (newestFirst) ranges.indices.reversed().toList() else ranges.indices.toList()
            val chips = rememberLazyListState()
            LaunchedEffect(selectedRange, newestFirst) {
                // One chip of context before the selected one.
                chips.scrollToItem((order.indexOf(selectedRange) - 1).coerceAtLeast(0))
            }
            LazyRow(
                state = chips,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(order.size) { position ->
                    val index = order[position]
                    FilterChip(
                        selected = index == selectedRange,
                        onClick = { onSelectRange(index) },
                        label = {
                            Text(
                                stringResource(
                                    R.string.ui_detail_range,
                                    ranges[index].firstNumber,
                                    ranges[index].lastNumber,
                                ),
                            )
                        },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = colors.primary,
                            selectedLabelColor = colors.onPrimary,
                        ),
                    )
                }
            }
        }
        if (showJumpAndSort && ranged) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                JumpField(onJump, Modifier.weight(1f))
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
        }
    }
}

@Composable
private fun JumpField(onJump: (Int) -> Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    var missing by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(R.string.ui_detail_jump_label)
    Column(modifier) {
        BasicTextField(
            value = text,
            onValueChange = { value ->
                text = value.filter(Char::isDigit).take(6)
                missing = false
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
                onGo = {
                    val number = text.toIntOrNull() ?: return@KeyboardActions
                    if (onJump(number)) {
                        text = ""
                        focus.clearFocus()
                    } else {
                        missing = true
                    }
                },
            ),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            decorationBox = { field ->
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RowShape)
                        .background(colors.surfaceContainerHigh)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = stringResource(R.string.ui_detail_jump_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    field()
                }
            },
        )
        if (missing) {
            Text(
                text = stringResource(R.string.ui_detail_jump_not_found, text),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** The long-press menu of one episode. Every action closes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EpisodeActionsSheet(
    episode: Episode,
    watched: Boolean,
    canDownloadNext: Boolean,
    onToggleWatched: () -> Unit,
    onMarkUpTo: () -> Unit,
    onDownloadNext: () -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text(
                text = stringResource(R.string.ui_detail_actions_title, episode.number, episode.displayTitle()),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            val action: @Composable (Int, () -> Unit) -> Unit = { label, run ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            run()
                            onDismiss()
                        }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            action(
                if (watched) R.string.ui_detail_mark_unwatched else R.string.ui_detail_mark_watched,
                onToggleWatched,
            )
            action(R.string.ui_detail_mark_up_to, onMarkUpTo)
            if (canDownloadNext) action(R.string.ui_detail_download_next, onDownloadNext)
            action(R.string.ui_detail_select_episodes, onSelect)
        }
    }
}

@Composable
internal fun SelectionTopBar(
    count: Int,
    onCancel: () -> Unit,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onCancel) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.ui_detail_selection_cancel),
                tint = colors.onSurface,
            )
        }
        Text(
            text = stringResource(R.string.ui_detail_selected, count),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onSelectAll) {
            Text(stringResource(R.string.ui_detail_select_all))
        }
    }
}

@Composable
internal fun SelectionBottomBar(
    watchedEnabled: Boolean,
    downloadCount: Int,
    onMarkWatched: () -> Unit,
    onDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = onMarkWatched,
            enabled = watchedEnabled,
            modifier = Modifier.height(48.dp),
        ) {
            Text(stringResource(R.string.ui_detail_selection_watched))
        }
        Button(
            onClick = onDownload,
            enabled = downloadCount > 0,
            modifier = Modifier.weight(1f).height(48.dp),
        ) {
            Text(stringResource(R.string.ui_detail_selection_download, downloadCount))
        }
    }
}

/**
 * Preview only — every value is a literal, so it composes without a container, a ViewModel or Room.
 */
@Preview(name = "EpisodeRow", showBackground = true, backgroundColor = 0xFF0D1113, widthDp = 360)
@Composable
private fun EpisodeRowPreview() {
    AnimoTheme {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            EpisodeRow(
                episode = PreviewData.episode,
                progress = EpisodeProgress(positionMs = 320_000L, durationMs = 1_440_000L),
                isCurrent = true,
                onClick = {},
            )
            EpisodeRow(
                episode = PreviewData.episode.copy(id = 7L, number = 13, title = ""),
                progress = EpisodeProgress(positionMs = 1_410_000L, durationMs = 1_440_000L),
                isCurrent = false,
                onClick = {},
            )
            EpisodeRow(
                episode = PreviewData.episode.copy(id = 8L, number = 1042, subUrl = null, dubUrl = "dub"),
                progress = null,
                isCurrent = false,
                otherAudioLabel = "Dub",
                selected = true,
                onClick = {},
            )
        }
    }
}
