package com.animo.app.download

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.animo.app.AppLog
import com.animo.app.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Notification action buttons of the episode downloads: cancel a running one, retry a failed one. */
class DownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(DownloadWorker.KEY_ID)?.takeIf { it.isNotBlank() } ?: return
        val action = intent.action ?: return
        if (!ServiceLocator.isInstalled()) ServiceLocator.install(context.applicationContext)
        val center = ServiceLocator.downloads
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    DownloadWorker.ACTION_CANCEL -> {
                        manager?.cancel(DownloadWorker.notificationId(id))
                        center.delete(id)
                    }
                    DownloadWorker.ACTION_RETRY -> {
                        manager?.cancel(DownloadWorker.notificationId(id) + 1)
                        center.retry(id)
                    }
                }
            } catch (error: Throwable) {
                AppLog.w("download notification action failed", error)
            } finally {
                pending.finish()
            }
        }
    }
}
