package com.animo.app.player.anizone

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AniZone Alpine/JSON.parse payloads (search, series episodes, episode player) parsed offline. */
class AniZoneProtocolTest {

    private fun fixture(path: String): String =
        File("src/test/resources/$path").readText()

    @Test
    fun `search page items yield slug, titles and start year`() {
        val hits = AniZoneProtocol.searchHits(fixture("anizone/search.html"))
        assertEquals(2, hits.size)
        val first = hits[0]
        assertEquals("mdkytdqp", first.slug)
        assertEquals("Sousou no Frieren", first.title)
        assertTrue(first.titles.contains("Frieren: Beyond Journey`s End"))
        assertEquals(2023, first.year)
        assertEquals(28, first.episodeCount)
        assertEquals("TV Series", first.type)

        val picked = AniZoneProtocol.pick(hits, listOf("Sousou no Frieren"), year = 2023)
        assertEquals("mdkytdqp", picked?.slug)
        assertNull(AniZoneProtocol.pick(hits, listOf("Unrelated Show")))
    }

    @Test
    fun `series page episodes are read from the items array in order`() {
        val episodes = AniZoneProtocol.episodes(fixture("anizone/series.html"))
        assertEquals(listOf(1, 2, 3), episodes.map { it.number })
        assertEquals("The Journey`s End", episodes[0].title)
    }

    @Test
    fun `episode page yields the multi-audio master and its subtitles`() {
        val playback = AniZoneProtocol.playback(fixture("anizone/episode.html"))
        assertNotNull(playback)
        assertEquals(
            "https://cdn.example/a7305a5d-5bc8-4944-843a-f8675561b940/master.m3u8",
            playback!!.url,
        )
        assertEquals("https://cdn.example/a7305a5d-5bc8-4944-843a-f8675561b940/storyboard.vtt", playback.storyboard)
        assertTrue(playback.subtitles.isNotEmpty())
        val english = playback.subtitles.first { it.language == "en" }
        assertEquals("English (US)", english.label)
        assertTrue(english.isDefault)
        assertTrue(english.forced)
        assertTrue(english.url.startsWith("https://cdn.example/"))
        assertTrue(playback.subtitles.any { it.language == "ar" && it.format == "ass" })
        assertFalse(playback.subtitles.first { it.language == "ar" }.isDefault)
    }

    @Test
    fun `playback is null without a vidstack player payload`() {
        assertNull(AniZoneProtocol.playback("<html></html>"))
        assertNull(AniZoneProtocol.playback("""x-data="vidstackPlayer(JSON.parse('{\u0022src\u0022:\u0022\u0022}'))""""))
    }

    @Test
    fun `master playlist audio renditions are read for language detection`() {
        val audio = AniZoneProtocol.audioLanguages(fixture("anizone/master.m3u8"))
        assertEquals(listOf("hi", "en", "ja"), audio)
        assertTrue(AniZoneProtocol.audioLanguages("#EXTM3U\n").isEmpty())
    }

    @Test
    fun `js string unescape decodes unicode escapes and keeps the json slash escape`() {
        val decoded = AniZoneProtocol.jsUnescape("""{\u0022src\u0022:\u0022https:\\\/\\\/cdn.example\\\/a.m3u8\u0022}""")
        assertEquals("""{"src":"https:\/\/cdn.example\/a.m3u8"}""", decoded)
        val parsed = AniZoneProtocol.playback(
            """x-data="vidstackPlayer(JSON.parse('{\u0022src\u0022:\u0022https:\\\/\\\/cdn.example\\\/a.m3u8\u0022}'))"""",
        )
        assertEquals("https://cdn.example/a.m3u8", parsed?.url)
    }
}
