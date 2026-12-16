package com.animo.app.net

import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The transport's OkHttp rung must forward the caller's declared `Content-Type` on POST.
 *
 * Regression: the rung built every body as `text/plain; charset=utf-8`. OkHttp's BridgeInterceptor
 * replaces the `Content-Type` header with the RequestBody's media type, so the caller's
 * `application/x-www-form-urlencoded` was silently lost; toono's WordPress `admin-ajax.php`
 * answered HTTP 400 with a one-byte body and the Hindi catalogue sync failed on page 1.
 */
class OkHttpTransportChannelTest {

    private lateinit var server: LoopbackPostServer
    private val contentType = AtomicReference<String?>(null)
    private val body = AtomicReference<String?>(null)

    @Before
    fun setUp() {
        server = LoopbackPostServer { headers, requestBody ->
            contentType.set(headers["content-type"])
            body.set(requestBody)
        }
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `post keeps the caller content type on the wire`() = runBlocking {
        val channel = OkHttpTransportChannel(OkHttpClient(), name = "okhttp")
        val form = "action=action_search&vars=%7B%7D"

        val outcome = channel.post(
            url = "http://127.0.0.1:${server.port}/form",
            body = form,
            headers = mapOf(
                "Content-Type" to "application/x-www-form-urlencoded",
                "User-Agent" to "test-agent",
            ),
            timeoutMs = 5_000,
        )

        assertTrue("expected Ok, was $outcome", outcome is ChannelOutcome.Ok)
        assertEquals(form, body.get())
        // OkHttp appends `; charset=utf-8` to text media types; the base type must be the caller's.
        assertEquals(
            "application/x-www-form-urlencoded",
            contentType.get()?.substringBefore(';')?.trim(),
        )
    }

    @Test
    fun `post without a declared type still sends a body`() = runBlocking {
        val channel = OkHttpTransportChannel(OkHttpClient(), name = "okhttp")

        val outcome = channel.post(
            url = "http://127.0.0.1:${server.port}/form",
            body = "plain-body",
            headers = emptyMap(),
            timeoutMs = 5_000,
        )

        assertTrue("expected Ok, was $outcome", outcome is ChannelOutcome.Ok)
        assertEquals("plain-body", body.get())
    }

    /** Tiny loopback server: captures the request headers and body, answers 200 `{\"ok\":true}`. */
    private class LoopbackPostServer(
        private val onRequest: (headers: Map<String, String>, body: String) -> Unit,
    ) : Closeable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort

        private val worker = Thread {
            while (!socket.isClosed) {
                try {
                    socket.accept().use(::handle)
                } catch (_: Exception) {
                    // Closed while accepting.
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun handle(client: java.net.Socket) {
            client.soTimeout = 5_000
            val input = client.getInputStream()
            val headers = LinkedHashMap<String, String>()
            input.readLineText() // request line
            while (true) {
                val line = input.readLineText() ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val payload = ByteArray(length)
            var read = 0
            while (read < length) {
                val count = input.read(payload, read, length - read)
                if (count < 0) break
                read += count
            }
            onRequest(headers, String(payload, 0, read, Charsets.UTF_8))

            val reply = "{\"ok\":true}".toByteArray()
            val out = client.getOutputStream()
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                    "Content-Length: ${reply.size}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(reply)
            out.flush()
        }

        override fun close() {
            socket.close()
            worker.join(1_000)
        }

        private fun InputStream.readLineText(): String? {
            val line = StringBuilder()
            while (true) {
                val byte = read()
                if (byte == -1) return if (line.isEmpty()) null else line.toString()
                if (byte == '\n'.code) return line.toString().trimEnd('\r')
                line.append(byte.toChar())
            }
        }
    }
}
