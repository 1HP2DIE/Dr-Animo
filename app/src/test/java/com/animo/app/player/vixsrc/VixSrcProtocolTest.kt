package com.animo.app.player.vixsrc

import com.animo.app.domain.model.AudioTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are live captures from 2026-12-26 (`movie/550`, `tv/1399/2/5`, embed `170060` and its
 * HLS master), so the parser is verified against the real wire format.
 */
class VixSrcProtocolTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("vixsrc/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `api src parses the relative embed path with its query`() {
        val movie = VixSrcProtocol.parseSrc(fixture("api_movie_550.json"))
        assertNotNull(movie)
        assertTrue(movie!!.startsWith("/embed/170060?token="))
        assertTrue(movie.contains("&expires="))

        val tv = VixSrcProtocol.parseSrc(fixture("api_tv_1399_2_5.json"))
        assertNotNull(tv)
        assertTrue(tv!!.startsWith("/embed/629750?token="))
        assertTrue(tv.contains("&d="))
    }

    @Test
    fun `api src rejects error pages and missing fields`() {
        assertNull(VixSrcProtocol.parseSrc("""{"error":"Not found"}"""))
        assertNull(VixSrcProtocol.parseSrc("""{"src":""}"""))
        assertNull(VixSrcProtocol.parseSrc("""{"src":null}"""))
        assertNull(VixSrcProtocol.parseSrc("<html>Not Found</html>"))
        assertNull(VixSrcProtocol.parseSrc(""))
    }

    @Test
    fun `embed parses both streams and the js masterPlaylist object`() {
        val embed = VixSrcProtocol.parseEmbed(fixture("embed_movie_170060.html"))
        assertNotNull(embed)
        embed!!

        assertEquals(listOf("Server1", "Server2"), embed.streams.map { it.name })
        assertTrue(embed.streams[0].active)
        assertFalse(embed.streams[1].active)
        assertTrue(embed.streams[0].url.endsWith("/playlist/170060?cf=1"))

        val master = embed.masterPlaylist
        assertNotNull(master)
        assertEquals("https://vixsrc.to/playlist/170060", master!!.url)
        assertEquals("2f09064fee90075c2948f5ff5b5083ce", master.params["token"])
        assertEquals("1803491489", master.params["expires"])
        assertEquals("", master.params["asn"])
    }

    @Test
    fun `embed without any playlist config returns null`() {
        assertNull(VixSrcProtocol.parseEmbed("<html><body>nothing</body></html>"))
        assertNull(VixSrcProtocol.parseEmbed(""))
    }

    @Test
    fun `playlist candidates use the active stream then the other and append non-empty params`() {
        val embed = VixSrcProtocol.parseEmbed(fixture("embed_movie_170060.html"))!!
        val src = VixSrcProtocol.parseSrc(fixture("api_movie_550.json"))!!
        val candidates = VixSrcProtocol.playlistCandidates("https://vixsrc.to", src, embed)

        assertEquals(3, candidates.size)
        assertEquals(
            "https://vixsrc.to/playlist/170060?cf=1&token=2f09064fee90075c2948f5ff5b5083ce&expires=1803491489",
            candidates[0],
        )
        assertTrue(candidates[1].contains("cf=0&token="))
        assertEquals(
            "https://vixsrc.to/playlist/170060?token=2f09064fee90075c2948f5ff5b5083ce&expires=1803491489",
            candidates[2],
        )
        assertFalse(candidates.any { it.contains("asn=") })
    }

    @Test
    fun `canPlayFHD in the src adds h=1 like the embed script`() {
        val embed = VixSrcProtocol.parseEmbed(fixture("embed_movie_170060.html"))!!
        val src = "/embed/170060?token=abc&canPlayFHD=1"
        val candidates = VixSrcProtocol.playlistCandidates("https://vixsrc.to", src, embed)
        assertEquals(
            "https://vixsrc.to/playlist/170060?cf=1&token=2f09064fee90075c2948f5ff5b5083ce&expires=1803491489&h=1",
            candidates[0],
        )
    }

    @Test
    fun `playlist audio renditions are read from EXT-X-MEDIA audio lines only`() {
        val audio = VixSrcProtocol.parseAudio(fixture("playlist_170060.m3u8"))
        assertEquals(2, audio.size)
        assertEquals("ita", audio[0].language)
        assertEquals("Italian", audio[0].name)
        assertTrue(audio[0].default)
        assertEquals("eng", audio[1].language)
        assertEquals("English", audio[1].name)
        assertFalse(audio[1].default)
        assertTrue(audio.none { it.name == "German" || it.name == "Greek" })
    }

    @Test
    fun `audio renditions map onto the repo language vocabulary`() {
        val audio = VixSrcProtocol.parseAudio(fixture("playlist_170060.m3u8"))
        val languages = VixSrcProtocol.languages(audio)
        assertEquals(listOf("it", "en"), languages.map { it.id })
        assertEquals(listOf("Italian", "English"), languages.map { it.label })
        assertEquals(listOf("it", "en"), languages.map { it.languageCode })
        assertEquals(listOf(AudioTrack.DUB, AudioTrack.DUB), languages.map { it.audio })
    }

    @Test
    fun `matchAudio resolves a requested language to the playlist tag`() {
        val audio = VixSrcProtocol.parseAudio(fixture("playlist_170060.m3u8"))
        assertEquals("eng", VixSrcProtocol.matchAudio(audio, "en")?.language)
        assertEquals("eng", VixSrcProtocol.matchAudio(audio, "English")?.language)
        assertEquals("ita", VixSrcProtocol.matchAudio(audio, "it")?.language)
        assertNull(VixSrcProtocol.matchAudio(audio, "hi"))
        assertNull(VixSrcProtocol.matchAudio(audio, "auto"))
        assertNull(VixSrcProtocol.matchAudio(audio, null))
    }

    @Test
    fun `malformed playlist and empty input yield no audio`() {
        assertTrue(VixSrcProtocol.parseAudio("").isEmpty())
        assertTrue(VixSrcProtocol.parseAudio("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nx.m3u8").isEmpty())
        assertTrue(VixSrcProtocol.parseAudio("garbage").isEmpty())
    }
}
