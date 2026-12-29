package com.animo.app.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.animo.app.MainActivity

/** Intent extra naming the route a notification tap should open (for example [Routes.DOWNLOADS]). */
const val EXTRA_OPEN_ROUTE = "open_route"

/**
 * The route a notification asked for. MainActivity fills it (cold start and onNewIntent alike);
 * AnimoNavHost watches it, navigates once and clears it, so a tap never fires twice on recreation.
 */
object AppOpenRequests {
    var route by mutableStateOf<String?>(null)
        private set

    fun request(route: String?) {
        if (!route.isNullOrBlank()) this.route = route
    }

    fun take(): String? {
        val pending = route
        route = null
        return pending
    }
}

/**
 * The tap action for a download notification: brings the app to the front on [route]
 * ([Routes.DOWNLOADS]) instead of merely opening whatever screen was last on top.
 */
fun openRouteIntent(context: Context, route: String, requestCode: Int = 0): PendingIntent {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(EXTRA_OPEN_ROUTE, route)
    }
    return PendingIntent.getActivity(
        context,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
