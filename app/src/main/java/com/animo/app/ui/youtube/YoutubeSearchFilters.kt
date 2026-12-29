package com.animo.app.ui.youtube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.youtube.YoutubeSearchDuration
import com.animo.app.youtube.YoutubeSearchFeature
import com.animo.app.youtube.YoutubeSearchFilters
import com.animo.app.youtube.YoutubeSearchSort
import com.animo.app.youtube.YoutubeSearchType
import com.animo.app.youtube.YoutubeUploadDate

/**
 * The YouTube-style filter chip rail under the search box: Sort, Upload date, Type, Duration,
 * Features and — once anything is narrowed — Clear filters. Every chip opens a dropdown menu
 * with radio rows; Features multi-selects with checkboxes.
 */
@Composable
internal fun YoutubeSearchFilterRow(
    filters: YoutubeSearchFilters,
    onFiltersChange: (YoutubeSearchFilters) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "filter-sort") {
            FilterMenuChip(
                label = if (filters.sort == YoutubeSearchSort.RELEVANCE) {
                    stringResource(R.string.ui_youtube_filter_sort)
                } else {
                    sortLabel(filters.sort)
                },
                selected = filters.sort != YoutubeSearchSort.RELEVANCE,
                options = YoutubeSearchSort.entries,
                current = filters.sort,
                optionLabel = { sortLabel(it) },
                onSelect = { onFiltersChange(filters.copy(sort = it)) },
            )
        }
        item(key = "filter-upload-date") {
            FilterMenuChip(
                label = if (filters.uploadDate == YoutubeUploadDate.ANY) {
                    stringResource(R.string.ui_youtube_filter_upload_date)
                } else {
                    uploadDateLabel(filters.uploadDate)
                },
                selected = filters.uploadDate != YoutubeUploadDate.ANY,
                options = YoutubeUploadDate.entries,
                current = filters.uploadDate,
                optionLabel = { uploadDateLabel(it) },
                onSelect = { onFiltersChange(filters.copy(uploadDate = it)) },
            )
        }
        item(key = "filter-type") {
            FilterMenuChip(
                label = if (filters.type == YoutubeSearchType.VIDEO) {
                    stringResource(R.string.ui_youtube_filter_type)
                } else {
                    searchTypeLabel(filters.type)
                },
                selected = filters.type != YoutubeSearchType.VIDEO,
                options = YoutubeSearchType.entries,
                current = filters.type,
                optionLabel = { searchTypeLabel(it) },
                onSelect = { onFiltersChange(filters.copy(type = it)) },
            )
        }
        item(key = "filter-duration") {
            FilterMenuChip(
                label = if (filters.duration == YoutubeSearchDuration.ANY) {
                    stringResource(R.string.ui_youtube_filter_duration)
                } else {
                    durationLabel(filters.duration)
                },
                selected = filters.duration != YoutubeSearchDuration.ANY,
                options = YoutubeSearchDuration.entries,
                current = filters.duration,
                optionLabel = { durationLabel(it) },
                onSelect = { onFiltersChange(filters.copy(duration = it)) },
            )
        }
        item(key = "filter-features") {
            FeatureFilterChip(
                filters = filters,
                onFiltersChange = onFiltersChange,
            )
        }
        if (!filters.isDefault) {
            item(key = "filter-clear") {
                FilterChip(
                    selected = false,
                    onClick = onReset,
                    label = { Text(stringResource(R.string.ui_youtube_filter_clear)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }
    }
}

/** One single-choice filter: a chip that reads its current value and opens a radio menu. */
@Composable
private fun <T> FilterMenuChip(
    label: String,
    selected: Boolean,
    options: List<T>,
    current: T,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected,
            onClick = { expanded = true },
            label = { Text(label, maxLines = 1) },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    leadingIcon = {
                        RadioButton(selected = option == current, onClick = null)
                    },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

/** Features: a chip that opens a multi-select checklist of the available filters. */
@Composable
private fun FeatureFilterChip(
    filters: YoutubeSearchFilters,
    onFiltersChange: (YoutubeSearchFilters) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val count = filters.features.size
    Box {
        FilterChip(
            selected = count > 0,
            onClick = { expanded = true },
            label = {
                Text(
                    text = if (count > 0) {
                        stringResource(R.string.ui_youtube_filter_features_count, count)
                    } else {
                        stringResource(R.string.ui_youtube_filter_features)
                    },
                    maxLines = 1,
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            YoutubeSearchFeature.entries.forEach { feature ->
                val on = feature in filters.features
                DropdownMenuItem(
                    text = {
                        Text(
                            text = featureLabel(feature),
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    leadingIcon = {
                        Checkbox(checked = on, onCheckedChange = null)
                    },
                    onClick = {
                        val next = if (on) filters.features - feature else filters.features + feature
                        onFiltersChange(filters.copy(features = next))
                    },
                )
            }
        }
    }
}

@Composable
private fun sortLabel(sort: YoutubeSearchSort): String = stringResource(
    when (sort) {
        YoutubeSearchSort.RELEVANCE -> R.string.ui_youtube_sort_relevance
        YoutubeSearchSort.RATING -> R.string.ui_youtube_sort_rating
        YoutubeSearchSort.UPLOAD_DATE -> R.string.ui_youtube_sort_upload_date
        YoutubeSearchSort.VIEW_COUNT -> R.string.ui_youtube_sort_view_count
    },
)

@Composable
private fun uploadDateLabel(date: YoutubeUploadDate): String = stringResource(
    when (date) {
        YoutubeUploadDate.ANY -> R.string.ui_youtube_date_any
        YoutubeUploadDate.LAST_HOUR -> R.string.ui_youtube_date_hour
        YoutubeUploadDate.TODAY -> R.string.ui_youtube_date_today
        YoutubeUploadDate.LAST_WEEK -> R.string.ui_youtube_date_week
        YoutubeUploadDate.LAST_MONTH -> R.string.ui_youtube_date_month
        YoutubeUploadDate.LAST_YEAR -> R.string.ui_youtube_date_year
    },
)

@Composable
private fun searchTypeLabel(type: YoutubeSearchType): String = stringResource(
    when (type) {
        YoutubeSearchType.VIDEO -> R.string.ui_youtube_type_video
        YoutubeSearchType.CHANNEL -> R.string.ui_youtube_type_channel
        YoutubeSearchType.PLAYLIST -> R.string.ui_youtube_type_playlist
        YoutubeSearchType.MOVIE -> R.string.ui_youtube_type_movie
    },
)

@Composable
private fun durationLabel(duration: YoutubeSearchDuration): String = stringResource(
    when (duration) {
        YoutubeSearchDuration.ANY -> R.string.ui_youtube_duration_any
        YoutubeSearchDuration.SHORT -> R.string.ui_youtube_duration_short
        YoutubeSearchDuration.MEDIUM -> R.string.ui_youtube_duration_medium
        YoutubeSearchDuration.LONG -> R.string.ui_youtube_duration_long
    },
)

@Composable
private fun featureLabel(feature: YoutubeSearchFeature): String = stringResource(
    when (feature) {
        YoutubeSearchFeature.LIVE -> R.string.ui_youtube_feature_live
        YoutubeSearchFeature.FOUR_K -> R.string.ui_youtube_feature_4k
        YoutubeSearchFeature.HD -> R.string.ui_youtube_feature_hd
        YoutubeSearchFeature.SUBTITLES -> R.string.ui_youtube_feature_subtitles
        YoutubeSearchFeature.CREATIVE_COMMONS -> R.string.ui_youtube_feature_cc
        YoutubeSearchFeature.THREE_SIXTY -> R.string.ui_youtube_feature_360
        YoutubeSearchFeature.HDR -> R.string.ui_youtube_feature_hdr
        YoutubeSearchFeature.VR180 -> R.string.ui_youtube_feature_vr180
    },
)
