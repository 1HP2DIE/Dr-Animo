package com.animo.app.player.vidzee

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live `core.vidzee.wtf` responses recorded on 2026-12-17
 * (`research/VIDZEE.md`): plaintext stream JSON (no `e=1`), language list, subtitle list and the
 * introdb segment envelope.
 */
class VidzeeProtocolTest {

    @Test
    fun `stream parses plain json with language url and headers`() {
        val json = """{"language":"Auto","url":"https://planetaryodyssey.xyz/movie/Wf3dx/bigtits.m3u8","headers":{}}"""
        val stream = VidzeeProtocol.parseStream(json)
        assertNotNull(stream)
        assertEquals("Auto", stream!!.language)
        assertEquals("https://planetaryodyssey.xyz/movie/Wf3dx/bigtits.m3u8", stream.url)
        assertTrue(stream.headers.isEmpty())
    }

    @Test
    fun `stream parses headers and strips whitespace from the url`() {
        val json = """
            {"language":"Hindi","url":"  https://cdn.ngcloud.app/movie/tok/stream.mp4  ",
             "headers":{"User-Agent":"Custom/1.0","Referer":"https://player.vidzee.wtf/"}}
        """.trimIndent()
        val stream = VidzeeProtocol.parseStream(json)!!
        assertEquals("Hindi", stream.language)
        assertEquals("https://cdn.ngcloud.app/movie/tok/stream.mp4", stream.url)
        assertEquals("Custom/1.0", stream.headers["User-Agent"])
    }

    @Test
    fun `stream error body and malformed json return null`() {
        assertNull(VidzeeProtocol.parseStream("""{"error":"Unknown server"}"""))
        assertNull(VidzeeProtocol.parseStream("not json"))
        assertNull(VidzeeProtocol.parseStream("""{"url":""}"""))
        assertNull(VidzeeProtocol.parseStream("""{"c":"base64blob"}"""))
    }

    @Test
    fun `languages parse list and map to server languages`() {
        val names = VidzeeProtocol.parseLanguages("""{"languages":["Hindi","English","Tamil"]}""")
        assertEquals(listOf("Hindi", "English", "Tamil"), names)
        val langs = VidzeeProtocol.languages(names)
        assertEquals(listOf("hi", "en", "ta"), langs.map { it.id })
        assertEquals("Hindi", langs[0].label)
        assertEquals("hi", langs[0].languageCode)
        assertEquals(AudioTrack.DUB, langs[0].audio)
        assertTrue(VidzeeProtocol.parseLanguages("garbage").isEmpty())
        assertTrue(VidzeeProtocol.parseLanguages("""{"languages":[]}""").isEmpty())
    }

    @Test
    fun `subtitles parse label and file and tolerate alternate keys`() {
        val body = """[
          {"label":"English","file":"https://rezesubs.com/subs/movie/en.vtt"},
          {"label":"English","file":"https://rezesubs.com/subs/movie/en.vtt"},
          {"language":"Hindi","url":"https://rezesubs.com/subs/movie/hi.vtt"},
          {"lang":"ta","label":"Tamil","file":"https://rezesubs.com/subs/movie/ta.vtt"}
        ]"""
        val subs = VidzeeProtocol.parseSubs(body)
        assertEquals(3, subs.size)
        assertEquals("https://rezesubs.com/subs/movie/en.vtt", subs[0].url)
        assertEquals("English", subs[0].label)
        assertEquals("en", subs[0].language)
        assertEquals("https://rezesubs.com/subs/movie/hi.vtt", subs[1].url)
        assertEquals("hi", subs[1].language)
        assertEquals("ta", subs[2].language)
        assertTrue(VidzeeProtocol.parseSubs("not json").isEmpty())
        assertTrue(VidzeeProtocol.parseSubs("""{"error":"Not found"}""").isEmpty())
    }

    @Test
    fun `subtitle wrapper object is accepted`() {
        val subs = VidzeeProtocol.parseSubs(
            """{"subtitles":[{"label":"Bulgarian","file":"https://rezesubs.com/subs/movie/bg.vtt"}]}""",
        )
        assertEquals(1, subs.size)
        assertEquals("Bulgarian", subs[0].label)
        assertNull(subs[0].language)
    }

    @Test
    fun `container detection uses the url path`() {
        assertEquals(
            StreamContainer.HLS,
            VidzeeProtocol.pickContainer("https://planetaryodyssey.xyz/movie/Wf3dx/bigtits.m3u8"),
        )
        assertEquals(
            StreamContainer.PROGRESSIVE,
            VidzeeProtocol.pickContainer("https://cdn.example.com/movie/x.mp4?token=1"),
        )
        assertEquals(
            StreamContainer.PROGRESSIVE,
            VidzeeProtocol.pickContainer("https://cdn.example.com/movie/x.mkv"),
        )
        assertEquals(
            StreamContainer.HLS,
            VidzeeProtocol.pickContainer("https://cdn.example.com/movie/stream"),
        )
    }

    @Test
    fun `user agent prefers the stream header case-insensitively`() {
        assertEquals("Custom/1", VidzeeProtocol.userAgent(mapOf("user-agent" to " Custom/1 "), "fallback"))
        assertEquals("fallback", VidzeeProtocol.userAgent(emptyMap(), "fallback"))
        assertEquals("fallback", VidzeeProtocol.userAgent(mapOf("User-Agent" to "  "), "fallback"))
    }

    @Test
    fun `markers parse intro and recap objects in seconds`() {
        val body = """{"intro":{"start":5.5,"end":35.5},"outro":null,"recap":{"start_time":0,"end_time":4}}"""
        val markers = VidzeeProtocol.parseMarkers(body)
        assertNotNull(markers)
        assertEquals(5500L until 35500L, markers!!.intro)
        assertEquals(0L until 4000L, markers.recap)
        assertNull(markers.outro)
    }

    @Test
    fun `markers parse a typed segments array and tolerate empty envelope`() {
        val body = """{"segments":[
            {"type":"intro","start":10,"end":40},
            {"type":"outro","start":1200,"end":1320}
        ]}"""
        val markers = VidzeeProtocol.parseMarkers(body)!!
        assertEquals(10_000L until 40_000L, markers.intro)
        assertEquals(1_200_000L until 1_320_000L, markers.outro)
        assertNull(VidzeeProtocol.parseMarkers("""{"intro":null,"outro":null,"recap":null}"""))
        assertNull(VidzeeProtocol.parseMarkers("not json"))
    }
}
