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

/** [AnimeRepositoryImpl.setWatched] against a real in-memory Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SetWatchedTest {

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

    private suspend fun progress(): Map<Long, EpisodeProgress> = repository.observeEpisodeProgress(1).first()

    @Test
    fun `watched keeps a known duration and orders updatedAt by list position`() = runBlocking {
        repository.saveProgress(animeId = 1, episodeId = 2L, positionMs = 60_000L, durationMs = 1_200_000L)

        repository.setWatched(1, listOf(1L, 2L, 3L), watched = true)

        val rows = progress()
        assertEquals(1L, rows.getValue(1L).durationMs)
        assertEquals(1L, rows.getValue(1L).positionMs)
        assertEquals(1_200_000L, rows.getValue(2L).positionMs)
        assertEquals(1_200_000L, rows.getValue(2L).durationMs)
        assertTrue(rows.values.all { it.isWatched })
        assertTrue(rows.getValue(1L).updatedAtMs < rows.getValue(2L).updatedAtMs)
        assertTrue(rows.getValue(2L).updatedAtMs < rows.getValue(3L).updatedAtMs)
    }

    @Test
    fun `unwatched deletes only the given rows, across more than one chunk`() = runBlocking {
        val ids = (1L..2_000L).toList()
        repository.setWatched(1, ids, watched = true)
        assertEquals(2_000, progress().size)

        repository.setWatched(1, ids.drop(1), watched = false)

        assertEquals(setOf(1L), progress().keys)
    }
}
