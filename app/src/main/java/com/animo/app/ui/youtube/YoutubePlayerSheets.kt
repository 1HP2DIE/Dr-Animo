package com.animo.app.ui.youtube

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.animo.app.R
import com.animo.app.ui.player.SleepTimerState
import com.animo.app.youtube.YoutubeCaptionTrack
import kotlin.math.roundToInt

/** Which settings pane is open over the player; the main sheet mirrors YouTube's gear menu. */
internal enum class YoutubeSheet { NONE, MAIN, QUALITY, SPEED, CAPTIONS, MORE, SLEEP }

/** Callbacks for every sheet row, bundled so the sheet composables stay readable. */
internal class YoutubeSheetActions(
    val onSheetChange: (YoutubeSheet) -> Unit,
    val onDismiss: () -> Unit,
    val onSelectQuality: (Int?) -> Unit,
    val onSpeedChange: (Float) -> Unit,
    val onToggleBackgroundPlay: () -> Unit,
    val onSelectSleep: (Int?) -> Unit,
    val onSelectCaption: (YoutubeCaptionTrack?) -> Unit,
    val onToggleAutoplay: (Boolean) -> Unit,
    val onToggleRepeat: (Boolean) -> Unit,
    val onToggleShuffle: (Boolean) -> Unit,
    val onToggleCaptionsWhenMuted: (Boolean) -> Unit,
    val onToggleAudioOnly: () -> Unit,
    val onEnterPip: () -> Unit,
    val onLock: () -> Unit,
)

/** Sleep choices in the YouTube sheet: off, minute presets, 1 hour, end of video (0). */
private val YoutubeSleepMinutes = listOf(10, 15, 20, 30, 45, 60, 0)

/**
 * Renders the open settings pane: a bottom sheet in portrait, the same list as a 400dp centred
 * dialog in landscape, where a bottom sheet would cover the video.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeSettingsHost(
    sheet: YoutubeSheet,
    landscape: Boolean,
    state: YoutubePlayerUiState,
    speed: Float,
    backgroundPlay: Boolean,
    sleepTimer: SleepTimerState,
    actions: YoutubeSheetActions,
) {
    if (sheet == YoutubeSheet.NONE) return
    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            when (sheet) {
                YoutubeSheet.MAIN -> YoutubeMainSheet(state, speed, sleepTimer, actions)
                YoutubeSheet.QUALITY -> YoutubeQualitySheet(state, actions)
                YoutubeSheet.SPEED -> YoutubeSpeedSheet(speed, actions)
                YoutubeSheet.CAPTIONS -> YoutubeCaptionsSheet(state, actions)
                YoutubeSheet.MORE -> YoutubeMoreSheet(state, backgroundPlay, actions)
                YoutubeSheet.SLEEP -> YoutubeSleepSheet(sleepTimer, actions)
                YoutubeSheet.NONE -> Unit
            }
        }
    }
    if (landscape) {
        Dialog(onDismissRequest = actions.onDismiss) {
            Surface(
                modifier = Modifier.width(400.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
            ) {
                body()
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = actions.onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Box(Modifier.navigationBarsPadding()) { body() }
        }
    }
}

@Composable
private fun YoutubeMainSheet(
    state: YoutubePlayerUiState,
    speed: Float,
    sleepTimer: SleepTimerState,
    actions: YoutubeSheetActions,
) {
    val qualityValue = qualityRowValue(state)
    val captionValue = state.selectedCaptionTrack?.let { captionTrackLabel(it) }
        ?: stringResource(R.string.ui_youtube_player_captions_off)
    val sleepValue = sleepTimer.minutes?.let { sleepLabel(it) }
    SheetActionRow(
        icon = Icons.Rounded.HighQuality,
        title = stringResource(R.string.ui_youtube_player_quality),
        value = qualityValue,
        onClick = { actions.onSheetChange(YoutubeSheet.QUALITY) },
    )
    SheetActionRow(
        icon = Icons.Rounded.Speed,
        title = stringResource(R.string.ui_youtube_player_speed),
        value = formatSpeed(speed),
        onClick = { actions.onSheetChange(YoutubeSheet.SPEED) },
    )
    SheetActionRow(
        icon = Icons.Rounded.Subtitles,
        title = stringResource(R.string.ui_youtube_player_captions),
        value = captionValue,
        onClick = { actions.onSheetChange(YoutubeSheet.CAPTIONS) },
    )
    SheetActionRow(
        icon = Icons.Rounded.Lock,
        title = stringResource(R.string.ui_youtube_player_lock),
        onClick = actions.onLock,
    )
    SheetActionRow(
        icon = Icons.Rounded.MoreHoriz,
        title = stringResource(R.string.ui_youtube_player_more),
        value = sleepValue,
        onClick = { actions.onSheetChange(YoutubeSheet.MORE) },
    )
}

@Composable
private fun YoutubeQualitySheet(state: YoutubePlayerUiState, actions: YoutubeSheetActions) {
    var advanced by remember { mutableStateOf(false) }
    val currentLabel = state.activeQuality?.label
        ?: state.info?.defaultQuality()?.label
        ?: stringResource(R.string.ui_youtube_player_auto)
    SubSheetHeader(
        title = stringResource(R.string.ui_youtube_player_quality_header, currentLabel),
        onBack = { actions.onSheetChange(YoutubeSheet.MAIN) },
    )
    val highest = state.qualities.firstOrNull()?.height
    val saver = state.qualities.lastOrNull { it.height <= 480 }?.height
        ?: state.qualities.lastOrNull()?.height
    SheetRadioRow(
        title = stringResource(R.string.ui_youtube_player_quality_auto_recommended),
        subtitle = stringResource(R.string.ui_youtube_player_quality_auto_hint),
        selected = state.selectedHeight == null,
        onClick = { actions.onSelectQuality(null) },
    )
    if (highest != null && highest != state.info?.defaultQuality()?.height) {
        SheetRadioRow(
            title = stringResource(R.string.ui_youtube_player_quality_higher),
            subtitle = stringResource(R.string.ui_youtube_player_quality_higher_hint),
            selected = state.selectedHeight == highest,
            onClick = { actions.onSelectQuality(highest) },
        )
    }
    if (saver != null) {
        SheetRadioRow(
            title = stringResource(R.string.ui_youtube_player_quality_saver),
            subtitle = stringResource(R.string.ui_youtube_player_quality_saver_hint),
            selected = state.selectedHeight == saver,
            onClick = { actions.onSelectQuality(saver) },
        )
    }
    SheetActionRow(
        title = stringResource(R.string.ui_youtube_player_quality_advanced),
        value = stringResource(R.string.ui_youtube_player_quality_advanced_hint),
        showChevron = !advanced,
        onClick = { advanced = !advanced },
    )
    if (advanced) {
        state.qualities.forEach { quality ->
            SheetRadioRow(
                title = quality.label,
                selected = state.selectedHeight == quality.height,
                onClick = { actions.onSelectQuality(quality.height) },
            )
        }
    }
    Text(
        text = stringResource(R.string.ui_youtube_player_quality_footer),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun YoutubeSpeedSheet(speed: Float, actions: YoutubeSheetActions) {
    SubSheetHeader(
        title = stringResource(R.string.ui_youtube_player_speed),
        onBack = { actions.onSheetChange(YoutubeSheet.MAIN) },
    )
    Text(
        text = stringResource(R.string.ui_youtube_player_speed_value, speed),
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 34.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 8.dp),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val decrease = stringResource(R.string.ui_youtube_player_speed_decrease)
        val increase = stringResource(R.string.ui_youtube_player_speed_increase)
        SpeedStepButton(
            icon = Icons.Rounded.Remove,
            contentDescription = decrease,
            onClick = { actions.onSpeedChange(snapSpeed(speed - 0.25f)) },
        )
        Slider(
            value = speed.coerceIn(MinSpeed, MaxSpeed),
            onValueChange = { actions.onSpeedChange(snapSpeed(it)) },
            valueRange = MinSpeed..MaxSpeed,
            modifier = Modifier.weight(1f),
        )
        SpeedStepButton(
            icon = Icons.Rounded.Add,
            contentDescription = increase,
            onClick = { actions.onSpeedChange(snapSpeed(speed + 0.25f)) },
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        SpeedPresets.forEach { option ->
            val selected = kotlin.math.abs(speed - option) < 0.01f
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                    )
                    .clickable { actions.onSpeedChange(option) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = formatSpeed(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (option == 1f) {
                    Text(
                        text = stringResource(R.string.ui_youtube_player_speed_normal),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeedStepButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun YoutubeCaptionsSheet(state: YoutubePlayerUiState, actions: YoutubeSheetActions) {
    SubSheetHeader(
        title = stringResource(R.string.ui_youtube_player_captions),
        onBack = { actions.onSheetChange(YoutubeSheet.MAIN) },
    )
    SheetRadioRow(
        title = stringResource(R.string.ui_youtube_player_captions_off_all),
        selected = state.selectedCaptionTrack == null,
        onClick = { actions.onSelectCaption(null) },
    )
    if (state.captionLoading) {
        Text(
            text = stringResource(R.string.ui_youtube_player_captions_loading),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    if (state.captionTracks.isEmpty() && !state.captionLoading) {
        Text(
            text = stringResource(R.string.ui_youtube_player_captions_none),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
    state.captionTracks.forEach { track ->
        SheetRadioRow(
            title = captionTrackLabel(track),
            selected = state.selectedCaptionTrack == track,
            onClick = { actions.onSelectCaption(track) },
        )
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    SheetSwitchRow(
        title = stringResource(R.string.ui_youtube_player_captions_when_muted),
        checked = state.captionsWhenMuted,
        onToggle = { actions.onToggleCaptionsWhenMuted(!state.captionsWhenMuted) },
    )
}

@Composable
private fun YoutubeMoreSheet(
    state: YoutubePlayerUiState,
    backgroundPlay: Boolean,
    actions: YoutubeSheetActions,
) {
    SubSheetHeader(
        title = stringResource(R.string.ui_youtube_player_more),
        onBack = { actions.onSheetChange(YoutubeSheet.MAIN) },
    )
    SheetSwitchRow(
        icon = Icons.Rounded.Repeat,
        title = stringResource(R.string.ui_youtube_player_loop_video),
        checked = state.repeatVideo,
        onToggle = { actions.onToggleRepeat(!state.repeatVideo) },
    )
    SheetSwitchRow(
        icon = Icons.Rounded.GraphicEq,
        title = stringResource(R.string.ui_youtube_background_play),
        checked = backgroundPlay,
        onToggle = actions.onToggleBackgroundPlay,
    )
    if (!state.local) {
        SheetSwitchRow(
            icon = Icons.Rounded.MusicNote,
            title = stringResource(R.string.ui_youtube_player_music_mode),
            checked = state.audioOnly,
            onToggle = actions.onToggleAudioOnly,
        )
    }
    SheetActionRow(
        icon = Icons.Rounded.PlayArrow,
        title = stringResource(R.string.ui_youtube_player_autoplay),
        onClick = { actions.onToggleAutoplay(!state.autoplay) },
        trailing = {
            Switch(checked = state.autoplay, onCheckedChange = { actions.onToggleAutoplay(it) })
        },
    )
    SheetSwitchRow(
        icon = Icons.Rounded.Shuffle,
        title = stringResource(R.string.ui_youtube_player_shuffle),
        checked = state.shuffleNext,
        onToggle = { actions.onToggleShuffle(!state.shuffleNext) },
    )
    SheetActionRow(
        icon = Icons.Rounded.Bedtime,
        title = stringResource(R.string.ui_youtube_sleep_timer),
        onClick = { actions.onSheetChange(YoutubeSheet.SLEEP) },
    )
    SheetActionRow(
        icon = Icons.Rounded.PictureInPictureAlt,
        title = stringResource(R.string.ui_youtube_player_pip),
        onClick = actions.onEnterPip,
    )
}

@Composable
private fun YoutubeSleepSheet(sleepTimer: SleepTimerState, actions: YoutubeSheetActions) {
    SubSheetHeader(
        title = stringResource(R.string.ui_youtube_sleep_timer),
        onBack = { actions.onSheetChange(YoutubeSheet.MORE) },
    )
    SheetRadioRow(
        title = stringResource(R.string.ui_youtube_sleep_off),
        selected = sleepTimer.minutes == null,
        onClick = { actions.onSelectSleep(null) },
    )
    YoutubeSleepMinutes.forEach { minutes ->
        SheetRadioRow(
            title = sleepLabel(minutes),
            selected = sleepTimer.minutes == minutes,
            subtitle = if (minutes == 0 && sleepTimer.minutes == 0) {
                stringResource(R.string.ui_youtube_sleep_left_end)
            } else {
                null
            },
            onClick = { actions.onSelectSleep(minutes) },
        )
    }
    sleepTimer.minutes?.let { mode ->
        if (mode != 0) {
            Text(
                text = stringResource(
                    R.string.ui_youtube_sleep_left,
                    sleepTimer.minutesLeft.coerceAtLeast(1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun sleepLabel(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.ui_youtube_sleep_end)
    minutes >= 60 -> stringResource(R.string.ui_youtube_player_sleep_hour)
    else -> stringResource(R.string.ui_youtube_player_sleep_minutes, minutes)
}

@Composable
private fun SubSheetHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.ui_action_back),
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SheetActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    value: String? = null,
    showChevron: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            trailing != null -> trailing()
            showChevron -> Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun SheetSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun SheetRadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun qualityRowValue(state: YoutubePlayerUiState): String {
    val active = state.activeQuality?.label
    val auto = state.info?.defaultQuality()?.label
    return when {
        state.selectedHeight == null && auto != null ->
            stringResource(R.string.ui_youtube_player_auto_quality, auto)
        state.selectedHeight == null -> stringResource(R.string.ui_youtube_player_auto)
        active != null -> active
        else -> stringResource(R.string.ui_youtube_player_auto)
    }
}

@Composable
private fun captionTrackLabel(track: YoutubeCaptionTrack): String {
    val name = track.name.ifBlank { track.languageCode }
    return if (track.autoGenerated) {
        stringResource(R.string.ui_youtube_player_captions_auto, name)
    } else {
        name
    }
}

internal fun formatSpeed(speed: Float): String {
    val rounded = (speed * 100f).roundToInt() / 100f
    return if (rounded == rounded.toInt().toFloat()) "${rounded.toInt()}x" else "${rounded}x"
}

private fun snapSpeed(value: Float): Float {
    val snapped = (value * 20f).roundToInt() / 20f
    return ((snapped.coerceIn(MinSpeed, MaxSpeed)) * 100f).roundToInt() / 100f
}

private const val MinSpeed = 0.25f
private const val MaxSpeed = 2f
private val SpeedPresets = listOf(1f, 1.25f, 1.5f, 2f)
