package com.animo.app.data.repo

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.animo.app.data.local.AnimoDatabase
import com.animo.app.data.remote.AnikotoApi
import com.animo.app.data.sync.CatalogSyncer
import com.animo.app.data.sync.EpisodeBackfill
import com.animo.app.data.sync.SeriesFetcher
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.domain.repo.ProgressPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Library removals against a real in-memory Room database: series clear and history undo. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ProgressRemovalTest {

    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Application>(),
        AnimoDatabase::class.java,
    ).allowMainThreadQueries().build()

    private val repository: AnimeRepositoryImpl = run {
        val api = AnikotoApi(OkHttpClient())
        val fetcher = SeriesFetcher(api, db, db.animeDao(), db.episodeDao())
        AnimeRepositoryImpl(
            db = db,
            animeDao = db.animeDao(),
            episodeDao = db.episodeDao(),
            progressDao = db.progressDao(),
            catalogSyncer = CatalogSyncer(api, db, db.animeDao(), fetcher),
            episodeBackfill = EpisodeBackfill(fetcher, db.animeDao()),
        )
    }

    @After
    fun close() = db.close()

    private suspend fun progress(animeId: Int): Map<Long, EpisodeProgress> =
        repository.observeEpisodeProgress(animeId).first()

    @Test
    fun `clearProgressForAnime drops only that series`() = runBlocking {
        repository.saveProgress(animeId = 1, episodeId = 11L, positionMs = 60_000L, durationMs = 600_000L)
        repository.saveProgress(animeId = 1, episodeId = 12L, positionMs = 30_000L, durationMs = 600_000L)
        repository.saveProgress(animeId = 2, episodeId = 21L, positionMs = 10_000L, durationMs = 600_000L)

        repository.clearProgressForAnime(1)

        assertTrue(progress(1).isEmpty())
        assertEquals(setOf(21L), progress(2).keys)
    }

    @Test
    fun `restoreProgress puts rows back with their original timestamps and places`() = runBlocking {
        repository.saveProgress(animeId = 1, episodeId = 11L, positionMs = 60_000L, durationMs = 600_000L)
        repository.saveProgress(animeId = 1, episodeId = 12L, positionMs = 30_000L, durationMs = 600_000L)
        val before = progress(1)

        repository.clearProgressForAnime(1)
        assertTrue(progress(1).isEmpty())

        val points = before.map { (episodeId, row) ->
            ProgressPoint(
                animeId = 1,
                episodeId = episodeId,
                positionMs = row.positionMs,
                durationMs = row.durationMs,
                updatedAtMs = row.updatedAtMs,
            )
        }
        repository.restoreProgress(points)

        val after = progress(1)
        assertEquals(before.keys, after.keys)
        for ((episodeId, row) in before) {
            val restored = after.getValue(episodeId)
            assertEquals(row.positionMs, restored.positionMs)
            assertEquals(row.durationMs, restored.durationMs)
            assertEquals(row.updatedAtMs, restored.updatedAtMs)
        }
    }
}
