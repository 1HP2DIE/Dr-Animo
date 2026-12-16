package com.animo.app.player.vidsync

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.StreamContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixture mirrors the live `r2.vidsync.pro/v5/anime/113415/1_1.json` manifest inspected on
 * 2026-12-16 (`research/movie-sources/03-castle-vidsync-shards.md`): sources[] with provider,
 * audio, quality, shard-worker URLs, subtitles.
 */
class VidsyncProtocolTest {

    private val manifestJson = """
        {"schema":"vidsync-r2-v5","version":5,"key":"anime/113415/1_1.json","tmdbId":"113415",
         "mediaType":"anime","season":1,"episode":1,"title":"Jujutsu Kaisen",
         "sources":[
           {"id":"moviebox-1-ja-720p","url":"https://vidsync-shard.vs-deals29.workers.dev/api/moviebox/stream?subjectId=1&quality=720p",
            "directUrl":"https://vidsync-shard.vs-deals29.workers.dev/api/moviebox/stream?subjectId=1&quality=720p",
            "type":"mp4","quality":"720p","audio":"ja","audioLanguage":"ja","audioLabel":"Japanese",
            "provider":{"id":"moviebox","name":"MovieBox"},"rank":120,
            "subtitles":[{"id":"s1","url":"https://vidsync-shard.vs-deals29.workers.dev/api/subtitles/vtt?url=x","language":"ar","label":"Arabic","format":"vtt"}]},
           {"id":"castle-2-ja-1080p","url":"https://img1.hscow.com/hls/abc/1080/index.m3u8",
            "directUrl":"https://vidsync-shard.vs-deals46.workers.dev/api/core/proxy?data=abc",
            "fallbackProxyUrl":"/api/core/proxy?data=abc","type":"hls","quality":"1080p",
            "audio":"ja","audioLanguage":"ja","audioLabel":"Japanese",
            "provider":{"id":"castle","name":"Castle"},"rank":110},
           {"id":"moviebox-3-hi-1080p","url":"https://vidsync-shard.vs-deals29.workers.dev/api/moviebox/stream?subjectId=2",
            "type":"mp4","quality":"1080p","audio":"hi","audioLanguage":"hi","audioLabel":"Hindi",
            "provider":{"id":"moviebox","name":"MovieBox"},"rank":118},
           {"id":"dead-1-en-1080p","url":"https://vidsync.pro/api/moviebox/stream?x=1","type":"mp4",
            "quality":"1080p","audio":"en","audioLanguage":"en","audioLabel":"English",
            "provider":{"id":"moviebox","name":"MovieBox"},"rank":100},
           {"id":"relative-1-en-720p","url":"/api/netmirror/stream?x=1","type":"hls",
            "quality":"720p","audio":"en","audioLanguage":"en","audioLabel":"English",
            "provider":{"id":"netmirror","name":"NetMirror"},"rank":90}
         ],
         "subtitles":[{"id":"top1","url":"https://vidsync-shard.vs-deals29.workers.dev/api/subtitles/vtt?url=y","language":"en","label":"English","format":"vtt"}]}
    """.trimIndent()

    private val shards = listOf("https://vidsync-shard.vs-deals46.workers.dev")

    @Test
    fun `manifest parses sources, provider names, audio and subtitles`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)
        assertNotNull(manifest)
        assertEquals("Jujutsu Kaisen", manifest!!.title)
        assertEquals(5, manifest.sources.size)
        val first = manifest.sources[0]
        assertEquals("moviebox", first.providerId)
        assertEquals("MovieBox", first.providerName)
        assertEquals("ja", first.audio)
        assertEquals("Japanese", first.audioLabel)
        assertEquals("720p", first.quality)
        assertEquals(120, first.rank)
        assertEquals(1, first.subtitles.size)
        assertEquals(1, manifest.subtitles.size)
        assertNull(VidsyncProtocol.parseManifest("""{"sources":[]}"""))
    }

    @Test
    fun `languages are the distinct audio tracks the sources publish`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        val languages = VidsyncProtocol.languages(manifest)
        assertEquals(listOf("ja", "hi", "en"), languages.map { it.id })
        assertEquals("Japanese", languages[0].label)
        assertEquals("hi", languages[1].languageCode)
        assertEquals(AudioTrack.SUB, languages[0].audio)
    }

    @Test
    fun `pick chooses the highest quality source for the requested language`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        val pick = VidsyncProtocol.pick(manifest, "hi", AudioTrack.DUB, shards)
        assertNotNull(pick)
        assertEquals("https://vidsync-shard.vs-deals29.workers.dev/api/moviebox/stream?subjectId=2", pick!!.url)
        assertEquals(StreamContainer.PROGRESSIVE, pick.container)
        assertEquals(AudioTrack.DUB, pick.audio)
    }

    @Test
    fun `pick prefers 1080p and resolves relative fallback proxy against a shard host`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        val pick = VidsyncProtocol.pick(manifest, "ja", AudioTrack.SUB, shards)
        assertNotNull(pick)
        // Castle source has directUrl on a shard host; url is the CDN hls, directUrl shard wins.
        assertTrue(pick!!.url.startsWith("https://vidsync-shard.vs-deals46.workers.dev/api/core/proxy"))
        assertEquals(StreamContainer.HLS, pick.container)
        assertEquals("Castle", pick.providerName)
    }

    @Test
    fun `pick skips the dead vidsync pro origin and uses the shard copy`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        val pick = VidsyncProtocol.pick(manifest, "en", AudioTrack.DUB, shards)
        assertNotNull(pick)
        // The 1080p English source points at dead vidsync.pro -> skipped; the relative 720p
        // NetMirror proxy is rooted at the vault shard host instead.
        assertEquals("https://vidsync-shard.vs-deals46.workers.dev/api/netmirror/stream?x=1", pick!!.url)
        assertEquals(StreamContainer.HLS, pick.container)
        assertEquals("NetMirror", pick.providerName)
    }

    @Test
    fun `pick maps subtitles and drops dead ones`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        val pick = VidsyncProtocol.pick(manifest, "ja", AudioTrack.SUB, shards)!!
        // Castle source has no subtitles -> manifest-level English subtitle is used.
        assertEquals(1, pick.subtitles.size)
        assertEquals("en", pick.subtitles[0].language)
        assertEquals("English", pick.subtitles[0].label)
    }

    @Test
    fun `pick returns null when the language has no playable source`() {
        val manifest = VidsyncProtocol.parseManifest(manifestJson)!!
        assertNull(VidsyncProtocol.pick(manifest, "ta", AudioTrack.DUB, shards))
    }

    @Test
    fun `referer is the origin of the resolved url`() {
        assertEquals(
            "https://vidsync-shard.vs-deals46.workers.dev/",
            VidsyncProtocol.refererOf("https://vidsync-shard.vs-deals46.workers.dev/api/core/proxy?data=abc"),
        )
    }
}
