package com.animo.app.ui.youtube

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.animo.app.youtube.YoutubeThumbnails

/**
 * A video's thumbnail at the best size YouTube has: asks for the 1280×720 file first and falls back
 * to the URL in the model only when that one does not exist (older videos that never had an HD
 * upload). Avatars and other images keep using [AsyncImage] directly.
 */
@Composable
internal fun YoutubeThumbnail(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
) {
    if (url.isNullOrBlank()) return
    val highRes = remember(url) { YoutubeThumbnails.highRes(url) }
    var useOriginal by remember(url) { mutableStateOf(false) }
    if (highRes == null || useOriginal) {
        AsyncImage(
            model = url,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
        return
    }
    AsyncImage(
        model = highRes,
        contentDescription = contentDescription,
        contentScale = contentScale,
        modifier = modifier,
        onState = { state ->
            if (state is AsyncImagePainter.State.Error) useOriginal = true
        },
    )
}
