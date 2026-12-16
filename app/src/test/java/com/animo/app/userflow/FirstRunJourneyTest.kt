package com.animo.app.userflow

import com.animo.app.data.local.FilterSql
import com.animo.app.data.local.FtsQuery
import com.animo.app.data.remote.provider.movielink.MovieLinkCard
import com.animo.app.data.remote.provider.movielink.MovieLinkKind
import com.animo.app.data.remote.toEntity
import com.animo.app.data.sync.MovieLinkRows
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.SortOrder
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers
import com.animo.app.data.hindi.HindiIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Journey 1 — first run.
 *
 * An empty install (no catalogue rows) → the provider sync lands rows through the real DTO mapper
 * → Home shelves split by catalogue → browse/filter uses the real filter helpers → search finds a
 * title through FTS query construction.
 */
class FirstRunJourneyTest {

    private fun originalRows() = listOf(
        animeDto(
            id = 1001,
            title = "Frieren: Beyond Journey's End",
            alternative = "Sousou no Frieren",
            status = "Currently Airing",
            episodes = "28",
            year = 2023,
            score = "9.30",
            isSub = 28,
            genres = listOf("Adventure", "Fantasy"),
            updatedAt = "2026-11-16 17:40:55",
        ),
        animeDto(
            id = 1002,
            title = "A Silent Voice",
            status = "Finished Airing",
            episodes = "1",
            year = 2016,
            score = "8.90",
            isSub = 1,
            genres = listOf("Drama", "Romance"),
            type = listOf("Movie"),
            updatedAt = "2026-11-15 09:00:00",
        ),
        animeDto(
            id = 1003,
            title = "Re:Zero - Starting Life in Another World",
            alternative = "Re:Zero kara Hajimeru Isekai Seikatsu",
            status = "Currently Airing",
            episodes = "25",
            year = 2016,
            score = "8.20",
            isSub = 25,
            genres = listOf("Drama", "Fantasy"),
            updatedAt = "2026-11-14 09:00:00",
        ),
        animeDto(
            id = 1004,
            title = "86 Eighty-Six",
            status = "Finished Airing",
            episodes = "23",
            year = 2021,
            score = "8.60",
            isSub = 23,
            genres = listOf("Action", "Drama"),
            updatedAt = "2026-11-13 09:00:00",
        ),
    )

    private fun hindiEntity() = animeDto(
        id = 2001,
        title = "Naruto (Hindi)",
        status = "Currently Airing",
        episodes = "220",
        year = 2002,
        score = "8.00",
        isSub = 220,
        isDub = 220,
        genres = listOf("Action", "Adventure"),
        updatedAt = "2026-11-12 09:00:00",
    ).toEntity().copy(
        id = HindiIds.toono("naruto-hindi"),
        slug = "hindi-naruto",
        providerId = Providers.HINDI,
        language = "hi",
        contentKind = ContentKind.ANIME.name,
        originUrl = "https://toono.invalid/series/naruto-hindi/",
    )

    private fun movieLinkEntity() = MovieLinkRows.row(
        card = MovieLinkCard(
            seriesId = "movie/jawan-2023",
            title = "Jawan",
            year = 2023,
            poster = "/jawan.jpg",
            kind = MovieLinkKind.MOVIE,
            tags = listOf("Action", "Thriller"),
        ),
        previous = null,
        poster = "https://mirror.invalid/jawan.jpg",
        now = 1_795_000_000L,
    )

    private fun populate(catalogue: InMemoryCatalogue): InMemoryCatalogue {
        catalogue.ingestDtos(originalRows())
        catalogue.ingestEntity(hindiEntity())
        catalogue.ingestEntity(movieLinkEntity())
        return catalogue
    }

    // ---------------------------------------------------------------- empty install

    @Test
    fun `a fresh install has no shelves, no results and no filter facets`() = runBlocking {
        val catalogue = InMemoryCatalogue()

        assertEquals(0, catalogue.catalogSize())
        assertTrue(catalogue.observeRecentOriginal(24).first().isEmpty())
        assertTrue(catalogue.observeRecentHindi(20).first().isEmpty())
        assertTrue(catalogue.observeTopRated(20).first().isEmpty())
        assertTrue(catalogue.observeContinueWatchingItems(20).first().isEmpty())
        assertTrue(catalogue.observeHistory(200).first().isEmpty())
        assertTrue(catalogue.search("", Filters(), 60, 0).first().isEmpty())
        assertTrue(catalogue.search("frieren", Filters(), 60, 0).first().isEmpty())

        val counts = catalogue.counts()
        assertEquals(0, counts.original)
        assertEquals(0, counts.hindi)
        assertEquals(0, counts.total)

        val facets = catalogue.observeFacets().first()
        assertTrue(facets.genres.isEmpty())
        assertTrue(facets.years.isEmpty())
        assertTrue(facets.languages.isEmpty())
        assertTrue(facets.providers.isEmpty())
        assertTrue(SyncState.IDLE == catalogue.sync.first().state)
    }

    // ---------------------------------------------------------------- first sync -> home

    @Test
    fun `the first sync fills home shelves split by catalogue`() = runBlocking {
        val catalogue = InMemoryCatalogue()
        catalogue.refreshAction = {
            populate(catalogue)
            Result.success(Unit)
        }

        val result = catalogue.refreshCatalog(force = false)

        assertTrue(result.isSuccess)
        assertEquals(listOf(false), catalogue.refreshCalls)
        val sync = catalogue.sync.first()
        assertEquals(SyncState.IDLE, sync.state)
        assertEquals(1, sync.done)
        assertEquals(1, sync.total)

        val recentOriginal = catalogue.observeRecentOriginal(24).first()
        assertEquals(
            listOf("Frieren: Beyond Journey's End", "A Silent Voice", "Re:Zero - Starting Life in Another World", "86 Eighty-Six"),
            recentOriginal.map { it.title },
        )
        // The original shelf never leaks the other two catalogues.
        assertTrue(recentOriginal.all { it.id > 0 })
        assertTrue(recentOriginal.all { it.providerId == Providers.ORIGINAL })

        val recentHindi = catalogue.observeRecentHindi(20).first()
        assertEquals(listOf("Naruto (Hindi)"), recentHindi.map { it.title })
        // MovieLink rows are negative too, so the Hindi shelf must not treat them as Hindi.
        assertFalse(recentHindi.any { it.isMovieLink })

        val topRated = catalogue.observeTopRated(20).first()
        assertEquals(
            listOf("Frieren: Beyond Journey's End", "A Silent Voice", "86 Eighty-Six", "Re:Zero - Starting Life in Another World"),
            topRated.map { it.title },
        )
        assertTrue(topRated.all { it.id > 0 && it.score != null })

        val counts = catalogue.counts()
        assertEquals(4, counts.original)
        assertEquals(1, counts.hindi)
        assertEquals(5, counts.total)
        assertEquals(6, catalogue.catalogSize())

        val facets = catalogue.observeFacets().first()
        assertEquals(listOf("hi", "ja"), facets.languages)
        assertEquals(listOf(Providers.ORIGINAL, Providers.HINDI, Providers.MOVIE_LINK), facets.providers)
        assertEquals(listOf("2023", "2021", "2016", "2002"), facets.years.map { it.toString() })
    }

    // ---------------------------------------------------------------- browse + filter

    @Test
    fun `browse filters narrow the catalogue with and semantics`() = runBlocking {
        val catalogue = populate(InMemoryCatalogue())

        suspend fun titles(filters: Filters, query: String = "") =
            catalogue.search(query, filters, 60, 0).first().map { it.title }

        assertEquals(6, titles(Filters()).size)

        // Every selected genre must be on the row — narrowing, not widening.
        assertEquals(
            listOf("Naruto (Hindi)"),
            titles(Filters(genres = setOf("action", "adventure"))),
        )
        assertEquals(
            setOf("Frieren: Beyond Journey's End", "Re:Zero - Starting Life in Another World"),
            titles(Filters(genres = setOf("Fantasy"))).toSet(),
        )

        assertEquals(
            setOf("Frieren: Beyond Journey's End", "Jawan"),
            titles(Filters(yearFrom = 2023, yearTo = 2023)).toSet(),
        )
        assertEquals(
            setOf(
                "Frieren: Beyond Journey's End",
                "Re:Zero - Starting Life in Another World",
                "86 Eighty-Six",
                "Naruto (Hindi)",
            ),
            titles(Filters(type = "TV")).toSet(),
        )
        assertEquals(
            setOf("A Silent Voice", "Jawan"),
            titles(Filters(type = "Movie")).toSet(),
        )
        assertEquals(
            setOf("Frieren: Beyond Journey's End", "Re:Zero - Starting Life in Another World", "Naruto (Hindi)"),
            titles(Filters(status = "airing")).toSet(),
        )
        assertEquals(
            setOf("A Silent Voice", "86 Eighty-Six"),
            titles(Filters(status = "finished")).toSet(),
        )
        assertEquals(listOf("Re:Zero - Starting Life in Another World"), titles(Filters(letter = 'R')))
        assertEquals(listOf("A Silent Voice"), titles(Filters(letter = 'a')))
        assertEquals(listOf("86 Eighty-Six"), titles(Filters(letter = '#')))

        // Counts, not flags: a title with no dub episode count never matches.
        assertEquals(listOf("Naruto (Hindi)"), titles(Filters(hasDub = true)))

        assertEquals(
            setOf("Naruto (Hindi)", "Jawan"),
            titles(Filters(languages = setOf("HI"))).toSet(),
        )
        assertEquals(setOf("Frieren: Beyond Journey's End"), titles(Filters(languages = setOf("ja"), genres = setOf("Adventure"))).toSet())
        assertTrue(titles(Filters(providers = setOf(Providers.MOVIE_LINK))).containsExactly("Jawan"))
        assertTrue(titles(Filters(providers = setOf(Providers.HINDI))).containsExactly("Naruto (Hindi)"))
        assertEquals(4, titles(Filters(providers = setOf(Providers.ORIGINAL))).size)

        // Content kinds: originals are ANIME even when their format is Movie; MovieLink owns MOVIE.
        assertEquals(listOf("Jawan"), titles(Filters(kinds = setOf(ContentKind.MOVIE))))
        assertEquals(5, titles(Filters(kinds = setOf(ContentKind.ANIME))).size)
        assertTrue(titles(Filters(kinds = setOf(ContentKind.SERIES))).isEmpty())

        // Hindi rail excludes MovieLink rows even though both are negative.
        assertEquals(listOf("Naruto (Hindi)"), titles(Filters(hindiOnly = true)))
    }

    @Test
    fun `sort orders match the SQL ordering rules`() = runBlocking {
        val catalogue = populate(InMemoryCatalogue())

        suspend fun titles(sort: SortOrder) =
            catalogue.search("", Filters(sort = sort), 60, 0).first().map { it.title }

        assertEquals(
            listOf(
                "86 Eighty-Six",
                "A Silent Voice",
                "Frieren: Beyond Journey's End",
                "Jawan",
                "Naruto (Hindi)",
                "Re:Zero - Starting Life in Another World",
            ),
            titles(SortOrder.TITLE_ASC),
        )
        assertEquals(titles(SortOrder.TITLE_ASC).reversed(), titles(SortOrder.TITLE_DESC))

        assertEquals(
            listOf(
                "Frieren: Beyond Journey's End",
                "Jawan",
                "86 Eighty-Six",
                "Re:Zero - Starting Life in Another World",
                "A Silent Voice",
                "Naruto (Hindi)",
            ),
            titles(SortOrder.YEAR_DESC),
        )
        // Rows with a null score sort last; Jawan has no score.
        assertEquals(
            listOf(
                "Frieren: Beyond Journey's End",
                "A Silent Voice",
                "86 Eighty-Six",
                "Re:Zero - Starting Life in Another World",
                "Naruto (Hindi)",
                "Jawan",
            ),
            titles(SortOrder.SCORE_DESC),
        )

        // Default RECENT is newest updated first.
        val recent = catalogue.observeRecent(10).first()
        assertEquals(recent.map { it.title }, titles(SortOrder.RECENT))
        assertTrue(recent.zipWithNext().all { (a, b) -> a.updatedAtEpoch >= b.updatedAtEpoch })
    }

    // ---------------------------------------------------------------- search

    @Test
    fun `search finds titles by title, alternate title and across catalogues`() = runBlocking {
        val catalogue = populate(InMemoryCatalogue())

        suspend fun titles(query: String) =
            catalogue.search(query, Filters(), 60, 0).first().map { it.title }

        assertEquals(listOf("Frieren: Beyond Journey's End"), titles("frie"))
        assertEquals(listOf("Frieren: Beyond Journey's End"), titles("Sousou"))
        assertEquals(listOf("Re:Zero - Starting Life in Another World"), titles("Re:Zero\""))
        assertEquals(listOf("Re:Zero - Starting Life in Another World"), titles("re  zero"))
        // A Hindi title is an ordinary row: search never needs to know which catalogue owns it.
        assertEquals(listOf("Naruto (Hindi)"), titles("naruto"))
        assertTrue(titles("zzzzz").isEmpty())

        // The SQL statement built for the same search keeps the FTS clause and binds every value.
        val query = FilterSql.build(
            match = FtsQuery.build("frie"),
            filters = Filters(genres = setOf("Fantasy"), sort = SortOrder.TITLE_ASC),
            limit = 60,
            offset = 0,
        )
        assertTrue(query.sql.contains("anime_fts MATCH ?"))
        assertEquals(listOf<Any?>("frie*", "fantasy", 60, 0), query.args)
    }

    @Test
    fun `facets only offer real catalogue values`() = runBlocking {
        val catalogue = populate(InMemoryCatalogue())

        val facets = catalogue.observeFacets().first()

        assertTrue(facets.genres.containsAll(listOf("Action", "Adventure", "Drama", "Fantasy", "Romance")))
        // A genre chip never offers something that returns zero rows.
        facets.genres.forEach { genre ->
            assertTrue("$genre matched nothing", catalogue.search("", Filters(genres = setOf(genre)), 60, 0).first().isNotEmpty())
        }
        assertTrue(facets.years.containsAll(listOf(2023, 2021, 2016, 2002)))
        assertEquals(facets.years.sortedDescending(), facets.years)
        assertTrue(facets.types.containsAll(listOf("TV", "Movie")))
        assertEquals(listOf("airing", "finished"), facets.statuses)
        assertTrue(facets.letters.containsAll(listOf('8', 'A', 'F', 'J', 'N', 'R')))
        assertEquals(listOf("hi", "ja"), facets.languages)
        assertEquals(listOf(Providers.ORIGINAL, Providers.HINDI, Providers.MOVIE_LINK), facets.providers)
        assertFalse(facets.providers.any { it.isBlank() })
    }

    private fun List<String>.containsExactly(vararg expected: String): Boolean = this == expected.toList()
}
