package com.animo.app.download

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
import com.animo.app.R
import com.animo.app.di.ServiceLocator
import com.animo.app.ui.Routes
import com.animo.app.ui.openRouteIntent

/**
 * Runs one download as a foreground job, so leaving the app (or locking the phone) does not stop it.
 * The progress notification is the only UI the system guarantees while the app is in the background.
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        if (!ServiceLocator.isInstalled()) ServiceLocator.install(applicationContext)
        val center = ServiceLocator.downloads
        val title = center.entries.value.firstOrNull { it.id == id }?.let(::titleOf)
            ?: applicationContext.getString(R.string.ui_downloads_title)

        runCatching { setForeground(foregroundInfo(id, title, 0f)) }
        var lastShownAt = 0L
        val ok = center.run(id) { entry ->
            val now = System.currentTimeMillis()
            if (now - lastShownAt >= 1_000L) {
                lastShownAt = now
                notificationManager().notify(notificationId(id), notification(id, titleOf(entry), entry.progress, statusOf(entry)))
            }
        }
        val finished = center.entries.value.firstOrNull { it.id == id }
        if (finished != null) {
            notificationManager().notify(notificationId(id) + 1, doneNotification(finished, ok))
        }
        return if (ok) Result.success() else Result.failure()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(inputData.getString(KEY_ID).orEmpty(), applicationContext.getString(R.string.ui_downloads_title), 0f)

    private fun foregroundInfo(id: String, title: String, progress: Float): ForegroundInfo {
        val notification = notification(id, title, progress)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId(id), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId(id), notification)
        }
    }

    /** `42% · 1.4 MB/s · 3 min left` */
    private fun statusOf(entry: DownloadEntry): String = buildList {
        add("${(entry.progress * 100).toInt()}%")
        if (entry.speedBps > 0) add(formatSpeed(entry.speedBps))
        entry.secondsLeft?.let { add(applicationContext.getString(R.string.ui_downloads_left, formatTimeLeft(it))) }
    }.joinToString(" · ")

    private fun notification(id: String, title: String, progress: Float, status: String? = null) =
        NotificationCompat.Builder(applicationContext, ensureChannel())
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(status ?: applicationContext.getString(R.string.ui_downloads_running))
            .setProgress(100, (progress * 100).toInt(), progress <= 0f)
            .setContentIntent(openRouteIntent(applicationContext, Routes.DOWNLOADS, NOTIFICATION_BASE))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                applicationContext.getString(R.string.ui_downloads_cancel),
                actionIntent(id, ACTION_CANCEL),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()

    private fun doneNotification(entry: DownloadEntry, ok: Boolean) =
        NotificationCompat.Builder(applicationContext, ensureChannel())
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(titleOf(entry))
            .setContentText(
                if (ok) {
                    applicationContext.getString(R.string.ui_downloads_done)
                } else {
                    entry.error ?: applicationContext.getString(R.string.ui_downloads_failed)
                },
            )
            .setContentIntent(openRouteIntent(applicationContext, Routes.DOWNLOADS, NOTIFICATION_BASE))
            .apply {
                if (!ok) {
                    addAction(
                        android.R.drawable.ic_menu_rotate,
                        applicationContext.getString(R.string.ui_downloads_retry),
                        actionIntent(entry.id, ACTION_RETRY),
                    )
                }
            }
            .setAutoCancel(true)
            .build()

    private fun actionIntent(id: String, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            applicationContext,
            Math.floorMod((id + action).hashCode(), 100_000),
            Intent(applicationContext, DownloadActionReceiver::class.java)
                .setAction(action)
                .putExtra(KEY_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun titleOf(entry: DownloadEntry) = "${entry.animeTitle} · E${entry.episodeNumber}"

    private fun notificationManager() =
        applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager().createNotificationChannel(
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
        const val KEY_ID = "download_id"
        const val TAG = "animo-download"
        internal const val ACTION_CANCEL = "com.animo.app.action.DOWNLOAD_CANCEL"
        internal const val ACTION_RETRY = "com.animo.app.action.DOWNLOAD_RETRY"
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_BASE = 40_000

        // A 16-bit bucket made two of a few downloads share (and overwrite) one notification; the
        // wider range keeps the "+1 done" summary id free.
        internal fun notificationId(id: String) =
            NOTIFICATION_BASE + Math.floorMod(id.hashCode(), 40_000) * 2
    }
}
