package com.animo.app.ui.youtube

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.animo.app.ui.common.findActivity

/**
 * Ties the YouTube session to the app: it follows the activity to the background and back, and ends
 * when the current [route] leaves the YouTube section or the activity finishes.
 */
@Composable
internal fun YoutubeSessionEffects(route: String?) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(route) { YoutubeSessionHolder.onRouteChanged(route) }

    DisposableEffect(lifecycleOwner, context) {
        val activity = context.findActivity()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Recreation stops and restarts the activity; playback must not notice.
                Lifecycle.Event.ON_STOP ->
                    if (activity?.isChangingConfigurations != true) YoutubeSessionHolder.onAppStop()
                Lifecycle.Event.ON_START -> YoutubeSessionHolder.onAppStart()
                Lifecycle.Event.ON_DESTROY ->
                    if (activity?.isFinishing == true) YoutubeSessionHolder.release()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}
