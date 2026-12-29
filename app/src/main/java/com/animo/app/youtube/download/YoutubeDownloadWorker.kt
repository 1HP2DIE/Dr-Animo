package com.animo.app.youtube.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.animo.app.R
import com.animo.app.di.ServiceLocator

/** Drains the YouTube queue as a foreground job, like the episode download worker. */
class YoutubeDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!ServiceLocator.isInstalled()) ServiceLocator.install(applicationContext)
        val center = ServiceLocator.youtubeDownloads
        if (center.entries.value.none { it.status == YoutubeDownloadStatus.QUEUED }) return Result.success()
        runCatching { setForeground(getForegroundInfo()) }
        center.drain(
            onTick = { running ->
                running.firstOrNull()?.let { first ->
                    val more = running.size - 1
                    val title = if (more > 0) "${first.title} (+$more)" else first.title
                    manager().notify(NOTIFICATION_ID, progress(title, first.progress))
                }
            },
            onFinished = { entry ->
                manager().notify(NOTIFICATION_ID + 1 + Math.floorMod(entry.id.hashCode(), 40_000), done(entry))
            },
        )
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = progress(applicationContext.getString(R.string.ui_downloads_title), 0f)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun progress(title: String, progress: Float) =
        NotificationCompat.Builder(applicationContext, ensureChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(
                if (progress > 0f) {
                    "${(progress * 100).toInt()}%"
                } else {
                    applicationContext.getString(R.string.ui_downloads_running)
                },
            )
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()

    private fun done(entry: YoutubeDownloadEntry): android.app.Notification {
        val ok = entry.status == YoutubeDownloadStatus.DONE
        return NotificationCompat.Builder(applicationContext, ensureChannel())
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(entry.title)
            .setContentText(
                if (ok) {
                    applicationContext.getString(R.string.ui_youtube_dl_done)
                } else {
                    entry.error ?: applicationContext.getString(R.string.ui_downloads_failed)
                },
            )
            .setAutoCancel(true)
            .build()
    }

    private fun manager() =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager().createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    applicationContext.getString(R.string.ui_downloads_title),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        return CHANNEL
    }

    private companion object {
        /** The same channel as the episode downloads. */
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 200_000
    }
}
