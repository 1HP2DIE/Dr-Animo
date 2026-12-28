package com.animo.app.player.castle

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SECURITY_KEY_DATA = "ZkpBVG0qa2dmSg=="

/**
 * Season selection on Castle.
 *
 * The reported bug: a MovieLink row for Beast Games **S03** has episode titles `Episode 3` (no
 * season in the title), and Castle reset episode numbering per season, so `number == 3` matched
 * Season 1 Episode 3 — the viewer watched the wrong episode. A multi-season show without a season
 * hint is now refused; a season in the episode title picks that season's detail.
 */
class CastleSourceSeasonTest {

    private val key: ByteArray = CastleProtocol.deriveKey(SECURITY_KEY_DATA)

    @Test
    fun `multiple seasons without a season hint is refused instead of playing season 1`() {
        val site = multiSeasonSite()
        val source = CastleSource(client = site.client(), api = { BASE })

        val result = runBlocking { source.resolve(request(title = "Episode 3"), AudioTrack.DUB, "en") }

        assertTrue("expected NotFound, got ${result.exceptionOrNull()}", result.isFailure)
        assertTrue(result.exceptionOrNull() is ResolveException.NotFound)
        // No playback request was issued at all: the wrong episode is never fetched.
        assertTrue(site.videoRequests.isEmpty())
        assertTrue(runBlocking { source.languages(request(title = "Episode 3")) }.isEmpty())
    }

    @Test
    fun `a season in the episode title selects that season's episode`() {
        val site = multiSeasonSite()
        val source = CastleSource(client = site.client(), api = { BASE })

        val stream = runBlocking {
            source.resolve(request(title = "S03 · Episode 3"), AudioTrack.DUB, "en").getOrThrow()
        }

        assertEquals("https://cdn.example/stream.m3u8", stream.masterUrl)
        val body = site.videoRequests.single()
        assertTrue(body, body.contains("\"movieId\":\"203\""))
        assertTrue(body, body.contains("\"episodeId\":\"s3e3\""))
        assertTrue(body, body.contains("\"languageId\":\"1003\""))
    }

    @Test
    fun `a single season show still resolves without a season hint`() {
        val site = singleSeasonSite()
        val source = CastleSource(client = site.client(), api = { BASE })

        val stream = runBlocking {
            source.resolve(request(title = "Episode 2", number = 2), AudioTrack.DUB, "en").getOrThrow()
        }

        assertEquals("https://cdn.example/stream.m3u8", stream.masterUrl)
        val body = site.videoRequests.single()
        assertTrue(body, body.contains("\"movieId\":\"500\""))
        assertTrue(body, body.contains("\"episodeId\":\"s1e2\""))
    }

    // ------------------------------------------------------------------ fixtures

    private fun multiSeasonSite(): CastleSite = CastleSite(
        search = """{"code":200,"data":{"rows":[{"id":"100","title":"Beast Games","movieType":"TV","year":2026}]}}""",
        details = mapOf(
            "100" to detail(episodes = "", seasons = """[{"movieId":"201","number":1},{"movieId":"202","number":2},{"movieId":"203","number":3}]"""),
            "201" to detail(episodes = episodes("s1", 5)),
            "202" to detail(episodes = episodes("s2", 5)),
            "203" to detail(episodes = episodes("s3", 5)),
        ),
        key = key,
    )

    private fun singleSeasonSite(): CastleSite = CastleSite(
        search = """{"code":200,"data":{"rows":[{"id":"500","title":"Beast Games","movieType":"TV","year":2026}]}}""",
        details = mapOf("500" to detail(episodes = episodes("s1", 3))),
        key = key,
    )

    private fun episodes(prefix: String, count: Int): String =
        (1..count).joinToString(",") { number ->
            """{"id":"${prefix}e$number","number":$number,"tracks":$TRACKS}"""
        }

    private fun detail(episodes: String, seasons: String? = null): String =
        """{"code":200,"data":{"title":"Beast Games","movieType":"TV",""" +
            (seasons?.let { "\"seasons\":$it," }.orEmpty()) +
            """"episodes":[$episodes]}}"""

    private fun request(title: String, number: Int = 3): SourceRequest = SourceRequest(
        episode = Episode(id = 1, animeId = 1, number = number, title = title),
        anilistId = null,
        titles = listOf("Beast Games"),
        year = 2026,
        isSeries = true,
    )

    /** Castle's encrypted API answered from an in-memory table — no socket is opened. */
    private class CastleSite(
        private val search: String,
        private val details: Map<String, String>,
        private val key: ByteArray,
    ) {
        val videoRequests = mutableListOf<String>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val body = when (path) {
                    "/v0.1/system/getSecurityKey/1" ->
                        """{"code":200,"msg":"OK","data":"$SECURITY_KEY_DATA"}"""
                    "/film-api/v1.1.0/movie/searchByKeyword" -> encrypt(search)
                    "/film-api/v1.9.9/movie" -> {
                        val movieId = request.url.queryParameter("movieId").orEmpty()
                        val payload = details[movieId] ?: error("no detail fixture for movieId=$movieId")
                        encrypt(payload)
                    }
                    "/film-api/v2.0.1/movie/getVideo2" -> {
                        val payload = Buffer().also { buffer -> request.body?.writeTo(buffer) }.readUtf8()
                        videoRequests += payload
                        encrypt("""{"code":200,"data":{"videoUrl":"https://cdn.example/stream.m3u8"}}""")
                    }
                    else -> error("unexpected Castle request: $path")
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("ok")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        private fun encrypt(plain: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
            return Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
        }
    }

    private companion object {
        const val BASE = "https://castle.example"
        const val TRACKS =
            """[{"languageId":1018,"languageName":"Hindi","abbreviate":"hi","existIndividualVideo":false},""" +
                """{"languageId":1003,"languageName":"English","abbreviate":"en","existIndividualVideo":false}]"""
    }
}
