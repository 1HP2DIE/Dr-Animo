package com.animo.app.ui.youtube

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.download.YoutubeDownloadOption
import com.animo.app.youtube.download.YoutubeDownloadRules
import com.animo.app.youtube.download.YoutubeDownloadStatus

/** Quality picker for one video: resolves it, then lists the MP4 heights and audio only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeDownloadSheet(video: YoutubeVideo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val center = ServiceLocator.youtubeDownloads
    val entries by center.entries.collectAsStateWithLifecycle()
    var attempt by remember(video.id) { mutableIntStateOf(0) }
    var result by remember(video.id) { mutableStateOf<Result<List<YoutubeDownloadOption>>?>(null) }
    LaunchedEffect(video.id, attempt) {
        result = null
        result = center.options(video.id)
    }
    val added = stringResource(R.string.ui_youtube_dl_added)
    val storageDenied = stringResource(R.string.ui_youtube_dl_error_storage_permission)
    // The option waiting on the permission dialog, if any; the launcher outlives the dialog
    // because the sheet stays composed until the answer arrives.
    var pending by remember(video.id) { mutableStateOf<YoutubeDownloadOption?>(null) }
    var askedFor by remember(video.id) { mutableStateOf<String?>(null) }
    var permissionError by remember(video.id) { mutableStateOf<String?>(null) }
    fun start(option: YoutubeDownloadOption) {
        center.enqueue(video, option.height)
        Toast.makeText(context, added, Toast.LENGTH_SHORT).show()
        onDismiss()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val option = pending
        val needed = askedFor
        pending = null
        askedFor = null
        when {
            option == null -> Unit
            // Storage on Android 7-9 is required to save the file; without it a download could only
            // fail after the whole file was fetched.
            needed == Manifest.permission.WRITE_EXTERNAL_STORAGE && !granted ->
                permissionError = storageDenied
            else -> start(option)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 18.dp),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
            )
            val current = result
            val options = current?.getOrNull()
            when {
                current == null -> {
                    Text(
                        text = stringResource(R.string.ui_youtube_dl_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    LinearProgressIndicator(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                options == null -> {
                    Text(
                        text = current.exceptionOrNull()?.message.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                    TextButton(
                        onClick = { attempt++ },
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.ui_youtube_dl_retry))
                    }
                }
                else -> {
                    options.forEach { option ->
                        val status = entries
                            .firstOrNull { it.id == YoutubeDownloadRules.entryId(video.id, option.height) }
                            ?.status
                        val busy = status == YoutubeDownloadStatus.DONE ||
                            status == YoutubeDownloadStatus.QUEUED ||
                            status == YoutubeDownloadStatus.RUNNING
                        OptionRow(
                            label = option.height?.let { stringResource(R.string.ui_youtube_dl_video, it) }
                                ?: stringResource(R.string.ui_youtube_dl_audio),
                            detail = when (status) {
                                null -> option.sizeBytes?.let { Formatter.formatShortFileSize(context, it) }.orEmpty()
                                YoutubeDownloadStatus.DONE -> stringResource(R.string.ui_youtube_dl_state_done)
                                YoutubeDownloadStatus.QUEUED -> stringResource(R.string.ui_youtube_dl_state_queued)
                                YoutubeDownloadStatus.RUNNING -> stringResource(R.string.ui_youtube_dl_state_running)
                                YoutubeDownloadStatus.PAUSED -> stringResource(R.string.ui_youtube_dl_state_paused)
                                YoutubeDownloadStatus.FAILED -> stringResource(R.string.ui_youtube_dl_state_failed)
                            },
                            enabled = !busy,
                        ) {
                            permissionError = null
                            val needed = neededPermission(context)
                            if (needed == null) {
                                start(option)
                            } else {
                                pending = option
                                askedFor = needed
                                permission.launch(needed)
                            }
                        }
                    }
                    permissionError?.let { message ->
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(text = detail, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

/** The same asks as an episode download: notifications on 13+, storage on 7-9. */
private fun neededPermission(context: Context): String? {
    val needed = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.POST_NOTIFICATIONS
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q -> Manifest.permission.WRITE_EXTERNAL_STORAGE
        else -> return null
    }
    return needed.takeIf { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
}
