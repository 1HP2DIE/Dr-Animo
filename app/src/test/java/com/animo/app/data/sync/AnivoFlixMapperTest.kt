package com.animo.app.data.sync

import com.animo.app.data.hindi.HindiIds
import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixTitle
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixWire
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnivoFlixMapperTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("anivoflix/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private val parsed: List<AnivoFlixTitle> =
        AnivoFlixWire.parseChannelBody(fixture("listen_page.txt")).titles

    // ---------------------------------------------------------------- id band

    @Test
    fun `anivoflix ids are stable, negative and disjoint from every other band`() {
        val ids = (1..500).map { CatalogIds.forAnivoFlix("doc-$it") }

        assertEquals("same key twice", ids.first(), CatalogIds.forAnivoFlix("doc-1"))
        ids.forEach { id ->
            assertTrue("$id must be AnivoFlix", CatalogIds.isAnivoFlix(id))
            assertTrue("$id below band", id >= CatalogIds.ANIVOFLIX_MIN)
            assertTrue("$id above band", id <= CatalogIds.ANIVOFLIX_MAX)
            assertFalse("$id must not be Hindi", CatalogIds.isHindi(id))
            assertFalse("$id must not be MovieLink", CatalogIds.isMovieLink(id))
            assertFalse("$id must not be Cinemeta", CatalogIds.isCinemeta(id))
            assertNull("$id must have no Hindi origin", HindiIds.originOf(id))
            assertNull("$id must not decode as a rare post", HindiIds.rarePostId(id))
        }
    }

    @Test
    fun `tmdb countries on a document map to an origin country code`() {
        val title = AnivoFlixTitle(
            id = "doc_kr_drama",
            title = "Our First Love",
            type = "Series",
            languages = listOf("Hindi"),
            countries = listOf("South Korea"),
        )
        val row = AnivoFlixRows.row(title, previous = null, now = 1_000L)
        assertEquals("KR", row.country)
        // Audio language stays the catalogue's own (Hindi dub) — origin is a separate column.
        assertEquals("hi", row.language)

        val unknown = AnivoFlixRows.row(
            AnivoFlixTitle(id = "doc_x", title = "X", type = "Movie", countries = listOf("Atlantis")),
            previous = null,
            now = 1L,
        )
        assertEquals(null, unknown.country)
    }

    @Test
    fun `existing Cinemeta and Hindi boundaries are unchanged`() {
        // Cinemeta ids are exactly the base formula's (mod CINEMETA_WIDTH from CINEMETA_MAX).
        val key = "movie/tt0137523"
        val expected = run {
            var hash = 0x811C9DC5L
            for (byte in key.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toLong() and 0xFFL)
                hash = (hash * 0x01000193L) and 0xFFFFFFFFL
            }
            CatalogIds.CINEMETA_MAX - (hash % CatalogIds.CINEMETA_WIDTH).toInt()
        }
        assertEquals(expected, CatalogIds.forCinemetaKey(key))
        assertTrue(CatalogIds.isCinemeta(expected))

        assertTrue(CatalogIds.isHindi(-1))
        assertTrue(CatalogIds.isHindi(-1_889_999_999))
        assertTrue(CatalogIds.isHindi(-1_000_000_000))
        assertFalse(CatalogIds.isHindi(-1_890_000_000)) // AnivoFlix max
        assertFalse(CatalogIds.isHindi(CatalogIds.ANIVOFLIX_MIN))
        assertFalse(CatalogIds.isHindi(-1_900_000_000)) // KissKH max
        assertFalse(CatalogIds.isHindi(-2_000_000_000))
        assertFalse(CatalogIds.isHindi(Int.MIN_VALUE))
        assertTrue(CatalogIds.isCinemeta(Int.MIN_VALUE))
        assertTrue(CatalogIds.isMovieLink(CatalogIds.MOVIE_LINK_MIN))

        // Inside the returned Hindi band the rareanimes derivation is unchanged.
        assertEquals(-1_000_000_001, HindiIds.rare(1))
        assertEquals(1, HindiIds.rarePostId(-1_000_000_001))
        assertEquals(-1_889_999_999, HindiIds.rare(889_999_999))
        assertEquals(889_999_999, HindiIds.rarePostId(-1_889_999_999))
        // A post id whose id would land in the carve-out is rejected instead of colliding.
        var rejected = false
        try {
            val postId = -CatalogIds.ANIVOFLIX_MIN - 1_000_000_000
            HindiIds.rare(postId)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue("post id landing in AnivoFlix band should be rejected", rejected)
    }

    // ---------------------------------------------------------------- rows

    @Test
    fun `hindi movie maps to a MOVIE row in the anivoflix band`() {
        val title = parsed[0]
        val row = AnivoFlixRows.row(title, previous = null, now = 1_000L)

        assertEquals(CatalogIds.forAnivoFlix("doc_hindi_movie"), row.id)
        assertTrue(CatalogIds.isAnivoFlix(row.id))
        assertEquals("Jawan Hindi", row.title)
        assertEquals("anivoflix-doc_hindi_movie", row.slug)
        assertEquals("Movie", row.type)
        assertEquals("MOVIE", row.contentKind)
        assertEquals(1, row.episodeCount)
        assertEquals(2023, row.year)
        assertEquals("https://img.example.invalid/jawan.jpg", row.poster)
        assertEquals("https://img.example.invalid/jawan-bg.jpg", row.backgroundImage)
        assertEquals("A Hindi action drama.", row.description)
        assertEquals("Action, Thriller", row.genres)
        assertEquals(Providers.ANIVOFLIX, row.providerId)
        assertEquals("hi", row.language)
        assertEquals("doc_hindi_movie", row.originUrl)
        assertEquals(1_000L, row.updatedAtEpoch)
        assertEquals(AnivoFlixRows.SOURCE, row.source)
    }

    @Test
    fun `tamil series maps to a SERIES row with its own language`() {
        val title = parsed[1]
        val row = AnivoFlixRows.row(title, previous = null, now = 2_000L)

        assertEquals(ContentKind.SERIES.name, row.contentKind)
        assertEquals("TV", row.type)
        assertEquals("ta", row.language)
        assertEquals("Drama, Family", row.genres)
        assertEquals(2024, row.year)
        assertEquals(0, row.episodeCount)
        assertEquals(null, row.isDub)
        assertEquals("anivoflix-doc_tamil_series", row.slug)
        assertEquals("doc_tamil_series", row.originUrl)
    }

    @Test
    fun `previous detail state is carried forward`() {
        val title = parsed[1]
        val previous = SlugStamp(
            id = CatalogIds.forAnivoFlix(title.id),
            slug = AnivoFlixRows.slugOf(title),
            episodeCount = 12,
            detailFetchedAt = 777L,
        )
        val row = AnivoFlixRows.row(title, previous = previous, now = 3_000L)

        assertEquals(12, row.episodeCount)
        assertEquals(777L, row.detailFetchedAt)
        assertEquals("anivoflix-doc_tamil_series", row.slug)
        assertFalse(row.slug.isEmpty())
    }
}
