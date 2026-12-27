package com.animo.app.ui.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.AiringDay
import com.animo.app.domain.model.AiringSlot
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.FavoriteButton
import com.animo.app.ui.shell.AnimoTopBar
import com.animo.app.ui.theme.AnimoPalette
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * The coming week of releases: a day strip (today first) over that day's episodes in air order.
 * Built from each airing title's recorded next air time, so it works offline; the silent sync keeps
 * those times current. A day is split into what has aired and what is up next.
 */
@Composable
fun ScheduleScreen(
    onOpenDrawer: () -> Unit,
    onOpenAnime: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val flow = remember { ServiceLocator.favorites.observeSchedule() }
    val days: List<AiringDay>? by flow.collectAsStateWithLifecycle(initialValue = null)
    var selected by rememberSaveable { mutableIntStateOf(0) }
    // An unchanged week re-emits as an equal list and recomposes nothing, so the countdowns and the
    // Aired / Up next split keep their own clock.
    val nowSec by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            val now = System.currentTimeMillis()
            value = now / 1000
            delay(60_000L - now % 60_000L)
        }
    }

    Column(modifier.fillMaxSize()) {
        AnimoTopBar(
            title = stringResource(R.string.ui_schedule_title),
            subtitle = stringResource(R.string.ui_schedule_subtitle),
            onOpenDrawer = onOpenDrawer,
        )
        val week = days ?: return@Column
        DayStrip(days = week, selected = selected, onSelect = { selected = it })
        Spacer(Modifier.height(8.dp))
        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                val forward = targetState > initialState
                (slideInHorizontally(tween(260)) { w -> if (forward) w / 6 else -w / 6 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(200)) { w -> if (forward) -w / 6 else w / 6 } + fadeOut(tween(160)))
            },
            label = "schedule-day",
            modifier = Modifier.fillMaxSize(),
        ) { index ->
            val day = week.getOrNull(index) ?: return@AnimatedContent
            if (day.slots.isEmpty()) {
                EmptyState(
                    title = stringResource(R.string.ui_schedule_empty_title),
                    body = stringResource(R.string.ui_schedule_empty_body),
                    icon = Icons.Rounded.CalendarMonth,
                )
            } else {
                val (aired, upNext) = day.slots.partition { it.airAtSec <= nowSec }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (aired.isNotEmpty()) {
                        item(key = "group-aired", contentType = "group") {
                            GroupLabel(
                                text = stringResource(R.string.ui_schedule_group_aired),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        items(aired, key = { "${it.anime.id}-${it.airAtSec}" }, contentType = { "slot" }) { slot ->
                            AiringRow(slot = slot, nowSec = nowSec, onClick = { onOpenAnime(slot.anime.id) })
                        }
                    }
                    if (upNext.isNotEmpty()) {
                        item(key = "group-next", contentType = "group") {
                            GroupLabel(
                                text = stringResource(R.string.ui_schedule_group_up_next),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        items(upNext, key = { "${it.anime.id}-${it.airAtSec}" }, contentType = { "slot" }) { slot ->
                            AiringRow(slot = slot, nowSec = nowSec, onClick = { onOpenAnime(slot.anime.id) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupLabel(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DayStrip(days: List<AiringDay>, selected: Int, onSelect: (Int) -> Unit) {
    val locale = Locale.getDefault()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        days.forEachIndexed { index, day ->
            val active = index == selected
            val colors = MaterialTheme.colorScheme
            val container by animateColorAsState(if (active) colors.primary else colors.surfaceContainerHigh, tween(220), label = "day-bg")
            val content by animateColorAsState(if (active) colors.onPrimary else colors.onSurface, tween(220), label = "day-fg")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(container)
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = if (index == 0) stringResource(R.string.ui_schedule_today) else day.dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
                    style = MaterialTheme.typography.labelMedium,
                    color = content.copy(alpha = if (day.slots.isEmpty()) 0.4f else 0.8f),
                    maxLines = 1,
                )
                Text(
                    text = day.date.dayOfMonth.toString(),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                )
            }
        }
    }
}

@Composable
private fun countdownLabel(airAtSec: Long, nowSec: Long): String {
    // Rounded up, so the last minute reads "in 1m" rather than "in 0m".
    val minutes = ((airAtSec - nowSec + 59) / 60).toInt()
    return when {
        minutes < 60 -> stringResource(R.string.ui_schedule_in_minutes, minutes)
        minutes < 24 * 60 -> stringResource(R.string.ui_schedule_in_hours, minutes / 60, minutes % 60)
        else -> stringResource(R.string.ui_schedule_in_days, minutes / (24 * 60), minutes % (24 * 60) / 60)
    }
}

@Composable
private fun AiringRow(slot: AiringSlot, nowSec: Long, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The platform's own format: honours the 24-hour setting and the locale's own ordering.
    val context = LocalContext.current
    val timeFormat = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val time = remember(slot.airAtSec, timeFormat) {
        timeFormat.format(java.util.Date(slot.airAtSec * 1_000L))
    }
    val aired = slot.airAtSec <= nowSec
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(64.dp)) {
            Text(
                text = time,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = if (aired) colors.onSurfaceVariant else colors.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = if (aired) stringResource(R.string.ui_schedule_aired) else countdownLabel(slot.airAtSec, nowSec),
                style = MaterialTheme.typography.labelSmall,
                color = if (aired) colors.onSurfaceVariant else colors.primary,
            )
        }
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 68.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(AnimoPalette.posterPlaceholder),
        ) {
            if (slot.anime.poster.isNotBlank()) {
                AsyncImage(
                    model = slot.anime.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = slot.anime.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            slot.episode?.let {
                Text(
                    text = stringResource(R.string.ui_schedule_episode, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (aired) {
            if (slot.favorite) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = stringResource(R.string.ui_favorites_title),
                    tint = colors.primary,
                    modifier = Modifier.padding(horizontal = 8.dp).size(16.dp),
                )
            }
            IconButton(
                onClick = onClick,
                modifier = Modifier.background(colors.surfaceContainerHigh, CircleShape),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.ui_schedule_play, slot.anime.title),
                    tint = colors.onSurface,
                )
            }
        } else {
            FavoriteButton(
                animeId = slot.anime.id,
                modifier = Modifier.background(colors.surfaceContainerHigh, CircleShape),
            )
        }
    }
}
