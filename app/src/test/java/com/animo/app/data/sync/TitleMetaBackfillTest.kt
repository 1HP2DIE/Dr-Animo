package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers
import com.animo.app.player.tmdb.TitleMeta
import com.animo.app.player.tmdb.TitleMetaLookup
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queue behaviour and pure mapping rules of [TitleMetaBackfill] — no database, no network. */
class TitleMetaBackfillTest {

    private val targets = listOf(
        MetaTarget(id = 1, title = "Because This Is My First Life", year = 2017, isSeries = true, providerId = Providers.MOVIE_LINK, language = "hi"),
        MetaTarget(id = 2, title = "Unknown Drama", year = null, isSeries = true, providerId = Providers.KISSKH, language = null),
        MetaTarget(id = 3, title = "Offline Drama", year = 2020, isSeries = true, providerId = Providers.KISSKH, language = null),
    )

    private class Harness(private val rows: List<MetaTarget>) {
        val saved = mutableMapOf<Int, Pair<TitleMeta, Long>>()
        val marked = mutableListOf<Pair<Int, Long>>()
        val logs = mutableListOf<String>()
        val queries = mutableListOf<Int>()

        fun backfill(lookup: suspend (MetaTarget) -> TitleMetaLookup) = TitleMetaBackfill(
            rows = { limit ->
                queries += limit
                rows.take(limit)
            },
            lookup = lookup,
            save = { target, meta, at -> saved[target.id] = meta to at },
            mark = { id, at -> marked += id to at },
            now = { 1_795_000_000L },
            pause = {},
            log = { logs += it },
        )
    }

    private val koreanMeta = TitleMeta(
        imdbId = "tt7278588",
        isSeries = true,
        genres = listOf("Comedy", "Drama", "Romance"),
        country = "South Korea",
        description = "A house-poor man and a homeless woman become housemates.",
        year = 2017,
        tmdbId = 74074,
    )

    @Test
    fun `found rows are saved, unknowns are marked and transport failures stay queued`() = runBlocking {
        val harness = Harness(targets)
        val backfill = harness.backfill { target ->
            when (target.id) {
                1 -> TitleMetaLookup.Found(koreanMeta)
                2 -> TitleMetaLookup.NoMatch
                else -> TitleMetaLookup.Failed("network")
            }
        }

        val filled = backfill.backfill()

        assertEquals(1, filled)
        assertEquals(koreanMeta, harness.saved[1]?.first)
        assertEquals(1_795_000_000L, harness.saved[1]?.second)
        assertEquals(listOf(2 to 1_795_000_000L), harness.marked)
        // A deferred row is neither saved nor stamped, so the next run retries it.
        assertTrue(3 !in harness.saved)
        assertTrue(harness.marked.none { it.first == 3 })
        assertEquals(listOf(TitleMetaBackfill.DEFAULT_LIMIT), harness.queries)
        assertTrue(harness.logs.single().contains("1/3 rows enriched"))
    }

    @Test
    fun `limit bounds the queue and zero does no work`() = runBlocking {
        val harness = Harness(targets)
        val backfill = harness.backfill { TitleMetaLookup.Found(koreanMeta) }
        assertEquals(1, backfill.backfill(limit = 1))
        assertEquals(listOf(1), harness.queries)
        assertTrue(harness.saved.keys == setOf(1))

        val zero = Harness(targets)
        assertEquals(0, zero.backfill { TitleMetaLookup.Found(koreanMeta) }.backfill(limit = 0))
        assertTrue(zero.queries.isEmpty())
    }

    @Test
    fun `a throwing lookup is treated as a deferred row`() = runBlocking {
        val harness = Harness(targets.take(1))
        val filled = harness.backfill { throw IllegalStateException("boom") }.backfill()
        assertEquals(0, filled)
        assertTrue(harness.saved.isEmpty())
        assertTrue(harness.marked.isEmpty())
    }

    // ---------------------------------------------------------------- pure mappings

    @Test
    fun `genres are mapped onto the closed catalogue vocabulary`() {
        assertEquals(
            listOf("Drama", "romance", "Historical", "Sports", "Film Noir"),
            TitleMetaMapping.canonicalGenres(
                listOf("Drama", "romance", "History", "Sport", "Film-Noir", "Unknown Something"),
            ),
        )
    }

    @Test
    fun `country maps to the language of origin`() {
        assertEquals("ko", TitleMetaMapping.languageForCountry("South Korea"))
        assertEquals("ja", TitleMetaMapping.languageForCountry("Japan"))
        assertEquals("zh", TitleMetaMapping.languageForCountry("Hong Kong"))
        assertEquals("zh", TitleMetaMapping.languageForCountry("Taiwan"))
        assertEquals("th", TitleMetaMapping.languageForCountry("Thailand"))
        assertEquals("tl", TitleMetaMapping.languageForCountry("Philippines"))
        assertEquals("hi", TitleMetaMapping.languageForCountry("India"))
        assertEquals("en", TitleMetaMapping.languageForCountry("United States"))
        assertNull(TitleMetaMapping.languageForCountry(""))
        assertNull(TitleMetaMapping.languageForCountry("Atlantis"))
    }

    @Test
    fun `language is the audio language and never overwritten by the origin country`() {
        // MovieLink stamps "hi" (Hindi dub): a Korean drama stays Hindi-audio; its origin goes in
        // the separate `country` column (KR).
        assertEquals(
            "hi",
            TitleMetaMapping.mergedLanguage(current = "hi", providerDefault = "hi", country = "South Korea"),
        )
        // A language the title itself named (Telugu) stays too.
        assertEquals(
            "te",
            TitleMetaMapping.mergedLanguage(current = "te", providerDefault = "hi", country = "India"),
        )
        // KissKH rows have no audio language at all and take the country's as their original audio.
        assertEquals(
            "ja",
            TitleMetaMapping.mergedLanguage(current = null, providerDefault = null, country = "Japan"),
        )
        // Unknown country leaves an unstated language unstated instead of guessing.
        assertNull(TitleMetaMapping.mergedLanguage(current = null, providerDefault = null, country = ""))
    }

    @Test
    fun `country name maps to an ISO-3166 code`() {
        assertEquals("KR", TitleMetaMapping.countryCode("South Korea"))
        assertEquals("JP", TitleMetaMapping.countryCode("Japan"))
        assertEquals("CN", TitleMetaMapping.countryCode("China"))
        assertEquals("TW", TitleMetaMapping.countryCode("Taiwan"))
        assertEquals("HK", TitleMetaMapping.countryCode("Hong Kong"))
        assertEquals("TH", TitleMetaMapping.countryCode("Thailand"))
        assertEquals("PH", TitleMetaMapping.countryCode("Philippines"))
        assertEquals("IN", TitleMetaMapping.countryCode("India"))
        assertEquals("US", TitleMetaMapping.countryCode("United States"))
        assertEquals("GB", TitleMetaMapping.countryCode("United Kingdom"))
        assertNull(TitleMetaMapping.countryCode(""))
        assertNull(TitleMetaMapping.countryCode("Atlantis"))
    }

    @Test
    fun `resync keeps enriched metadata and fresh rows are untouched`() {
        val stored = SlugStamp(
            id = -2_050_000_000,
            slug = "kisskh-354",
            episodeCount = 16,
            detailFetchedAt = null,
            genres = "Comedy, Drama, Romance",
            language = "ko",
            description = "Housemates.",
            metaFetchedAt = 1_795_000_000L,
            country = "KR",
        )
        val fresh = baseEntity().copy(genres = "", language = null, description = "", country = null)
        val preserved = fresh.keepingEnrichment(stored)
        assertEquals("Comedy, Drama, Romance", preserved.genres)
        assertEquals("ko", preserved.language)
        assertEquals("Housemates.", preserved.description)
        assertEquals(1_795_000_000L, preserved.metaFetchedAt)
        assertEquals("KR", preserved.country)

        // Un-enriched previous state changes nothing.
        val untouched = fresh.keepingEnrichment(stored.copy(metaFetchedAt = null))
        assertEquals("", untouched.genres)
        assertNull(untouched.language)
        assertNull(untouched.metaFetchedAt)
        assertEquals(fresh, fresh.keepingEnrichment(null))
    }

    @Test
    fun `a listing row's own language wins back when meta never detected one`() {
        val stored = SlugStamp(
            id = 5,
            slug = "s",
            episodeCount = 0,
            detailFetchedAt = null,
            genres = "Drama",
            language = null,
            description = "",
            metaFetchedAt = 10L,
        )
        val row = baseEntity().copy(genres = "", language = "hi")
        val preserved = row.keepingEnrichment(stored)
        assertEquals("Drama", preserved.genres)
        assertEquals("hi", preserved.language)
    }

    private fun baseEntity() = AnimeEntity(
        id = -2_050_000_000,
        title = "Because This Is My First Life",
        alternative = "",
        titles = "",
        native = "",
        slug = "kisskh-354",
        rating = "",
        ratingNorm = "",
        poster = "",
        isDub = null,
        isSub = null,
        description = "",
        aired = "",
        season = "",
        seasonNorm = "",
        year = 2017,
        duration = "",
        status = "",
        statusNorm = "",
        score = null,
        malId = null,
        episodesDeclared = 16,
        episodeCount = 16,
        aniId = null,
        source = "kisskh",
        sId = 0L,
        backgroundImage = "",
        genres = "",
        studios = "",
        producers = "",
        type = "TV",
        updatedAt = "",
        updatedAtEpoch = 1L,
        nextAirAt = null,
        nextAirEp = null,
        detailFetchedAt = null,
        providerId = Providers.KISSKH,
        contentKind = ContentKind.SERIES.name,
    )
}
