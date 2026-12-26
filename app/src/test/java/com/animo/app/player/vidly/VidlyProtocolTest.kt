package com.animo.app.player.vidly

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are live captures from 2026-12-26 (`movie/550` default orbit and `provider=prism`), so
 * the decryptor is verified against the real wire format, not a re-implementation of it.
 */
class VidlyProtocolTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("vidly/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `decrypts the live orbit payload into the captured plaintext`() {
        val payload = fixture("movie550.v1").trim()
        val expected = fixture("movie550.json").trim()

        val plain = VidlyProtocol.decrypt(payload)

        assertNotNull(plain)
        assertEquals(expected, plain)
    }

    @Test
    fun `parses the decrypted orbit payload`() {
        val sources = VidlyProtocol.parseEncryptedSources(fixture("movie550.v1").trim())
        assertNotNull(sources)
        sources!!

        assertEquals("orbit", sources.provider.id)
        assertEquals("Edge", sources.provider.label)
        assertEquals(
            listOf("orbit", "prism", "zephyr", "comet", "nimbus", "flux", "citadel", "ember"),
            sources.servers.map { it.id },
        )
        assertEquals(2, sources.streams.size)

        val main = sources.streams[0]
        assertEquals("hls", main.type)
        assertEquals("1080p", main.quality)
        assertTrue(main.isHls)
        assertEquals(StreamContainer.HLS, main.container)
        assertFalse(main.manualOnly)
        assertFalse(main.noReferrer)
        assertEquals(listOf("1080p", "720p", "480p"), main.qualities)
        assertTrue(main.url.contains("/v/main/master.m3u8"))
        assertNotNull(main.thumbnails)

        val fourK = sources.streams[1]
        assertEquals("4K", fourK.quality)
        assertTrue(fourK.manualOnly)
    }

    @Test
    fun `parses the live prism payload with subtitles and noReferrer`() {
        val sources = VidlyProtocol.parseEncryptedSources(fixture("movie550_prism.v1").trim())
        assertNotNull(sources)
        sources!!

        assertEquals("prism", sources.provider.id)
        assertTrue(sources.streams.isNotEmpty())
        val first = sources.streams.first()
        assertEquals("mp4", first.type)
        assertEquals(StreamContainer.PROGRESSIVE, first.container)
        assertTrue(first.noReferrer)
        assertNotNull(first.language)
        assertTrue(first.subtitles.isNotEmpty())
        assertTrue(first.subtitles.all { it.url.startsWith("http") })
    }

    @Test
    fun `extracts the token from raw escaped HTML`() {
        val html = """{"media":{"kind":"movie"},"token":"my4qwdeu.JKo2e4dSSDul4p_j6tcIF9gO4Q6KYD9Q","theme":"aurora"}"""
            .replace("\"", "\\\"")
        assertEquals("my4qwdeu.JKo2e4dSSDul4p_j6tcIF9gO4Q6KYD9Q", VidlyProtocol.extractToken(html))
        assertNull(VidlyProtocol.extractToken("<html>no token here</html>"))
        assertNull(VidlyProtocol.extractToken("""\"token\":\"not a token\" """))
    }

    @Test
    fun `decrypt rejects non-v1 and malformed payloads`() {
        assertNull(VidlyProtocol.decrypt("""{"error":"Not found"}"""))
        assertNull(VidlyProtocol.decrypt("v1."))
        assertNull(VidlyProtocol.decrypt("v1.!!!!"))
        assertNull(VidlyProtocol.parseEncryptedSources("""{"error":"Not found"}"""))
    }

    @Test
    fun `pickStream prefers hls over progressive and skips manualOnly`() {
        val hls = stream(url = "https://h/a.m3u8", type = "hls", quality = "1080p")
        val fourK = stream(url = "https://h/4k.m3u8", type = "hls", quality = "4K", manualOnly = true)
        val mp4 = stream(url = "https://h/a.mp4", type = "mp4", quality = "720p")

        assertEquals(hls, VidlyProtocol.pickStream(listOf(fourK, mp4, hls), null))
        assertEquals(mp4, VidlyProtocol.pickStream(listOf(fourK, mp4), null))
        assertEquals(fourK, VidlyProtocol.pickStream(listOf(fourK), null))
        assertNull(VidlyProtocol.pickStream(emptyList(), null))
    }

    @Test
    fun `pickStream narrows by requested language when streams name one`() {
        val english = stream(url = "https://h/en.mp4", type = "mp4", language = "English")
        val hindi = stream(url = "https://h/hi.mp4", type = "mp4", language = "Hindi")

        assertEquals(hindi, VidlyProtocol.pickStream(listOf(english, hindi), "hi"))
        assertEquals(english, VidlyProtocol.pickStream(listOf(english, hindi), "en"))
        // A language no stream names falls back to the full list rather than returning nothing.
        assertEquals(english, VidlyProtocol.pickStream(listOf(english, hindi), "ta"))
    }

    @Test
    fun `languages reports auto for movie streams without a language and sub for anime`() {
        val movie = VidlyProtocol.languages(listOf(stream(url = "https://h/a.m3u8", type = "hls")), anime = false)
        assertEquals(listOf("auto"), movie.map { it.id })
        assertEquals(AudioTrack.SUB, movie.first().audio)

        val anime = VidlyProtocol.languages(listOf(stream(url = "https://h/a.m3u8", type = "hls")), anime = true)
        assertEquals(listOf("sub"), anime.map { it.id })

        val named = VidlyProtocol.languages(
            listOf(
                stream(url = "https://h/a.mp4", type = "mp4", language = "Hindi"),
                stream(url = "https://h/b.mp4", type = "mp4", language = "English"),
            ),
            anime = false,
        )
        assertEquals(listOf("hi", "en"), named.map { it.id })
    }

    private fun stream(
        url: String,
        type: String,
        quality: String? = null,
        language: String? = null,
        manualOnly: Boolean = false,
    ): VidlyProtocol.Stream = VidlyProtocol.Stream(
        url = url,
        type = type,
        quality = quality,
        label = null,
        language = language,
        subtitles = emptyList(),
        thumbnails = null,
        qualities = emptyList(),
        manualOnly = manualOnly,
        noReferrer = false,
    )
}
