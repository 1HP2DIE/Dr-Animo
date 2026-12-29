package com.animo.app.ui.youtube

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
                // Recreation stops and restarts the activity; playback must not notice. A finishing
                // activity stops right before it is destroyed, so don't start the service for it.
                Lifecycle.Event.ON_STOP ->
                    if (activity?.isChangingConfigurations != true && activity?.isFinishing != true) {
                        YoutubeSessionHolder.onAppStop()
                    }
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

/** True while the current lifecycle entry is resumed; UI polling stops when it is not. */
@Composable
internal fun rememberIsResumed(): Boolean {
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) {
        mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return resumed
}
