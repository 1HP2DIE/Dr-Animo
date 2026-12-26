package com.animo.app.player.reanime

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.repo.SourceRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReAnime source: search→AniList join and delegation to the shared flix file chain. */
class ReAnimeSourceTest {

    private val searchFixture = File("src/test/resources/reanime/search.json").readText()

    private val flixBody = """
        {"success":true,"servers":[
          {"serverName":"HD-1","dataLink":"https://flix.example/e/abc123?v=1","dataType":"sub","hardsub":false},
          {"serverName":"HD-1","dataLink":"https://flix.example/e/abc123?v=1","dataType":"dub","hardsub":false},
          {"serverName":"H-SUB","dataLink":"https://flix.example/e/abc123?v=2","dataType":"sub","hardsub":true}
        ]}
    """.trimIndent()

    /** Devalue-encoded `/d/{aid}/__data.json`, shaped like the live player payload. */
    private val ticketBody = """
        {"type":"data","nodes":[null,{"type":"data","data":[
          {"video":1,"download":5},
          {"fileId":2,"filename":3,"sizeBytes":4},
          "60aa-file","Show - S01E01 [x].mkv",1124052844,
          {"base":6,"token":7},
          "https://fetch.example","test-token"
        ]}]}
    """.trimIndent()

    private class FakeNet(private val handler: (Request) -> Response) {
        val requests = mutableListOf<Request>()

        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                handler(request)
            }
            .build()
    }

    private fun response(
        request: Request,
        body: String,
        code: Int = 200,
        headers: Map<String, String> = emptyMap(),
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fake")
        .apply { headers.forEach { (name, value) -> header(name, value) } }
        .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        .build()

    private fun fake(): FakeNet = FakeNet { request ->
        val url = request.url.toString()
        when {
            url.startsWith("https://reanime.example/api/v1/search") -> response(request, searchFixture)
            url == "https://reanime.example/api/flix/154587/1" -> response(request, flixBody)
            url.startsWith("https://flix.example/d/abc123/__data.json") -> response(request, ticketBody)
            url.startsWith("https://fetch.example/download/60aa-file/progress") ->
                response(request, "data: {\"percent\":100,\"status\":\"ready\"}\n")
            url.startsWith("https://fetch.example/download/60aa-file?") ->
                response(request, "", code = 302, headers = mapOf("Location" to "https://cdn.example/signed.mkv"))
            url.startsWith("https://cdn.example/signed.mkv") -> response(request, "x", code = 206)
            url.startsWith("https://flix.example/e/abc123/__data.json") ->
                response(request, """{"type":"data","nodes":[]}""")
            else -> response(request, "{}", code = 404)
        }
    }

    private fun source(net: FakeNet) = ReAnimeSource(
        client = net.client(),
        api = { "https://reanime.example" },
        player = { "https://flix.example" },
        dispatcher = Dispatchers.Unconfined,
    )

    private fun request(anilistId: String? = null, titles: List<String> = listOf("Sousou no Frieren")) =
        SourceRequest(
            episode = Episode(id = 7L, animeId = 1, number = 1),
            anilistId = anilistId,
            titles = titles,
            year = 2023,
            isSeries = true,
        )

    @Test
    fun `known anilist id skips search and resolves the flix chain`() = runBlocking {
        val net = fake()
        val stream = source(net).resolve(request(anilistId = "154587"), AudioTrack.SUB, null).getOrThrow()

        assertEquals("https://cdn.example/signed.mkv", stream.masterUrl)
        assertEquals("https://flix.example/", stream.referer)
        assertEquals(StreamContainer.PROGRESSIVE, stream.container)
        assertEquals(AudioTrack.SUB, stream.audio)
        assertTrue(net.requests.none { it.url.encodedPath.startsWith("/api/v1/search") })
        assertTrue(net.requests.any { it.url.encodedPath == "/api/flix/154587/1" })
    }

    @Test
    fun `missing anilist id is discovered from the title search`() = runBlocking {
        val net = fake()
        val stream = source(net).resolve(request(anilistId = null), AudioTrack.SUB, null).getOrThrow()

        assertEquals("https://cdn.example/signed.mkv", stream.masterUrl)
        val search = net.requests.first { it.url.encodedPath == "/api/v1/search" }
        assertEquals("Sousou no Frieren", search.url.queryParameter("q"))
        assertEquals("20", search.url.queryParameter("limit"))
        assertEquals("1", search.url.queryParameter("typeahead"))
        assertTrue(net.requests.any { it.url.encodedPath == "/api/flix/154587/1" })
    }

    @Test
    fun `unknown title fails as NotFound without touching the flix api`() = runBlocking {
        val net = fake()
        val result = source(net).resolve(request(anilistId = null, titles = listOf("Unrelated Show")), AudioTrack.SUB, null)

        assertTrue(result.isFailure)
        assertTrue(net.requests.none { it.url.encodedPath.startsWith("/api/flix/") })
        assertTrue(source(net).languages(request(anilistId = null, titles = listOf("Unrelated Show"))).isEmpty())
    }

    @Test
    fun `languages list sub and dub when the flix response carries both`() = runBlocking {
        val languages = source(fake()).languages(request(anilistId = "154587"))
        assertEquals(listOf("sub", "dub"), languages.map { it.id })
    }

    @Test
    fun `dub request is answered from the same multi-audio file`() = runBlocking {
        val stream = source(fake()).resolve(request(anilistId = "154587"), AudioTrack.DUB, "dub").getOrThrow()
        assertEquals(AudioTrack.DUB, stream.audio)
        assertEquals("https://cdn.example/signed.mkv", stream.masterUrl)
    }
}
