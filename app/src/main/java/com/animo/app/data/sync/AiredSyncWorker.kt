package com.animo.app.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.animo.app.AppLog
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SyncMode
import kotlinx.coroutines.CancellationException

/**
 * One quiet pass of [EpisodeBackfill.refreshAired], queued shortly after each app start.
 *
 * This touches the original catalogue's episodes, so it may only run when the viewer left that
 * provider on [SyncMode.AUTO]. `MANUAL` means "only when I tap sync" and `OFF` means "never fetch",
 * and an app-start worker is neither. An unreadable preference table is treated the same way as
 * the rest of the sync gate: fail closed (skip), never crash the worker.
 */
class AiredSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        ServiceLocator.install(applicationContext)
        val mode = try {
            ServiceLocator.providerSync.syncMode(Providers.ORIGINAL)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            AppLog.w("aired sync skipped: preferences unreadable (${error.javaClass.simpleName})")
            return Result.success()
        }
        if (mode != SyncMode.AUTO) {
            AppLog.i("aired sync skipped: ${Providers.ORIGINAL} is set to ${mode.name}")
            return Result.success()
        }
        ServiceLocator.episodeBackfill.refreshAired()
        return Result.success()
    }
}
