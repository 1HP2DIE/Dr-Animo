package com.animo.app.player.vidnest

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live `https://promox.vidnest.fun` responses documented in
 * `research/VIDNEST.md` (verified 2026-12-17): enc-v2 envelope, delta `/allmovies`, gama
 * `/vidzee`, catflix `/yflix`, beta `/flixhq`, lamda `/ophim` and primesrc `sources[]` shapes.
 */
class VidnestProtocolTest {

    private val plainFixture = """{"streams":[{"language":"Hindi","url":"https://cdn.example/hi.m3u8"}]}"""

    private fun encrypt(plain: String, nonce: String, key: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$nonce|$key".toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + ciphertext)
    }

    @Test
    fun `decrypts a v2 AES-GCM envelope with the sha256 nonce-key`() {
        val nonce = "AbCdEfGhIjKlMnOpQrStUw"
        val key = "K3p8vQ2mX9rL5wZ0fN7bG1sH4tJ6dC9_y8S3wM1nQ5pL2"
        val json = """{"streams":[{"language":"Hindi","url":"https://cdn.example/a/index.m3u8"}]}"""
        val envelope = """{"v":2,"n":"$nonce","d":"${encrypt(json, nonce, key)}"}"""
        assertEquals(json, VidnestProtocol.decryptBody(envelope, nonce, key))
    }

    @Test
    fun `plain and error bodies pass through untouched`() {
        assertEquals(plainFixture, VidnestProtocol.decryptBody(plainFixture, "nonce", "key"))
        val error = """{"error":"missing or invalid nonce"}"""
        assertEquals(error, VidnestProtocol.decryptBody(error, "nonce", "key"))
        assertEquals("not json", VidnestProtocol.decryptBody("not json", "nonce", "key"))
        val v1 = """{"v":1,"d":"abc"}"""
        assertEquals(v1, VidnestProtocol.decryptBody(v1, "nonce", "key"))
    }

    @Test
    fun `nonce is 16 random bytes base64url without padding`() {
        val first = VidnestProtocol.nonce()
        val second = VidnestProtocol.nonce()
        assertTrue(first.matches(Regex("""[A-Za-z0-9_-]{22}""")))
        assertTrue(second.matches(Regex("""[A-Za-z0-9_-]{22}""")))
        assertTrue(first != second)
    }

    @Test
    fun `delta allmovies shape parses streams and referer`() {
        val body = """
            {"streams":[{"headers":{"Referer":"https://quske451vub.com/"},"language":"Hindi",
             "type":"hls","url":"https://i-arch-400.difox453rub.com/stream2/x/index.m3u8"}],
             "totalLanguages":1}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        val stream = streams[0]
        assertEquals("Hindi", stream.language)
        assertEquals("hls", stream.type)
        assertEquals("https://quske451vub.com/", stream.referer)
        assertEquals("https://i-arch-400.difox453rub.com/stream2/x/index.m3u8", stream.url)
        assertNull(stream.userAgent)
    }

    @Test
    fun `gama vidzee shape parses direct mp4 with headers`() {
        val body = """
            {"streams":[{"headers":{"Referer":"s2.streamflixserver.site/","User-Agent":"GamaUA/1"},
             "language":"English","quality":"auto","type":"mp4",
             "url":"https://s2.streamflixserver.site/movies/1999/fightclub.mkv"}]}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        val stream = streams[0]
        assertEquals("English", stream.language)
        assertEquals("mp4", stream.type)
        assertEquals("auto", stream.quality)
        assertEquals("https://s2.streamflixserver.site/", stream.referer)
        assertEquals("GamaUA/1", stream.userAgent)
    }

    @Test
    fun `catflix yflix single top-level url is original hls`() {
        val body = """
            {"headers":{"Referer":"https://pwcloud.animanga.fun/"},
             "url":"https://pwcloud.example/master.txt"}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        val stream = streams[0]
        assertEquals("Original", stream.language)
        assertEquals("hls", stream.type)
        assertEquals("https://pwcloud.animanga.fun/", stream.referer)
        assertEquals("https://pwcloud.example/master.txt", stream.url)
    }

    @Test
    fun `beta flixhq top-level url carries root subtitles and quality`() {
        val body = """
            {"quality":"1080p","status":"success",
             "subtitles":[{"language":"English","url":"https://sub.example/en.vtt"}],
             "type":"hls","url":"https://ss-cf.ehgfdas.workers.dev/hls/abc"}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        val stream = streams[0]
        assertEquals("Original", stream.language)
        assertEquals("1080p", stream.quality)
        assertEquals("hls", stream.type)
        assertEquals(1, stream.subtitles.size)
        assertEquals("https://sub.example/en.vtt", stream.subtitles[0].url)
        assertEquals("English", stream.subtitles[0].label)
    }

    @Test
    fun `lamda ophim streams inherit root subtitles`() {
        val body = """
            {"streams":[{"language":"English","quality":"720p","type":"hls",
              "url":"https://m5f-cf.earn-6.workers.dev/hls/abc"}],
             "subtitles":[{"lang":"hi","file":"https://sub.example/hi.vtt"}]}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        assertEquals("English", streams[0].language)
        assertEquals("720p", streams[0].quality)
        assertEquals(1, streams[0].subtitles.size)
        assertEquals("https://sub.example/hi.vtt", streams[0].subtitles[0].url)
    }

    @Test
    fun `primesrc sources array shape parses`() {
        val body = """
            {"sources":[{"language":"Hindi","quality":"720p","type":"hls",
              "url":"https://prime.example/index.m3u8"}],
             "subtitles":[{"label":"Hindi","file":"https://sub.example/hi.vtt"}]}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        assertEquals("Hindi", streams[0].language)
        assertEquals("https://prime.example/index.m3u8", streams[0].url)
    }

    @Test
    fun `unusable entries are skipped`() {
        val body = """
            {"streams":[
              {"language":"Hindi","type":"hls","url":"/relative/index.m3u8"},
              {"language":"English","type":"hls","url":"   "},
              {"language":"Tamil","type":"hls","url":"https://ok.example/index.m3u8"}
            ]}
        """.trimIndent()
        val streams = VidnestProtocol.parseStreams(body)
        assertEquals(1, streams.size)
        assertEquals("Tamil", streams[0].language)
        assertTrue(VidnestProtocol.parseStreams("not json").isEmpty())
        assertTrue(VidnestProtocol.parseStreams("""{"error":"x"}""").isEmpty())
    }

    @Test
    fun `languages are distinct provider language names mapped to ServerLanguage`() {
        val streams = listOf(
            VidnestProtocol.Stream("Hindi", "https://x/1.m3u8", "hls", "720p", null, null, emptyList()),
            VidnestProtocol.Stream("English", "https://x/2.m3u8", "hls", "720p", null, null, emptyList()),
            VidnestProtocol.Stream("Hindi", "https://x/3.m3u8", "hls", "1080p", null, null, emptyList()),
            VidnestProtocol.Stream("Japanese", "https://x/4.m3u8", "hls", "720p", null, null, emptyList()),
        )
        val languages = VidnestProtocol.languages(streams)
        assertEquals(listOf("hindi", "english", "japanese"), languages.map { it.id })
        assertEquals("Hindi", languages[0].label)
        assertEquals("hi", languages[0].languageCode)
        assertEquals(AudioTrack.DUB, languages[0].audio)
        assertEquals("ja", languages[2].languageCode)
        assertEquals(AudioTrack.SUB, languages[2].audio)
        val original = VidnestProtocol.languages(
            listOf(VidnestProtocol.Stream("", "https://x/5.m3u8", "hls", "", null, null, emptyList())),
        )
        assertEquals("Original", original.single().label)
    }

    @Test
    fun `pick chooses the requested language and builds the stream`() {
        val streams = listOf(
            VidnestProtocol.Stream(
                "Hindi", "https://cdn.example/hi/master.m3u8", "hls", "1080p",
                "https://quske451vub.com/", null, emptyList(),
            ),
            VidnestProtocol.Stream(
                "English", "https://cdn.example/en/movie.mp4", "mp4", "720p",
                null, "CustomUA/1",
                listOf(
                    VidnestProtocol.Subtitle("https://sub.example/en.vtt", "English", "English"),
                    VidnestProtocol.Subtitle("https://sub.example/en.vtt", "Duplicate", "en"),
                ),
            ),
            VidnestProtocol.Stream(
                "Japanese", "https://cdn.example/ja/index.m3u8", "", "720p",
                "quske451vub.com/", null, emptyList(),
            ),
        )
        val pick = VidnestProtocol.pick(streams, "english", AudioTrack.DUB)
        assertNotNull(pick)
        assertEquals("https://cdn.example/en/movie.mp4", pick!!.url)
        assertEquals(StreamContainer.PROGRESSIVE, pick.container)
        assertEquals(AudioTrack.DUB, pick.audio)
        assertEquals("CustomUA/1", pick.userAgent)
        assertNull(pick.referer)
        assertEquals(1, pick.subtitles.size)
        assertEquals("en", pick.subtitles[0].language)
        assertEquals("English", pick.subtitles[0].label)

        val hindi = VidnestProtocol.pick(streams, "hi", AudioTrack.DUB)!!
        assertEquals("https://cdn.example/hi/master.m3u8", hindi.url)
        assertEquals(StreamContainer.HLS, hindi.container)
        assertEquals("https://quske451vub.com/", hindi.referer)

        val japanese = VidnestProtocol.pick(streams, "ja", AudioTrack.SUB)!!
        assertEquals("https://cdn.example/ja/index.m3u8", japanese.url)
        assertEquals(StreamContainer.HLS, japanese.container)
        assertEquals("https://quske451vub.com/", japanese.referer)
        assertEquals(AudioTrack.SUB, japanese.audio)
    }

    @Test
    fun `pick uses dub-sub preference when no language id is given`() {
        val streams = listOf(
            VidnestProtocol.Stream("Hindi", "https://x/hi.m3u8", "hls", "720p", null, null, emptyList()),
            VidnestProtocol.Stream("English", "https://x/en.m3u8", "hls", "720p", null, null, emptyList()),
            VidnestProtocol.Stream("Japanese", "https://x/ja.m3u8", "hls", "720p", null, null, emptyList()),
        )
        assertEquals("https://x/en.m3u8", VidnestProtocol.pick(streams, null, AudioTrack.DUB)!!.url)
        assertEquals("https://x/ja.m3u8", VidnestProtocol.pick(streams, null, AudioTrack.SUB)!!.url)
        assertEquals("https://x/ja.m3u8", VidnestProtocol.pick(streams, "sub", AudioTrack.DUB)!!.url)
        assertEquals("https://x/en.m3u8", VidnestProtocol.pick(streams, "dub", AudioTrack.SUB)!!.url)
    }

    @Test
    fun `pick returns null for an explicit missing language`() {
        val streams = listOf(
            VidnestProtocol.Stream("Hindi", "https://x/hi.m3u8", "hls", "720p", null, null, emptyList()),
            VidnestProtocol.Stream("English", "https://x/en.m3u8", "hls", "720p", null, null, emptyList()),
        )
        assertNull(VidnestProtocol.pick(streams, "tamil", AudioTrack.DUB))
        assertNull(VidnestProtocol.pick(emptyList(), null, AudioTrack.DUB))
    }

    @Test
    fun `pick prefers hls over a higher-quality mp4 and knows mkv is progressive`() {
        val mixed = listOf(
            VidnestProtocol.Stream("English", "https://x/1080.mp4", "mp4", "1080p", null, null, emptyList()),
            VidnestProtocol.Stream("English", "https://x/720.m3u8", "hls", "720p", null, null, emptyList()),
        )
        val pick = VidnestProtocol.pick(mixed, "en", AudioTrack.DUB)!!
        assertEquals("https://x/720.m3u8", pick.url)
        assertEquals(StreamContainer.HLS, pick.container)

        val mkv = listOf(
            VidnestProtocol.Stream("English", "https://x/film.mkv", "", "", null, null, emptyList()),
        )
        val mkvPick = VidnestProtocol.pick(mkv, "en", AudioTrack.DUB)!!
        assertEquals(StreamContainer.PROGRESSIVE, mkvPick.container)
    }

    @Test
    fun `referer normalization keeps http schemes and adds https`() {
        assertNull(VidnestProtocol.normalizeReferer(null))
        assertNull(VidnestProtocol.normalizeReferer("  "))
        assertEquals("https://a.example/", VidnestProtocol.normalizeReferer("a.example/"))
        assertEquals("https://a.example/", VidnestProtocol.normalizeReferer("https://a.example/"))
        assertEquals("http://a.example/", VidnestProtocol.normalizeReferer("http://a.example/"))
    }

    @Test
    fun `paths follow the movie tv and anime route templates`() {
        assertEquals(
            "/allmovies/movie/550",
            VidnestProtocol.pathFor("/allmovies", 550, isSeries = false, season = 1, episode = 1),
        )
        assertEquals(
            "/vidzee/tv/1396/2/3",
            VidnestProtocol.pathFor("/vidzee/", 1396, isSeries = true, season = 2, episode = 3),
        )
        assertEquals(
            "/hianime/anime/154587/5/sub/hd-2",
            VidnestProtocol.animePath("/hianime", "154587", 5, "sub"),
        )
    }

    @Test
    fun `anime payload parses sources and tracks and wraps them in the proxy`() {
        val body = """
            {"metadata":{"anilistId":154587},"intro":{"start":0,"end":89},
             "sources":[{"file":"https://fetch1.nexabloom.top/anime/1.m3u8","type":"hls"}],
             "tracks":[{"file":"https://mjmff.mysubsplay.com/en.vtt","label":"English",
               "kind":"captions","default":true}]}
        """.trimIndent()
        val payload = VidnestProtocol.parseAnime(body)
        assertNotNull(payload)
        assertEquals(1, payload!!.sources.size)
        assertEquals(1, payload.tracks.size)
        assertEquals("English", payload.tracks[0].label)

        val proxied = VidnestProtocol.proxyAnimeSource(payload.sources[0].url, "UA/1")
        assertTrue(proxied.startsWith("https://upcloud.animanga.fun/proxy?url="))
        assertTrue(proxied.contains("https%3A%2F%2Ffetch1.nexabloom.top%2Fanime%2F1.m3u8"))
        assertTrue(proxied.contains("&headers="))
        assertEquals(
            "https://upcloud.animanga.fun/fetch?url=https%3A%2F%2Fmjmff.mysubsplay.com%2Fen.vtt&ref=https://megaplay.buzz/",
            VidnestProtocol.proxyAnimeTrack(payload.tracks[0].url),
        )
        assertEquals("https://megaplay.buzz/", VidnestProtocol.animeReferer())
    }
}
