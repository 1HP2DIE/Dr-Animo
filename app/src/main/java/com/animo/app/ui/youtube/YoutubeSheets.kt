package com.animo.app.ui.youtube

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.animo.app.R
import com.animo.app.youtube.YoutubeVideo

/**
 * Saves the sheet's target video across rotation/process recreation so an open action sheet or
 * download dialog survives it. Null (sheet closed) is stored as an empty list.
 */
internal val youtubeVideoSaver: Saver<YoutubeVideo?, Any> = listSaver<YoutubeVideo?, Any>(
    save = { video ->
        if (video == null) {
            emptyList()
        } else {
            listOf<Any>(
                video.id,
                video.title,
                video.channelId.orEmpty(),
                video.channelName.orEmpty(),
                video.thumbnailUrl.orEmpty(),
                video.durationSeconds ?: -1,
                video.durationText.orEmpty(),
                video.viewsText.orEmpty(),
                video.publishedText.orEmpty(),
            )
        }
    },
    restore = { values ->
        val id = values.getOrNull(0) as? String
        if (id.isNullOrEmpty()) {
            null
        } else {
            val duration = values.getOrNull(5) as? Int ?: -1
            YoutubeVideo(
                id = id,
                title = values.getOrNull(1) as? String ?: "",
                channelId = (values.getOrNull(2) as? String).orEmpty().takeIf { it.isNotEmpty() },
                channelName = (values.getOrNull(3) as? String).orEmpty().takeIf { it.isNotEmpty() },
                thumbnailUrl = (values.getOrNull(4) as? String).orEmpty().takeIf { it.isNotEmpty() },
                durationSeconds = duration.takeIf { it >= 0 },
                durationText = (values.getOrNull(6) as? String).orEmpty().takeIf { it.isNotEmpty() },
                viewsText = (values.getOrNull(7) as? String).orEmpty().takeIf { it.isNotEmpty() },
                publishedText = (values.getOrNull(8) as? String).orEmpty().takeIf { it.isNotEmpty() },
            )
        }
    },
)

/** One row inside the shared "More actions" sheet: icon + label, like the YouTube app. */
data class YoutubeSheetAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * YouTube-app style action sheet: the M3 drag handle on top, the video title as a small caption,
 * then one icon + label row per action ("Share", "Remove from watch history").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YoutubeActionSheet(
    title: String,
    actions: List<YoutubeSheetAction>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            actions.forEach { action ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = action.onClick)
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = action.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

/** The "Add to Love" / "Remove from Love" row of the sheet. */
@Composable
internal fun youtubeLoveAction(loved: Boolean, onClick: () -> Unit) = YoutubeSheetAction(
    label = stringResource(if (loved) R.string.ui_youtube_love_remove else R.string.ui_youtube_love_add),
    icon = if (loved) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
    onClick = onClick,
)

/** Share one video through the system chooser — the same sheet the YouTube app opens. */
internal fun shareYoutubeVideo(context: Context, video: YoutubeVideo) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, video.title)
        putExtra(Intent.EXTRA_TEXT, "${video.title}\n${YoutubeHistoryRules.shareUrl(video.id)}")
    }
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}
