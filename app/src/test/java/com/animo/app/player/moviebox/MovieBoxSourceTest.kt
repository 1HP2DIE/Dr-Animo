package com.animo.app.player.moviebox

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.ResolveException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The H5 `/subject/play` endpoint now answers a 23-second placeholder for every title; the real
 * episode comes from the signed mobile BFF (`play-info/v2`) and needs the `Cookie` from
 * `signCookie` on manifest and segments.
 */
class MovieBoxSourceTest {

    private val searchJson = """
        {"code":0,"message":"ok","data":{"pager":{"page":"1","perPage":20,"totalCount":1,"hasMore":false},
        "items":[{"subjectId":"7148079028095045304","subjectType":1,"title":"Fight Club",
        "detailPath":"fight-club-ompnMNdh2w8","releaseDate":"1999-10-15","hasResource":true}]}}
    """.trimIndent()

    private val detailJson = """
        {"code":0,"message":"ok","data":{"subject":{"subjectId":"7148079028095045304","subjectType":1,
        "title":"Fight Club","releaseDate":"1999-10-15","duration":8340,
        "dubs":[{"subjectId":"7148079028095045304","lanName":"Original Audio","lanCode":"en",
        "original":true,"type":0,"detailPath":"fight-club-ompnMNdh2w8"}]},"resource":{"seasons":[]}}}
    """.trimIndent()

    private val h5Promo = """
        {"code":0,"message":"ok","data":{"streams":[{"format":"MP4","id":"1",
        "url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4",
        "resolutions":"","size":"824720","duration":23,"codecName":"h264","signCookie":"","vipLocked":false}],
        "freeNum":0,"hasResource":true}}
    """.trimIndent()

    private val h5Real = """
        {"code":0,"message":"ok","data":{"streams":[{"format":"MP4","id":"4383802450172593032",
        "url":"https://bcdnxw.hakunaymatata.com/resource/deadbeef.mp4?sign=abc&t=1",
        "resolutions":"1080","size":"2623337423","duration":8340,"codecName":"h264",
        "signCookie":"","vipLocked":false}],"freeNum":0,"hasResource":true}}
    """.trimIndent()

    private val nativeReal = """
        {"code":0,"message":"ok","data":{"streams":[{"format":"DASH","id":"7623918964309382304",
        "url":"https://sbcdn7.hakunaymatata.com/low/480p/20277658/v1/1135636/index.mpd",
        "resolutions":"1080,720,480","size":"272970930","duration":8340,"codecName":"hevc",
        "signCookie":"Edge-Cache-Cookie=urlprefix=aHR0cHM6Ly9zYmNkbjcuaGFrdW5heW1hdGF0YS5jb20vbG93LzQ4MHAvMjAyNzc2NTgvdjEvMTEzNTYzNi8:sign=4ab5bdf48fd11281f5c4f35d457ba377:t=1798305886",
        "idType":""}],"title":"","displayResolutions":"480,720,1080","cdnThrottleLevel":0}}
    """.trimIndent()

    private val nativePlaceholder = """
        {"code":0,"message":"ok","data":{"streams":[{"format":"MP4","id":"1",
        "url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4",
        "resolutions":"","size":"824720","duration":23,"codecName":"h264","signCookie":""}]}}
    """.trimIndent()

    private class FakeNative(
        private val play: MovieBoxNativePlay = MovieBoxNativePlay(emptyList()),
        private val resources: List<MovieBoxNativeResource> = emptyList(),
        private val playFailure: Throwable? = null,
    ) : MovieBoxNativeApi {
        var playCalls = 0
        var resourceCalls = 0

        override suspend fun playInfoV2(subjectId: String, season: Int, episode: Int): MovieBoxNativePlay {
            playCalls += 1
            playFailure?.let { throw it }
            return play
        }

        override suspend fun resourceV2(subjectId: String, season: Int, episode: Int): List<MovieBoxNativeResource> {
            resourceCalls += 1
            return resources
        }
    }

    private fun response(req: Request, body: String, code: Int = 200, xUser: String? = null): Response {
        val builder = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "ERR")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        if (xUser != null) builder.header("x-user", xUser)
        return builder.build()
    }

    private fun h5Client(playBody: String, playCode: Int = 200): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val path = req.url.encodedPath
                    when {
                        path.endsWith("/home") -> response(
                            req,
                            "{}",
                            xUser = """{"token":"eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjE4MDUxNzc3Nzh9.sig"}""",
                        )
                        path.endsWith("/subject/search") -> response(req, searchJson)
                        path.endsWith("/detail") -> response(req, detailJson)
                        path.endsWith("/media-player/get-domain") -> response(
                            req,
                            """{"code":0,"message":"ok","data":"https://player.test/"}""",
                        )
                        path.endsWith("/subject/play") -> response(req, playBody, playCode)
                        path.endsWith("/subject/caption") -> response(
                            req,
                            """{"code":0,"message":"ok","data":{"captions":[]}}""",
                        )
                        else -> response(req, "{}", 404)
                    }
                },
            )
            .build()

    private fun source(
        playBody: String,
        native: MovieBoxNativeApi,
        playCode: Int = 200,
    ): MovieBoxSource = MovieBoxSource(
        api = { "https://h5.test/wefeed-h5api-bff" },
        host = { "moviebox.ph" },
        referer = { "https://moviebox.ph/" },
        log = {},
        dispatcher = Dispatchers.Unconfined,
        client = h5Client(playBody, playCode),
        native = { native },
    )

    private val request = SourceRequest(
        episode = Episode(id = 1L, animeId = 1, number = 1, title = "Fight Club"),
        anilistId = null,
        titles = listOf("Fight Club"),
        year = 1999,
        isSeries = false,
    )

    @Test
    fun `H5 promo falls back to native DASH stream with the signed cookie`() = runBlocking {
        val native = FakeNative(play = MovieBoxNativeProtocol.parsePlayInfoV2(nativeReal))
        val result = source(h5Promo, native).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isSuccess)
        val stream = result.getOrThrow()
        assertEquals(
            "https://sbcdn7.hakunaymatata.com/low/480p/20277658/v1/1135636/index.mpd",
            stream.masterUrl,
        )
        assertEquals(StreamContainer.DASH, stream.container)
        assertEquals("", stream.referer)
        assertEquals(MovieBoxNativeProtocol.USER_AGENT, stream.userAgent)
        assertTrue(stream.headers["Cookie"]?.startsWith("Edge-Cache-Cookie=urlprefix=") == true)
        assertEquals(1, native.playCalls)
    }

    @Test
    fun `H5 real stream is used without reaching the native endpoint`() = runBlocking {
        val native = FakeNative(playFailure = AssertionError("native must not be called"))
        val result = source(h5Real, native).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isSuccess)
        val stream = result.getOrThrow()
        assertEquals("https://bcdnxw.hakunaymatata.com/resource/deadbeef.mp4?sign=abc&t=1", stream.masterUrl)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertTrue(stream.referer.startsWith("https://player.test/"))
        assertTrue(stream.headers.isEmpty())
        assertEquals(0, native.playCalls)
        assertEquals(0, native.resourceCalls)
    }

    @Test
    fun `native resource v2 MP4 is the last fallback and carries no referer`() = runBlocking {
        val native = FakeNative(
            play = MovieBoxNativePlay(emptyList()),
            resources = listOf(
                MovieBoxNativeResource(
                    id = "11",
                    title = "Fight Club",
                    link = "https://bcdn.hakunaymatata.com/resource/h265/a.mp4?sign=x",
                    resolution = 480,
                    codec = "h265",
                    size = 1000L,
                    duration = 8340L,
                    season = 0,
                    episode = 0,
                    linkType = 1,
                    requiresMember = false,
                ),
            ),
        )
        val result = source(h5Promo, native).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isSuccess)
        val stream = result.getOrThrow()
        assertEquals("https://bcdn.hakunaymatata.com/resource/h265/a.mp4?sign=x", stream.masterUrl)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertEquals("", stream.referer)
        assertEquals(1, native.playCalls)
        assertEquals(1, native.resourceCalls)
    }

    @Test
    fun `all placeholder streams fail with the promo message`() = runBlocking {
        val native = FakeNative(play = MovieBoxNativeProtocol.parsePlayInfoV2(nativePlaceholder))
        val result = source(h5Promo, native).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
        assertEquals("MovieBox returned only a promotional placeholder", error?.message)
    }

    @Test
    fun `H5 play failure still falls back to native play-info`() = runBlocking {
        val native = FakeNative(play = MovieBoxNativeProtocol.parsePlayInfoV2(nativeReal))
        val result = source("{}", native, playCode = 500).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isSuccess)
        assertEquals(StreamContainer.DASH, result.getOrThrow().container)
        assertEquals(1, native.playCalls)
    }

    @Test
    fun `native failure with empty resources fails cleanly`() = runBlocking {
        val native = FakeNative(playFailure = IllegalStateException("network down"))
        val result = source(h5Promo, native).resolve(request, AudioTrack.SUB, null)

        assertTrue(result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue(error is ResolveException.NotFound)
        assertEquals("MovieBox returned only a promotional placeholder", error?.message)
        assertNull(result.getOrNull())
    }
}
