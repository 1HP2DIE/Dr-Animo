package com.animo.app.data.remote.provider.anivoflix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are trimmed captures of the WebChannel wire shapes: handshake control frame
 * `[[0,["c","<SID>","",8,…]]]` and a length-prefixed back-channel stream ending in a
 * `CURRENT` targetChange. Firestore `Document.fields` use the server's typed JSON values.
 */
class AnivoFlixWireTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("anivoflix/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `handshake control frame yields the session id`() {
        val batch = AnivoFlixWire.parseChannelBody(fixture("handshake.txt"))

        assertEquals("test-sid", batch.sid)
        assertTrue(batch.titles.isEmpty())
        assertFalse(batch.complete)
        assertNull(batch.error)
    }

    @Test
    fun `parses a length prefixed listen stream into typed titles`() {
        val batch = AnivoFlixWire.parseChannelBody(fixture("listen_page.txt"))

        assertTrue(batch.complete)
        assertNull(batch.error)
        assertEquals(2, batch.titles.size)

        val movie = batch.titles[0]
        assertEquals("doc_hindi_movie", movie.id)
        assertEquals("Jawan Hindi", movie.title)
        assertEquals("Movie", movie.type)
        assertTrue(movie.isMovie)
        assertEquals(2023, movie.year)
        assertEquals("https://img.example.invalid/jawan.jpg", movie.poster)
        assertEquals("https://img.example.invalid/jawan-bg.jpg", movie.backdrop)
        assertEquals("A Hindi action drama.", movie.description)
        assertEquals(listOf("Action", "Thriller"), movie.genres)
        assertEquals(listOf("Hindi", "Tamil"), movie.languages)
        assertEquals("1080p", movie.quality)
        assertEquals("https://link.example.invalid/#abc", movie.link)
        assertEquals("https://link.example.invalid/#abc", movie.videoUrl)
        assertEquals("https://dl.example.invalid/jawan.mp4", movie.downloadUrl)

        val series = batch.titles[1]
        assertEquals("doc_tamil_series", series.id)
        assertEquals("Tamil Drama Serial", series.title)
        assertEquals("Series", series.type)
        assertFalse(series.isMovie)
        assertEquals(2024, series.year)
        assertEquals(listOf("Drama", "Family"), series.genres)
        assertEquals(listOf("Tamil"), series.languages)
        // No video_url: the document's download_url is the published link.
        assertEquals("https://dl.example.invalid/tamil.mp4", series.link)
    }

    @Test
    fun `stream parser reassembles frames split across network chunks`() {
        val body = fixture("listen_page.txt").toByteArray(Charsets.UTF_8)
        val parser = AnivoFlixWire.ChannelStreamParser()
        val frames = ArrayList<String>()
        body.toList().forEach { byte ->
            parser.feed(byteArrayOf(byte))
            frames += parser.drainFrames()
        }
        val batch = AnivoFlixWire.parseFrames(frames)

        assertTrue(batch.complete)
        assertEquals(2, batch.titles.size)
    }

    @Test
    fun `a frame split across two length-prefixed chunks is reassembled`() {
        // A 100-document snapshot arrives as one ~900 KB array split across several chunks, so a
        // chunk boundary is not a frame boundary; the parser must join the payload first.
        val body = """111
[[3,[{"documentChange":{"document":{"name":"projects/anivoflix/databases/(default)/documents/movies/split_doc",101
"fields":{"title":{"stringValue":"Split Title"},"type":{"stringValue":"Movie"}}},"targetIds":[2]}}]]]71
[[4,[{"targetChange":{"targetChangeType":"CURRENT","targetIds":[2]}}]]]"""
        val batch = AnivoFlixWire.parseChannelBody(body)

        assertTrue(batch.complete)
        assertEquals(1, batch.titles.size)
        assertEquals("split_doc", batch.titles.single().id)
        assertEquals("Split Title", batch.titles.single().title)
    }

    @Test
    fun `listen request encodes collection order limit and offset`() {
        val database = "projects/anivoflix/databases/(default)"
        val first = AnivoFlixWire.listenRequest(database, offset = 0, limit = 100)
        assertTrue(first.contains("\"database\":\"$database\""))
        assertTrue(first.contains("\"collectionId\":\"movies\""))
        assertTrue(first.contains("\"fieldPath\":\"__name__\""))
        assertTrue(first.contains("\"limit\":100"))
        assertFalse(first.contains("\"offset\""))

        val second = AnivoFlixWire.listenRequest(database, offset = 200, limit = 50)
        assertTrue(second.contains("\"limit\":50"))
        assertTrue(second.contains("\"offset\":200"))
    }

    private val seasonsFrame = """[[3,[{"documentChange":{"document":{"name":"projects/anivoflix/databases/(default)/documents/movies/9NuNgpJYyKnxd5N5f7vC/seasons/tVumMtsvl0alpBXZdzo0","fields":{"title":{"stringValue":"Season 1"},"season_number":{"integerValue":"1"}}},"targetIds":[2]}}]]]"""

    private val seasonsCurrent = """[[4,[{"targetChange":{"targetChangeType":"CURRENT","targetIds":[2]}}]]]"""

    private val episodesFrame = """[[3,[{"documentChange":{"document":{"name":"projects/anivoflix/databases/(default)/documents/movies/9NuNgpJYyKnxd5N5f7vC/seasons/tVumMtsvl0alpBXZdzo0/episodes/3Jqh92fdl9WPRSoj7WkT","fields":{"episode_number":{"integerValue":"6"},"title":{"stringValue":"Episode 6"},"url":{"stringValue":"https://toxcloud.info/embed/VqdfAgeS2k5pCGJc"},"download_url":{"stringValue":"https://toxcloud.info/file/VqdfAgeS2k5pCGJc"}}},"targetIds":[2]}}]]]"""

    private val episodesCurrent = """[[4,[{"targetChange":{"targetChangeType":"CURRENT","targetIds":[2]}}]]]"""

    private val movieEpisodeFrame = """[[3,[{"documentChange":{"document":{"name":"projects/anivoflix/databases/(default)/documents/movies/UiQR/sq/seasons/aeTA/episodes/walmglJ0PPrkiIzWseoC","fields":{"episode_number":{"stringValue":"1080p"},"title":{"stringValue":"Quality 1"},"url":{"stringValue":"https://toxcloud.info/embed/HR96AvgRB4qLBY4J"}}},"targetIds":[2]}}]]]"""

    @Test
    fun `season documents parse id number and title`() {
        val batch = AnivoFlixWire.parseSeasonsFrame(seasonsFrame)
        assertTrue(AnivoFlixWire.parseSeasonsFrame(seasonsCurrent).complete)

        assertNull(batch.error)
        assertEquals(1, batch.docs.size)
        val season = batch.docs.single()
        assertEquals("tVumMtsvl0alpBXZdzo0", season.id)
        assertEquals(1, season.number)
        assertEquals("Season 1", season.title)
    }

    @Test
    fun `episode documents parse number title and the embed link`() {
        val batch = AnivoFlixWire.parseEpisodesFrame(episodesFrame)
        assertTrue(AnivoFlixWire.parseEpisodesFrame(episodesCurrent).complete)

        val episode = batch.docs.single()
        assertEquals("3Jqh92fdl9WPRSoj7WkT", episode.id)
        assertEquals(6, episode.number)
        assertEquals("6", episode.label)
        assertEquals("Episode 6", episode.title)
        assertEquals("https://toxcloud.info/embed/VqdfAgeS2k5pCGJc", episode.url)
        assertEquals("https://toxcloud.info/file/VqdfAgeS2k5pCGJc", episode.downloadUrl)
        assertEquals("https://toxcloud.info/embed/VqdfAgeS2k5pCGJc", episode.playUrl)
    }

    @Test
    fun `a movie quality label is kept as text instead of a numeric episode number`() {
        val episode = AnivoFlixWire.parseEpisodesFrame(movieEpisodeFrame).docs.single()

        assertNull(episode.number)
        assertEquals("1080p", episode.label)
        assertEquals("Quality 1", episode.title)
        assertEquals("https://toxcloud.info/embed/HR96AvgRB4qLBY4J", episode.playUrl)
    }

    @Test
    fun `subcollection listen request carries the parent document path`() {
        val database = "projects/anivoflix/databases/(default)"
        val request = AnivoFlixWire.listenRequest(
            database = database,
            offset = 0,
            limit = 200,
            collectionId = "episodes",
            parentDocument = "movies/9Nu/seasons/tVum/",
        )
        assertTrue(request.contains("\"parent\":\"$database/documents/movies/9Nu/seasons/tVum\""))
        assertTrue(request.contains("\"collectionId\":\"episodes\""))
        assertFalse(request.contains("\"offset\""))

        val topLevel = AnivoFlixWire.listenRequest(database, 0, 100, collectionId = "movies")
        assertTrue(topLevel.contains("\"parent\":\"$database/documents\""))
    }

    @Test
    fun `error status degrades to a host-free message`() {
        val batch = AnivoFlixWire.parseChannelBody(
            """{"error":{"code":403,"status":"PERMISSION_DENIED","message":"https://example.invalid denied"}}""",
        )

        assertNotNull(batch.error)
        assertTrue(batch.error!!.contains("PERMISSION_DENIED"))
        assertFalse(batch.error!!.contains("example.invalid"))
        assertFalse(batch.complete)
    }

    @Test
    fun `malformed bodies degrade to an empty batch`() {
        val batch = AnivoFlixWire.parseChannelBody("not json")
        assertTrue(batch.titles.isEmpty())
        assertNull(batch.sid)
        assertFalse(batch.complete)
        assertNull(batch.error)
    }
}
