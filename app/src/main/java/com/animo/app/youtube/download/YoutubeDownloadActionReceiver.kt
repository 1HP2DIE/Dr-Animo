package com.animo.app.youtube.download

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.animo.app.di.ServiceLocator

/** Notification action buttons of the YouTube downloads: pause, resume, cancel, retry, delete. */
class YoutubeDownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ENTRY_ID)?.takeIf { it.isNotBlank() } ?: return
        val action = intent.action ?: return
        if (!ServiceLocator.isInstalled()) ServiceLocator.install(context.applicationContext)
        val center = ServiceLocator.youtubeDownloads
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        when (action) {
            ACTION_PAUSE -> {
                center.pause(id)
                // The worker stops updating the progress notification once the row is paused.
                manager?.cancel(YoutubeDownloadWorker.NOTIFICATION_ID)
            }
            ACTION_RESUME, ACTION_RETRY -> {
                center.resume(id)
                manager?.cancel(YoutubeDownloadWorker.doneNotificationId(id))
            }
            ACTION_CANCEL -> {
                center.delete(id)
                manager?.cancel(YoutubeDownloadWorker.NOTIFICATION_ID)
            }
            ACTION_DELETE -> {
                center.delete(id)
                manager?.cancel(YoutubeDownloadWorker.doneNotificationId(id))
            }
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.animo.app.action.YOUTUBE_DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "com.animo.app.action.YOUTUBE_DOWNLOAD_RESUME"
        const val ACTION_CANCEL = "com.animo.app.action.YOUTUBE_DOWNLOAD_CANCEL"
        const val ACTION_RETRY = "com.animo.app.action.YOUTUBE_DOWNLOAD_RETRY"
        const val ACTION_DELETE = "com.animo.app.action.YOUTUBE_DOWNLOAD_DELETE"
        const val EXTRA_ENTRY_ID = "entry_id"
    }
}
