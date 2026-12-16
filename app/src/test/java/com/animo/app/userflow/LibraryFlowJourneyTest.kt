package com.animo.app.userflow

import com.animo.app.data.repo.FavoritesRepository
import com.animo.app.data.remote.toEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Journey 3 — the library.
 *
 * Hearting/unhearting drives the real [FavoritesRepository] over a fake DAO; the favourites list is
 * newest-first; History keeps one row per watched episode in watch order; the detail grid's
 * per-episode progress map carries the last-written resume point.
 */
class LibraryFlowJourneyTest {

    private fun entity(id: Int, title: String, isDub: Int? = null) =
        animeDto(
            id = id,
            title = title,
            status = "Finished Airing",
            episodes = "12",
            year = 2023,
            score = "8.50",
            isSub = 12,
            isDub = isDub,
        ).toEntity()

    // ---------------------------------------------------------------- favourites

    @Test
    fun `hearting and unhearting a title updates the favourites list`() = runBlocking {
        val dao = FakeFavoriteDao()
        dao.seedAnime(listOf(entity(1001, "Frieren: Beyond Journey's End")))
        val favorites = FavoritesRepository(dao)

        assertFalse(favorites.observeIsFavorite(1001).first())
        assertTrue(favorites.observeFavorites().first().isEmpty())

        favorites.setFavorite(1001, true)

        assertTrue(favorites.observeIsFavorite(1001).first())
        assertEquals(listOf(1001), dao.observeIds().first())
        val list = favorites.observeFavorites().first()
        assertEquals(1, list.size)
        val title = list.single()
        assertEquals(1001, title.id)
        assertEquals("Frieren: Beyond Journey's End", title.title)
        assertEquals("Finished Airing", title.status)
        assertTrue(title.hasSub)
        assertFalse(title.hasDub)
        assertFalse(title.isHindi)

        // Hearting again is idempotent — one row, not two.
        favorites.setFavorite(1001, true)
        assertEquals(1, favorites.observeFavorites().first().size)

        favorites.setFavorite(1001, false)

        assertFalse(favorites.observeIsFavorite(1001).first())
        assertTrue(favorites.observeFavorites().first().isEmpty())
        assertTrue(dao.observeIds().first().isEmpty())
    }

    @Test
    fun `favourites are listed newest heart first`() = runBlocking {
        val dao = FakeFavoriteDao()
        dao.seedAnime(
            listOf(
                entity(1001, "Frieren: Beyond Journey's End"),
                entity(1002, "86 Eighty-Six"),
                entity(1003, "A Silent Voice"),
            ),
        )
        dao.seedFavorite(1001, addedAtMs = 1_000L)
        dao.seedFavorite(1002, addedAtMs = 3_000L)
        dao.seedFavorite(1003, addedAtMs = 2_000L)
        val favorites = FavoritesRepository(dao)

        assertEquals(
            listOf(1002, 1003, 1001),
            favorites.observeFavorites().first().map { it.id },
        )

        // A new heart lands on top without disturbing the others.
        favorites.setFavorite(1001, true)
        val after = favorites.observeFavorites().first().map { it.id }
        assertEquals(3, after.size)
        assertEquals(setOf(1001, 1002, 1003), after.toSet())

        favorites.setFavorite(1002, false)
        assertEquals(
            listOf(1001, 1003),
            favorites.observeFavorites().first().map { it.id },
        )
        assertFalse(favorites.observeIsFavorite(1002).first())
        assertEquals(2, dao.favoriteCount())
    }

    // ---------------------------------------------------------------- history + progress

    @Test
    fun `history keeps one row per watched episode newest first`() = runBlocking {
        val catalogue = InMemoryCatalogue()
        catalogue.ingestDtos(
            listOf(
                animeDto(id = 1001, title = "Frieren: Beyond Journey's End", isSub = 2),
                animeDto(id = 1002, title = "86 Eighty-Six", isSub = 1),
            ),
        )
        catalogue.ingestEpisodeDtos(
            1001,
            listOf(
                episodeDto(900_001L, number = 1, title = "The Journey's End", animeId = 1001),
                episodeDto(900_002L, number = 2, title = "The Hero's Funeral", animeId = 1001),
            ),
        )
        catalogue.ingestEpisodeDtos(
            1002,
            listOf(episodeDto(910_001L, number = 1, title = "Undertaker", animeId = 1002)),
        )
        val duration = 1_440_000L

        // Watch order: Frieren E1, 86 E1, Frieren E2, then back to Frieren E1.
        catalogue.saveProgress(1001, 900_001L, 100_000L, duration)
        catalogue.saveProgress(1002, 910_001L, 200_000L, duration)
        catalogue.saveProgress(1001, 900_002L, 1_400_000L, duration)
        catalogue.saveProgress(1001, 900_001L, 500_000L, duration)

        val history = catalogue.observeHistory(200).first()
        assertEquals(listOf(900_001L, 900_002L, 910_001L), history.map { it.episodeId })
        // Two episodes of the same series are two rows, not one collapsed row.
        assertEquals(2, history.count { it.animeId == 1001 })
        assertEquals("Frieren: Beyond Journey's End", history.first().animeTitle)
        assertEquals(1, history.first().episodeNumber)
        assertEquals("The Journey's End", history.first().episodeTitle)
        assertEquals(500_000L, history.first().positionMs)
        assertTrue(history.first().updatedAtMs > 0L)
        assertEquals(1, history.count { it.animeId == 1002 })
        assertEquals("86 Eighty-Six", history.last().animeTitle)

        // Continue Watching collapses to one series card, ordered by its latest watched episode.
        val continueItems = catalogue.observeContinueWatchingItems(20).first()
        assertEquals(listOf(1001, 1002), continueItems.map { it.anime.id })
        assertEquals(1, continueItems.first().episodeNumber)
        assertEquals(500_000L, continueItems.first().positionMs)
        assertEquals(1, continueItems.last().episodeNumber)
        assertEquals(200_000L, continueItems.last().positionMs)

        // The detail grid reads every episode's progress in one map. Rewatching E1 made it the
        // most recently written resume point even though E2 is the higher number.
        val grid = catalogue.observeEpisodeProgress(1001).first()
        assertEquals(setOf(900_001L, 900_002L), grid.keys)
        assertEquals(500_000L, grid.getValue(900_001L).positionMs)
        assertEquals(1_400_000L, grid.getValue(900_002L).positionMs)
        val latest = grid.entries.maxByOrNull { it.value.updatedAtMs }!!
        assertEquals(900_001L, latest.key)
        assertTrue(grid.getValue(900_002L).isWatched)
        assertFalse(grid.getValue(900_001L).isWatched)
    }

    @Test
    fun `a series with an early zero-duration callback still appears in continue watching`() = runBlocking {
        val catalogue = InMemoryCatalogue()
        catalogue.ingestDtos(listOf(animeDto(id = 1001, title = "Frieren: Beyond Journey's End", isSub = 1)))
        catalogue.ingestEpisodeDtos(
            1001,
            listOf(episodeDto(900_001L, number = 1, animeId = 1001)),
        )

        catalogue.saveProgress(1001, 900_001L, 8_000L, 0L)

        val card = catalogue.observeContinueWatchingItems(20).first().single()
        assertEquals(1001, card.anime.id)
        assertEquals(1, card.episodeNumber)
        assertEquals(8_000L, card.positionMs)
        assertEquals(0L, card.durationMs)
        assertEquals(null, card.fraction)
        assertEquals(listOf(900_001L), catalogue.observeHistory(200).first().map { it.episodeId })
    }
}
