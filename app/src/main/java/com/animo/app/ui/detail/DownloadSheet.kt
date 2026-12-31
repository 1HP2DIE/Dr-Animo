package com.animo.app.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableStateMapOf
import com.animo.app.domain.model.StreamServer
import com.animo.app.download.DownloadGrouping
import com.animo.app.download.DownloadLanguage
import com.animo.app.download.DownloadPlanner
import com.animo.app.download.DownloadPresentation
import com.animo.app.download.DownloadQualityTier
import com.animo.app.download.DownloadRequest
import com.animo.app.download.LanguageSource
import com.animo.app.download.Probe
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.download.DownloadEntry
import com.animo.app.download.DownloadStatus
import com.animo.app.ui.settings.DownloadQuality

/** Small download state button for an episode tile. */
@Composable
internal fun EpisodeDownloadButton(
    episodeNumber: Int,
    entry: DownloadEntry?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val running = entry?.status == DownloadStatus.RUNNING || entry?.status == DownloadStatus.QUEUED
    Row(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (running && entry!!.progress > 0f) 6.dp else 7.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    ) {
        if (running && entry!!.progress > 0f) {
            Text(
                text = "${(entry.progress * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary,
            )
        }
        when (entry?.status) {
            DownloadStatus.QUEUED, DownloadStatus.RUNNING -> Box(contentAlignment = Alignment.Center) {
                if (entry.progress > 0f) {
                    CircularProgressIndicator(
                        progress = { entry.progress },
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        trackColor = colors.onSurface.copy(alpha = 0.12f),
                    )
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            }
            DownloadStatus.DONE -> Icon(
                imageVector = Icons.Rounded.DownloadDone,
                contentDescription = stringResource(R.string.ui_download_downloaded),
                tint = colors.primary,
                modifier = Modifier.size(18.dp),
            )
            DownloadStatus.FAILED -> Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = stringResource(R.string.ui_downloads_failed),
                tint = colors.error,
                modifier = Modifier.size(18.dp),
            )
            null -> Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = stringResource(R.string.ui_download_episode_desc, episodeNumber),
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** A rendered quality card backed by the best probed rendition at [height]. */
private data class QualityRowData(
    val height: Int,
    val server: StreamServer?,
    val label: String,
    val bitrateBps: Long,
)

/**
 * Everything a download can be: which languages (several at once: SUB and DUB together, or Hindi),
 * which quality from every server that has it, and which subtitle to keep next to the file.
 *
 * Languages come merged from all servers; picking one probes each server that offers it in
 * parallel, so qualities appear as servers answer instead of after the slowest one.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DownloadOptionsSheet(
    animeId: Int,
    episode: Episode,
    preferredAudio: AudioTrack,
    defaultQuality: DownloadQuality,
    downloadedKeys: Set<String>,
    onDownload: (List<DownloadRequest>) -> Unit,
    onDismiss: () -> Unit,
) {
    val center = ServiceLocator.downloads
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val heading = remember(episode.id, episode.title, episode.number) {
        DownloadGrouping.heading("", episode.title, episode.number)
    }
    var languages by remember(episode.id) { mutableStateOf<List<DownloadLanguage>?>(null) }
    var selectedKeys by remember(episode.id) { mutableStateOf(emptySet<String>()) }
    val probes = remember(episode.id) { mutableStateMapOf<String, Map<LanguageSource, Probe?>>() }
    // Which (language, server) probes have finished; a failed probe still counts as finished so
    // the sheet never sits on "Checking…" forever after one server refuses.
    val completedProbes = remember(episode.id) { mutableStateMapOf<Pair<String, LanguageSource>, Boolean>() }
    // null = "Best server" (picked automatically from the probes), else the server the viewer pinned.
    var pickedServer by remember(episode.id) { mutableStateOf<StreamServer?>(null) }
    // null = the quality default from Settings, else a height the viewer picked.
    var pickedHeight by remember(episode.id) { mutableStateOf<Int?>(null) }
    // null = automatic, "" = none, else a track label.
    var subtitle by remember(episode.id) { mutableStateOf<String?>(null) }
    // One tap: select every language and fire when all their probes have answered.
    var downloadAllLanguages by remember(episode.id) { mutableStateOf(false) }

    LaunchedEffect(episode.id) {
        val loaded = center.languages(animeId, episode)
        languages = loaded
        val preferredKey = if (preferredAudio == AudioTrack.DUB) "DUB" else "SUB"
        selectedKeys = setOfNotNull(
            loaded.firstOrNull { it.key == preferredKey }?.key ?: loaded.firstOrNull()?.key,
        )
    }
    // Probe every server of every selected language once.
    LaunchedEffect(selectedKeys, languages) {
        val all = languages ?: return@LaunchedEffect
        coroutineScope {
            all.filter { it.key in selectedKeys && it.key !in probes }.forEach { language ->
                probes[language.key] = language.sources.associateWith { null }
                language.sources.forEach { source ->
                    launch {
                        val probe = center.probe(animeId, episode, language, source).getOrNull()
                        probes[language.key] = probes[language.key].orEmpty() + (source to probe)
                        completedProbes[language.key to source] = true
                    }
                }
            }
        }
    }

    val allLanguages = languages.orEmpty()
    val selected = allLanguages.filter { it.key in selectedKeys }
    val answered = selected.flatMap { probes[it.key].orEmpty().values.filterNotNull() }
    val pending = selected.any { language ->
        language.sources.any { source -> completedProbes[language.key to source] != true }
    }
    val allPending = allLanguages.any { language ->
        language.sources.any { source -> completedProbes[language.key to source] != true }
    }
    val serverChoices = selected.flatMap { it.sources }.mapNotNull { it.server }.distinct().sortedBy { it.number }
    val activeServer = pickedServer?.takeIf { it in serverChoices }
    // One card per height: the best server at that height labels it, so Auto and a pinned server
    // never contradict each other and the list never repeats 720p twice.
    val rows = answered
        .filter { activeServer == null || it.source.server == activeServer }
        .flatMap { probe -> probe.qualities.map { quality -> probe to quality } }
        .groupBy { (_, quality) -> quality.height }
        .map { (height, pairs) ->
            val best = DownloadPlanner.bestProbe(pairs.map { it.first }.distinctBy { it.source }, height)
                ?: pairs.first().first
            val chosen = pairs.filter { it.first.source == best.source }
                .maxByOrNull { it.second.bitrateBps }?.second
                ?: pairs.first().second
            QualityRowData(
                height = height,
                server = best.source.server,
                label = chosen.label,
                bitrateBps = chosen.bitrateBps,
            )
        }
        .sortedByDescending { it.height }
    val subtitleLabels = answered.flatMap { it.subtitles }.distinct()
    val defaultLabel = stringResource(
        if (defaultQuality == DownloadQuality.HD) R.string.ui_download_quality_hd else R.string.ui_download_quality_highest,
    )

    fun requestsFor(languageList: List<DownloadLanguage>): List<DownloadRequest> = languageList.map { language ->
        val probed = probes[language.key].orEmpty().values.filterNotNull()
        val target = (pickedHeight ?: defaultQuality.targetHeight).let { if (it <= 0) Int.MAX_VALUE else it }
        // The pinned server when it has this language, else the best answered server for the target.
        val source = activeServer?.let { server ->
            probed.firstOrNull { it.source.server == server }?.source
                ?: language.sources.firstOrNull { it.server == server }
        } ?: DownloadPlanner.bestProbe(probed, target)?.source
            ?: language.sources.first()
        DownloadRequest(language, source, target, subtitle)
    }

    LaunchedEffect(downloadAllLanguages, allPending, allLanguages) {
        if (!downloadAllLanguages) return@LaunchedEffect
        if (allLanguages.isEmpty() || allPending) return@LaunchedEffect
        val probed = allLanguages.any { language ->
            probes[language.key].orEmpty().values.any { it != null }
        }
        downloadAllLanguages = false
        if (probed) onDownload(requestsFor(allLanguages))
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = heading.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = heading.tag,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SheetLabel(stringResource(R.string.ui_download_language))
            if (languages == null) {
                LoadingLine(stringResource(R.string.ui_download_loading_languages))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    languages.orEmpty().forEach { language ->
                        val on = language.key in selectedKeys
                        val done = language.key in downloadedKeys
                        FilterChip(
                            selected = on,
                            onClick = {
                                downloadAllLanguages = false
                                selectedKeys = if (on) selectedKeys - language.key else selectedKeys + language.key
                            },
                            label = { Text(language.label) },
                            leadingIcon = if (done) {
                                { Icon(Icons.Rounded.DownloadDone, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            },
                        )
                    }
                }
                if (languages.orEmpty().size > 1) {
                    Text(
                        text = stringResource(R.string.ui_download_language_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SheetLabel(stringResource(R.string.ui_download_server))
            if (languages == null) {
                LoadingLine(stringResource(R.string.ui_download_loading_languages))
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = activeServer == null,
                        onClick = {
                            pickedServer = null
                            pickedHeight = null
                        },
                        label = { Text(stringResource(R.string.ui_download_server_best)) },
                    )
                    serverChoices.forEach { server ->
                        FilterChip(
                            selected = activeServer == server,
                            onClick = {
                                pickedServer = server
                                pickedHeight = null
                            },
                            label = { Text(server.label) },
                        )
                    }
                }
                if (activeServer == null && serverChoices.size > 1) {
                    Text(
                        text = stringResource(R.string.ui_download_server_best_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SheetLabel(stringResource(R.string.ui_download_quality))
            QualityRow(
                title = stringResource(R.string.ui_download_auto, defaultLabel),
                hint = stringResource(R.string.ui_download_auto_hint),
                highlighted = pickedHeight == null,
                onClick = { pickedHeight = null },
            )
            rows.forEach { row ->
                val card = DownloadPresentation.card(row.label, row.height)
                val tier = when (card.tier) {
                    DownloadQualityTier.FULL_HD -> stringResource(R.string.ui_download_tier_full_hd)
                    DownloadQualityTier.HD -> stringResource(R.string.ui_download_tier_hd)
                    DownloadQualityTier.SD -> stringResource(R.string.ui_download_tier_sd)
                    DownloadQualityTier.LOW -> stringResource(R.string.ui_download_tier_low)
                    DownloadQualityTier.ORIGINAL -> stringResource(R.string.ui_download_tier_original)
                }
                val bitrate = DownloadPresentation.bitrateMbps(row.bitrateBps)?.let {
                    stringResource(R.string.ui_download_quality_bitrate, it)
                }
                val hint = listOfNotNull(tier, row.server?.label, bitrate).joinToString(" · ")
                QualityRow(
                    title = card.title,
                    hint = hint,
                    highlighted = pickedHeight == row.height,
                    onClick = { pickedHeight = row.height },
                )
            }
            if (pending && selected.isNotEmpty()) LoadingLine(stringResource(R.string.ui_download_loading))
            if (!pending && selected.isNotEmpty() && answered.isEmpty()) {
                Text(
                    text = stringResource(R.string.ui_download_error_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            SheetLabel(stringResource(R.string.ui_download_subtitles))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = subtitle == null,
                    onClick = { subtitle = null },
                    label = { Text(stringResource(R.string.ui_download_subtitles_auto)) },
                )
                FilterChip(
                    selected = subtitle == "",
                    onClick = { subtitle = "" },
                    label = { Text(stringResource(R.string.ui_download_subtitles_none)) },
                )
                subtitleLabels.forEach { label ->
                    FilterChip(
                        selected = subtitle == label,
                        onClick = { subtitle = label },
                        label = { Text(label) },
                    )
                }
            }

            if (allLanguages.size > 1) {
                OutlinedButton(
                    onClick = {
                        if (downloadAllLanguages) {
                            downloadAllLanguages = false
                        } else {
                            selectedKeys = allLanguages.map { it.key }.toSet()
                            downloadAllLanguages = true
                        }
                    },
                    enabled = allLanguages.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                ) {
                    if (downloadAllLanguages && allPending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ui_download_all_languages_preparing))
                    } else {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ui_download_all_languages, allLanguages.size))
                    }
                }
            }

            Button(
                onClick = {
                    downloadAllLanguages = false
                    onDownload(requestsFor(selected))
                },
                enabled = selected.isNotEmpty() && (answered.isNotEmpty() || !pending),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (selected.size > 1) {
                        stringResource(R.string.ui_download_button_many, selected.size)
                    } else {
                        stringResource(R.string.ui_download_button)
                    },
                )
            }
        }
    }
}

@Composable
private fun SheetLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun LoadingLine(text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun QualityRow(title: String, hint: String?, highlighted: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.medium
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (highlighted) {
                    colors.primary.copy(alpha = 0.12f)
                } else {
                    colors.surfaceContainerHigh
                },
            )
            .border(
                if (highlighted) 1.5.dp else 1.dp,
                if (highlighted) colors.primary.copy(alpha = 0.7f) else colors.outlineVariant.copy(alpha = 0.6f),
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(colors.primary.copy(alpha = if (highlighted) 0.22f else 0.10f))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.HighQuality,
                contentDescription = null,
                tint = if (highlighted) colors.primary else colors.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
