package com.animo.app.youtube

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Live end-to-end check of the YouTube layer against real InnerTube responses: video search,
 * music search, channel resolution + uploads (two pages), and stream resolution with a byte-range
 * fetch proving the googlevideo URL actually serves MP4 bytes.
 *
 * **Manual**: needs the network. Skipped unless `ANIMO_LIVE=1`:
 * `ANIMO_LIVE=1 ./gradlew :app:testDebugUnitTest --tests '*YoutubeLiveTest*'`
 */
class YoutubeLiveTest {

    private val client = OkHttpClient.Builder()
        .callTimeout(45, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val youtube = YoutubeClient(client)

    @Before
    fun setUp() {
        assumeTrue("set ANIMO_LIVE=1 to run", System.getenv("ANIMO_LIVE") == "1")
    }

    private fun fetchHead(url: String) {
        val request = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-1023")
            .header("User-Agent", YoutubeClient.WEB_UA)
            .build()
        client.newCall(request).execute().use { response ->
            assertTrue("HTTP ${response.code} for $url", response.code == 200 || response.code == 206)
            val bytes = response.body?.bytes() ?: ByteArray(0)
            assertTrue("expected media bytes, got ${bytes.size}", bytes.size >= 512)
        }
    }

    @Test
    fun `video search returns playable results`() = runBlocking {
        val results = youtube.searchVideos("lofi hip hop")
        assertTrue("expected results", results.isNotEmpty())
        val first = results.first()
        assertTrue(first.id.isNotBlank())
        assertTrue(first.title.isNotBlank())
        assertNotNull(first.thumbnailUrl)
    }

    @Test
    fun `music search returns songs and videos`() = runBlocking {
        val results = youtube.searchMusic("arijit singh tum hi ho")
        assertTrue("expected music results", results.isNotEmpty())
        assertTrue(results.any { it.durationText != null })
    }

    @Test
    fun `channel resolves and uploads paginate`() = runBlocking {
        val channel = youtube.resolveChannel("@LofiGirl")
        assertNotNull("channel should resolve", channel)
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", channel?.id)
        val firstPage = youtube.channelVideos(channel!!.id)
        assertTrue("expected uploads", firstPage.items.isNotEmpty())
        val token = firstPage.nextToken
        assertNotNull("expected a continuation token", token)
        val secondPage = youtube.channelVideos(channel.id, continuation = token)
        assertTrue("expected a second page", secondPage.items.isNotEmpty())
        val firstIds = firstPage.items.map { it.id }.toSet()
        assertTrue("second page should not repeat the first", secondPage.items.none { it.id in firstIds })
    }

    @Test
    fun `related videos parse from the watch next response`() = runBlocking {
        val related = youtube.relatedVideos("lTRiuFIWV54")
        assertTrue("expected related videos", related.isNotEmpty())
        assertTrue(related.none { it.id == "lTRiuFIWV54" })
        val first = related.first()
        assertTrue(first.id.isNotBlank())
        assertTrue(first.title.isNotBlank())
        assertNotNull(first.thumbnailUrl)
        // Every card has the identity fields needed to open the player again.
        assertTrue(related.all { it.id.isNotBlank() && it.title.isNotBlank() })
    }

    @Test
    fun `bot-gated video resolves through the visionos fallback`() = runBlocking {
        // ANDROID_VR is bot-gated for this video from some IPs; VISIONOS with the watch page's
        // visitor id still answers with plain adaptive formats.
        val info = youtube.playerInfo("lTRiuFIWV54")
        assertEquals("lTRiuFIWV54", info.videoId)
        val playback = info.playback(height = 720, audioOnly = false)
        assertNotNull("expected a merged playback", playback)
        fetchHead(playback!!.videoUrl!!)
        playback.audioUrl?.let(::fetchHead)
        Unit
    }

    @Test
    fun `player info resolves playable video and audio urls`() = runBlocking {
        val info = youtube.playerInfo("dQw4w9WgXcQ")
        assertEquals("dQw4w9WgXcQ", info.videoId)
        assertTrue(info.title.isNotBlank())
        assertTrue(info.formats.isNotEmpty())

        val video = info.playback(height = null, audioOnly = false)
        assertNotNull(video)
        assertNotNull(video?.videoUrl)
        val videoUrl = video!!.videoUrl!!
        assertTrue(videoUrl.startsWith("https://"))
        fetchHead(videoUrl)
        video.audioUrl?.let(::fetchHead)

        val audio = info.playback(height = null, audioOnly = true)
        assertNotNull(audio)
        assertNotNull(audio?.audioUrl)
        fetchHead(audio!!.audioUrl!!)
    }
}
