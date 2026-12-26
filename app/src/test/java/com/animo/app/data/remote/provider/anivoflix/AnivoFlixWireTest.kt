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
