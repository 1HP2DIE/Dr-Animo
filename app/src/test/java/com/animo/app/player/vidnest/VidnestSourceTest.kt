package com.animo.app.player.vidnest

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline source-level tests: the whole HTTP layer is one OkHttp interceptor, so every route is
 * answered with an enc-v2 envelope (or plain JSON) without a socket or MockWebServer.
 */
class VidnestSourceTest {

    private val key = "unit-test-key"
    private val api = "https://nest.test"

    private fun source(fake: FakeNest, lookup: suspend (SourceRequest) -> TmdbRef? = { null }): VidnestSource =
        VidnestSource(
            client = fake.client(),
            tmdbLookup = lookup,
            api = { api },
            key = { key },
            userAgent = HttpClientFactory.UA_DESKTOP,
        )

    private fun request(
        number: Int = 1,
        title: String = "",
        anilistId: String? = null,
    ): SourceRequest = SourceRequest(
        episode = Episode(id = 1L, animeId = 1, number = number, title = title),
        anilistId = anilistId,
        titles = listOf("Fight Club"),
        year = 1999,
        isSeries = false,
    )

    private fun encrypt(plain: String, nonce: String, secret: String): String {
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$nonce|$secret".toByteArray(Charsets.UTF_8))
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + ciphertext)
    }

    private data class Route(
        val status: Int = 200,
        val json: String = "{}",
        val encrypted: Boolean = true,
    )

    private class FakeNest(
        private val routes: Map<String, Route>,
        private val fallback: Route = Route(status = 404, json = """{"error":"not found"}"""),
    ) {
        val paths = CopyOnWriteArrayList<String>()
        val nonces = CopyOnWriteArrayList<String>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val nonce = request.url.queryParameter("_n").orEmpty()
                paths += path
                nonces += nonce
                val route = routes[path] ?: fallback
                val body = if (route.encrypted) {
                    val blob = encrypt(route.json, nonce, "unit-test-key")
                    """{"v":2,"n":"$nonce","d":"$blob"}"""
                } else {
                    route.json
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(route.status)
                    .message("fake")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        private fun encrypt(plain: String, nonce: String, secret: String): String {
            val keyBytes = MessageDigest.getInstance("SHA-256")
                .digest("$nonce|$secret".toByteArray(Charsets.UTF_8))
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
            val ciphertext = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(iv + ciphertext)
        }
    }

    private val deltaMovie = """
        {"streams":[{"headers":{"Referer":"https://quske451vub.com/"},"language":"Hindi",
         "type":"hls","url":"https://i-arch-400.difox453rub.com/stream2/x/index.m3u8"}],
         "totalLanguages":1}
    """.trimIndent()

    private val gamaMovie = """
        {"streams":[{"headers":{"Referer":"s2.streamflixserver.site/","User-Agent":"GamaUA/1"},
         "language":"English","quality":"auto","type":"mp4",
         "url":"https://s2.streamflixserver.site/movies/1999/fightclub.mkv"}]}
    """.trimIndent()

    @Test
    fun `resolve movie walks prefixes in order and decrypts the gama mp4`() = runBlocking {
        val fake = FakeNest(
            mapOf(
                "/allmovies/movie/550" to Route(json = deltaMovie),
                "/vidzee/movie/550" to Route(json = gamaMovie),
            ),
        )
        val result = source(fake) { TmdbRef(550, isSeries = false) }
            .resolve(request(), AudioTrack.DUB, "english")
        val stream = result.getOrThrow()
        assertEquals("https://s2.streamflixserver.site/movies/1999/fightclub.mkv", stream.masterUrl)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertEquals("https://s2.streamflixserver.site/", stream.referer)
        assertEquals("GamaUA/1", stream.userAgent)
        assertEquals(AudioTrack.DUB, stream.audio)
        assertEquals(
            listOf("/allmovies/movie/550", "/vidzee/movie/550"),
            fake.paths.toList(),
        )
        assertTrue(fake.nonces.all { it.matches(Regex("""[A-Za-z0-9_-]{22}""")) })
    }

    @Test
    fun `resolve skips a server without the wanted language and uses the next`() = runBlocking {
        val fake = FakeNest(
            mapOf(
                "/allmovies/movie/550" to Route(json = deltaMovie),
                "/vidzee/movie/550" to Route(
                    json = """{"streams":[{"language":"Tamil","quality":"720p","type":"hls","url":"https://cdn.example/ta/index.m3u8"}]}""",
                ),
            ),
        )
        val stream = source(fake) { TmdbRef(550, isSeries = false) }
            .resolve(request(), AudioTrack.DUB, "tamil")
            .getOrThrow()
        assertEquals("https://cdn.example/ta/index.m3u8", stream.masterUrl)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals("https://promox.vidnest.fun/", stream.referer)
        assertEquals(listOf("/allmovies/movie/550", "/vidzee/movie/550"), fake.paths.toList())
    }

    @Test
    fun `resolve tv maps season and episode from the title and falls back to the episode number`() = runBlocking {
        val beta = """
            {"quality":"1080p","status":"success",
             "subtitles":[{"language":"English","url":"https://sub.example/en.vtt"}],
             "type":"hls","url":"https://ss-cf.example/hls/abc"}
        """.trimIndent()
        val fake = FakeNest(
            mapOf(
                "/allmovies/tv/1396/2/3" to Route(json = beta, encrypted = false),
                "/allmovies/tv/1396/1/5" to Route(
                    json = """{"type":"hls","url":"https://ss-cf.example/hls/def"}""",
                    encrypted = false,
                ),
            ),
        )
        val lookup: suspend (SourceRequest) -> TmdbRef? = { TmdbRef(1396, isSeries = true) }
        val source = source(fake, lookup)

        val titled = source.resolve(request(number = 9, title = "S2 · Ep 3"), AudioTrack.DUB, null).getOrThrow()
        assertEquals("https://ss-cf.example/hls/abc", titled.masterUrl)
        assertEquals(StreamContainer.HLS, titled.container)
        assertEquals("https://promox.vidnest.fun/", titled.referer)
        assertEquals(HttpClientFactory.UA_DESKTOP, titled.userAgent)
        assertEquals(1, titled.subtitles.size)
        assertEquals("English", titled.subtitles[0].label)
        assertEquals("en", titled.subtitles[0].language)
        assertEquals("/allmovies/tv/1396/2/3", fake.paths.last())

        val numbered = source.resolve(request(number = 5, title = ""), AudioTrack.DUB, null).getOrThrow()
        assertEquals("https://ss-cf.example/hls/def", numbered.masterUrl)
        assertEquals("/allmovies/tv/1396/1/5", fake.paths.last())
    }

    @Test
    fun `languages probes every prefix, dedupes, and caches for the next call`() = runBlocking {
        val fake = FakeNest(
            mapOf(
                "/allmovies/movie/550" to Route(json = deltaMovie),
                "/vidzee/movie/550" to Route(json = gamaMovie),
                "/yflix/movie/550" to Route(json = """{"headers":{},"url":"https://pwcloud.example/master.txt"}"""),
            ),
        )
        val lookup: suspend (SourceRequest) -> TmdbRef? = { TmdbRef(550, isSeries = false) }
        val source = source(fake, lookup)

        val first = source.languages(request())
        assertEquals(listOf("hindi", "english", "original"), first.map { it.id })
        assertEquals("Hindi", first[0].label)
        assertEquals("English", first[1].label)
        assertEquals("Original", first[2].label)
        assertEquals(
            setOf(
                "/allmovies/movie/550",
                "/vidzee/movie/550",
                "/yflix/movie/550",
                "/ophim/movie/550",
                "/flixhq/movie/550",
            ),
            fake.paths.toSet(),
        )
        assertEquals(5, fake.paths.size)

        val second = source.languages(request())
        assertEquals(first, second)
        assertEquals(5, fake.paths.size)
    }

    @Test
    fun `resolve maps 403 to blocked, 404 to not found, and 500 to network`() = runBlocking {
        val blocked = FakeNest(emptyMap(), Route(status = 403, json = """{"error":"blocked"}"""))
        val blockedError = source(blocked) { TmdbRef(550, isSeries = false) }
            .resolve(request(), AudioTrack.DUB, null)
            .exceptionOrNull()
        assertTrue(blockedError is ResolveException.Blocked)

        val missing = FakeNest(emptyMap())
        val missingError = source(missing) { TmdbRef(550, isSeries = false) }
            .resolve(request(), AudioTrack.DUB, null)
            .exceptionOrNull()
        assertTrue(missingError is ResolveException.NotFound)

        val broken = FakeNest(emptyMap(), Route(status = 500, json = """{"error":"boom"}"""))
        val brokenError = source(broken) { TmdbRef(550, isSeries = false) }
            .resolve(request(), AudioTrack.DUB, null)
            .exceptionOrNull()
        assertTrue(brokenError is ResolveException.Network)

        val noIdentity = FakeNest(emptyMap())
        val identityError = source(noIdentity) { null }
            .resolve(request(), AudioTrack.DUB, null)
            .exceptionOrNull()
        assertTrue(identityError is ResolveException.NotFound)
        assertTrue(noIdentity.paths.isEmpty())
    }

    @Test
    fun `anime requests resolve through hianime and wrap sources and tracks in the player proxy`() = runBlocking {
        val animeBody = """
            {"success":true,"sources":[{"file":"https://fetch1.nexabloom.top/anime/1.m3u8","type":"hls"}],
             "tracks":[{"file":"https://mjmff.mysubsplay.com/en.vtt","label":"English","kind":"captions","default":true}]}
        """.trimIndent()
        val fake = FakeNest(mapOf("/hianime/anime/154587/1/sub/hd-2" to Route(json = animeBody)))
        val stream = source(fake) { null }
            .resolve(request(number = 1, anilistId = "154587"), AudioTrack.SUB, null)
            .getOrThrow()
        assertTrue(stream.masterUrl.startsWith("https://upcloud.animanga.fun/proxy?url="))
        assertTrue(stream.masterUrl.contains("https%3A%2F%2Ffetch1.nexabloom.top%2Fanime%2F1.m3u8"))
        assertEquals("https://megaplay.buzz/", stream.referer)
        assertEquals(StreamContainer.HLS, stream.container)
        assertEquals(AudioTrack.SUB, stream.audio)
        assertNotNull(stream.subtitles.firstOrNull())
        assertEquals(1, stream.subtitles.size)
        val subtitle = stream.subtitles[0]
        assertTrue(subtitle.url.startsWith("https://upcloud.animanga.fun/fetch?url="))
        assertTrue(subtitle.url.endsWith("&ref=https://megaplay.buzz/"))
        assertEquals("English", subtitle.label)
        assertEquals("en", subtitle.language)
        assertEquals(listOf("/hianime/anime/154587/1/sub/hd-2"), fake.paths.toList())
    }
}
