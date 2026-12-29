package com.animo.app.youtube.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.animo.app.AppLog
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.download.formatSpeed
import com.animo.app.ui.Routes
import com.animo.app.ui.openRouteIntent

/** Drains the YouTube queue as a foreground job, like the episode download worker. */
class YoutubeDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!ServiceLocator.isInstalled()) ServiceLocator.install(applicationContext)
        val center = ServiceLocator.youtubeDownloads
        center.awaitLoaded()
        if (center.entries.value.none { it.status == YoutubeDownloadStatus.QUEUED }) return Result.success()
        runCatching { setForeground(getForegroundInfo()) }
            .onFailure { AppLog.w("youtube download foreground notification failed", it) }
        // Keep showing the same entry until it finishes, so two parallel rows do not flip the title.
        var primaryId: String? = null
        try {
            center.drain(
                onTick = { running ->
                    val primary = running.firstOrNull { it.id == primaryId } ?: running.firstOrNull()
                    if (primary != null) {
                        primaryId = primary.id
                        val more = running.count { it.id != primary.id }
                        val title = if (more > 0) "${primary.title} (+$more)" else primary.title
                        manager().notify(
                            NOTIFICATION_ID,
                            progress(title, primary.progress, statusOf(primary), primary.id),
                        )
                    }
                },
                onFinished = { entry ->
                    if (entry.id == primaryId) primaryId = null
                    manager().notify(doneNotificationId(entry.id), done(entry))
                },
            )
        } finally {
            // A paused or cancelled last row leaves nothing RUNNING: clear the ongoing notification.
            if (center.entries.value.none { it.status == YoutubeDownloadStatus.RUNNING }) {
                manager().cancel(NOTIFICATION_ID)
            }
        }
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

    /** `42% · 1.4 MB/s`, or "42% · Merging…" while the parts are put together. */
    private fun statusOf(entry: YoutubeDownloadEntry): String = buildList {
        if (entry.progress > 0f) add("${(entry.progress * 100).toInt()}%")
        when (entry.stage) {
            YoutubeDownloadStage.MERGING ->
                add(applicationContext.getString(R.string.ui_youtube_dl_merging))
            YoutubeDownloadStage.SAVING ->
                add(applicationContext.getString(R.string.ui_youtube_dl_saving))
            YoutubeDownloadStage.FETCHING ->
                if (entry.speedBps > 0L) add(formatSpeed(entry.speedBps))
        }
    }.joinToString(" · ")

    private fun progress(
        title: String,
        progress: Float,
        status: String? = null,
        entryId: String? = null,
    ): android.app.Notification =
        NotificationCompat.Builder(applicationContext, ensureChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(
                status?.takeIf { it.isNotBlank() }
                    ?: if (progress > 0f) {
                        "${(progress * 100).toInt()}%"
                    } else {
                        applicationContext.getString(R.string.ui_downloads_running)
                    },
            )
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setContentIntent(openRouteIntent(applicationContext, Routes.DOWNLOADS, NOTIFICATION_ID))
            .apply {
                if (entryId != null) {
                    addAction(
                        android.R.drawable.ic_media_pause,
                        applicationContext.getString(R.string.ui_youtube_dl_pause),
                        actionIntent(entryId, YoutubeDownloadActionReceiver.ACTION_PAUSE),
                    )
                    addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        applicationContext.getString(R.string.ui_downloads_cancel),
                        actionIntent(entryId, YoutubeDownloadActionReceiver.ACTION_CANCEL),
                    )
                }
            }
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
            .setContentIntent(openRouteIntent(applicationContext, Routes.DOWNLOADS, NOTIFICATION_ID))
            .apply {
                if (!ok) {
                    addAction(
                        android.R.drawable.ic_menu_rotate,
                        applicationContext.getString(R.string.ui_downloads_retry),
                        actionIntent(entry.id, YoutubeDownloadActionReceiver.ACTION_RETRY),
                    )
                    addAction(
                        android.R.drawable.ic_menu_delete,
                        applicationContext.getString(R.string.ui_downloads_delete),
                        actionIntent(entry.id, YoutubeDownloadActionReceiver.ACTION_DELETE),
                    )
                }
            }
            .setAutoCancel(true)
            .build()
    }

    private fun actionIntent(entryId: String, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            applicationContext,
            Math.floorMod((entryId + action).hashCode(), 100_000),
            Intent(applicationContext, YoutubeDownloadActionReceiver::class.java)
                .setAction(action)
                .putExtra(YoutubeDownloadActionReceiver.EXTRA_ENTRY_ID, entryId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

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

    companion object {
        /** The same channel as the episode downloads. */
        private const val CHANNEL = "downloads"
        internal const val NOTIFICATION_ID = 200_000

        internal fun doneNotificationId(entryId: String): Int =
            NOTIFICATION_ID + 1 + Math.floorMod(entryId.hashCode(), 40_000)
    }
}
