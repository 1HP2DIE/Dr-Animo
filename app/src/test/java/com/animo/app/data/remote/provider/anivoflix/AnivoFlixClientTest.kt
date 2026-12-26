package com.animo.app.data.remote.provider.anivoflix

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnivoFlixClientTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("anivoflix/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    private fun response(request: Request, body: String, headers: Map<String, String> = emptyMap()): Response {
        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json; charset=utf-8".toMediaType()))
        headers.forEach { (key, value) -> builder.header(key, value) }
        return builder.build()
    }

    @Test
    fun `handshake and back channel page are requested and parsed from fixtures`() {
        val requests = mutableListOf<Request>()
        val requestBodies = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests += request
                if (request.method == "POST") {
                    val buffer = Buffer()
                    request.body?.writeTo(buffer)
                    requestBodies += buffer.readUtf8()
                    response(request, fixture("handshake.txt"), mapOf("gsessionid" to "gs-test"))
                } else {
                    response(request, fixture("listen_page.txt"))
                }
            }
            .build()

        val anivo = AnivoFlixClient(
            client = client,
            project = { "anivoflix" },
            apiKey = { "test-key" },
            dispatcher = Dispatchers.Unconfined,
        )

        val result = runBlocking {
            anivo.cataloguePage(offset = 100, limit = 100)
        }

        assertTrue(result.isSuccess)
        val page = result.getOrThrow()
        assertEquals(2, page.titles.size)
        assertEquals(100, page.offset)
        assertFalse(page.hasMore)

        assertEquals(2, requests.size)
        val handshake = requests[0]
        assertEquals("POST", handshake.method)
        assertEquals("8", handshake.url.queryParameter("VER"))
        assertEquals("projects/anivoflix/databases/(default)", handshake.url.queryParameter("database"))
        assertEquals("1", handshake.url.queryParameter("RID"))
        assertEquals("22", handshake.url.queryParameter("CVER"))
        assertEquals("gsessionid", handshake.url.queryParameter("X-HTTP-Session-Id"))
        assertEquals("test-key", handshake.url.queryParameter("key"))
        assertEquals("gl-js/ fire/10.12.2", handshake.header("X-Goog-Api-Client"))
        val body = requestBodies.single()
        assertTrue(body.contains("count=1&ofs=0&req0___data__="))
        val decoded = java.net.URLDecoder.decode(body.substringAfter("req0___data__="), "UTF-8")
        assertTrue(decoded.contains("\"collectionId\":\"movies\""))
        assertTrue(decoded.contains("\"limit\":100"))
        assertTrue(decoded.contains("\"offset\":100"))

        val backchannel = requests[1]
        assertEquals("GET", backchannel.method)
        assertEquals("rpc", backchannel.url.queryParameter("RID"))
        assertEquals("test-sid", backchannel.url.queryParameter("SID"))
        assertEquals("0", backchannel.url.queryParameter("AID"))
        assertEquals("0", backchannel.url.queryParameter("CI"))
        assertEquals("xmlhttp", backchannel.url.queryParameter("TYPE"))
        assertEquals("gs-test", backchannel.url.queryParameter("gsessionid"))
        assertEquals("test-key", backchannel.url.queryParameter("key"))
    }

    @Test
    fun `missing configuration fails without a request`() {
        var called = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                called = true
                chain.proceed(chain.request())
            }
            .build()
        val anivo = AnivoFlixClient(
            client = client,
            project = { "" },
            apiKey = { "" },
            dispatcher = Dispatchers.Unconfined,
        )

        assertFalse(anivo.isConfigured)
        val result = runBlocking { anivo.cataloguePage(0, 10) }
        assertTrue(result.isFailure)
        assertFalse(called)
    }
}
