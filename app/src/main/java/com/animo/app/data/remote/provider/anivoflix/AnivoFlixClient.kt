package com.animo.app.data.remote.provider.anivoflix

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.player.fallback.awaitResponse
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Firestore WebChannel client for AnivoFlix's public `movies` collection.
 *
 * The REST API's quota is not available to this project, so the client speaks the browser SDK's
 * `Listen/channel` protocol directly:
 *
 * ```
 * POST {endpoint}?VER=8&database=projects/<project>/databases/(default)&RID=1&CVER=22
 *      &X-HTTP-Session-Id=gsessionid&key=<apiKey>
 *      content-type: application/x-www-form-urlencoded
 *      body: count=1&ofs=0&req0___data__=<ListenRequest JSON>
 *   -> [[0,["c","<SID>","",8,…]]]
 *
 * GET {endpoint}?VER=8&database=…&RID=rpc&SID=<SID>&AID=0&CI=0&TYPE=xmlhttp&key=<apiKey>
 *   -> length-prefixed or plain WebChannel ListenResponse frames until a CURRENT targetChange
 * ```
 *
 * One call reads one structured-query page (`limit`/`offset` over `movies` ordered by `__name__`)
 * and closes the back channel as soon as the snapshot is complete. Plain JVM (`okhttp3`,
 * coroutines, no `android.*`), so the page loop is unit-testable with an OkHttp interceptor.
 *
 * @param project Firestore project id, read from the vault by the caller.
 * @param apiKey public Firebase web API key, read from the vault.
 * @param endpoint overridable for tests; production uses [DEFAULT_ENDPOINT].
 * @param maxStreamBytes cap on the back-channel body so a runaway stream cannot exhaust memory.
 * @param log one-line trace sink; never includes the endpoint host or API key.
 */
class AnivoFlixClient(
    private val client: OkHttpClient,
    private val project: () -> String,
    private val apiKey: () -> String,
    private val endpoint: String = DEFAULT_ENDPOINT,
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val apiClient: String = API_CLIENT,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxStreamBytes: Int = MAX_STREAM_BYTES,
    private val log: (String) -> Unit = {},
) : AnivoFlixCatalogue {

    override val isConfigured: Boolean
        get() = project().trim().isNotEmpty() && apiKey().trim().isNotEmpty()

    override suspend fun cataloguePage(offset: Int, limit: Int): Result<AnivoFlixPage> {
        if (!isConfigured) {
            return Result.failure(AnivoFlixException("AnivoFlix Firestore project or API key is not configured"))
        }
        return try {
            fetchPage(offset.coerceAtLeast(0), limit.coerceIn(1, 1_000))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix page $offset failed: ${error.javaClass.simpleName}")
            Result.failure(error)
        }
    }

    private suspend fun fetchPage(offset: Int, limit: Int): Result<AnivoFlixPage> {
        val projectId = project().trim()
        val key = apiKey().trim()
        val database = "projects/$projectId/databases/(default)"
        val base = endpoint.toHttpUrlOrNull()
            ?: return Result.failure(AnivoFlixException("AnivoFlix Firestore endpoint is invalid"))

        val handshakeUrl = base.newBuilder()
            .addQueryParameter("VER", "8")
            .addQueryParameter("database", database)
            .addQueryParameter("RID", "1")
            .addQueryParameter("CVER", "22")
            .addQueryParameter("X-HTTP-Session-Id", "gsessionid")
            .apply { if (key.isNotEmpty()) addQueryParameter("key", key) }
            .build()

        val listenJson = AnivoFlixWire.listenRequest(database, offset, limit)
        val formBody = buildString {
            append("count=1&ofs=0&req0___data__=")
            append(URLEncoder.encode(listenJson, "UTF-8"))
        }.toRequestBody(FORM_MEDIA_TYPE)

        val handshake = Request.Builder()
            .url(handshakeUrl)
            .post(formBody)
            .header("User-Agent", userAgent)
            .header("X-Goog-Api-Client", apiClient)
            .header("Content-Type", FORM_CONTENT_TYPE)
            .apply { if (key.isNotEmpty()) header("X-Goog-Api-Key", key) }
            .build()

        val handshakeResponse = withContext(dispatcher) { client.newCall(handshake).awaitResponse() }
        var sessionParam = ""
        val handshakeBody = handshakeResponse.use { response ->
            if (!response.isSuccessful) {
                throw AnivoFlixException("Firestore handshake HTTP ${response.code}")
            }
            sessionParam = response.header("gsessionid")
                ?: response.header("x-http-session-id")
                ?: response.header("X-HTTP-Session-Id")
                ?: ""
            response.body?.string().orEmpty()
        }

        val handshakeBatch = AnivoFlixWire.parseChannelBody(handshakeBody)
        handshakeBatch.error?.let { throw AnivoFlixException(it) }
        val sid = handshakeBatch.sid
            ?: throw AnivoFlixException("Firestore handshake returned no session id")

        val backchannelUrl = base.newBuilder()
            .addQueryParameter("VER", "8")
            .addQueryParameter("database", database)
            .addQueryParameter("RID", "rpc")
            .addQueryParameter("SID", sid)
            .addQueryParameter("AID", "0")
            .addQueryParameter("CI", "0")
            .addQueryParameter("TYPE", "xmlhttp")
            .apply { if (key.isNotEmpty()) addQueryParameter("key", key) }
            .apply { if (sessionParam.isNotBlank()) addQueryParameter("gsessionid", sessionParam) }
            .build()

        val backchannel = Request.Builder()
            .url(backchannelUrl)
            .get()
            .header("User-Agent", userAgent)
            .header("X-Goog-Api-Client", apiClient)
            .apply { if (key.isNotEmpty()) header("X-Goog-Api-Key", key) }
            .build()

        val titles = ArrayList<AnivoFlixTitle>(limit.coerceAtMost(256))
        var complete = false
        var streamError: String? = null

        val response = withContext(dispatcher) { client.newCall(backchannel).awaitResponse() }
        withContext(dispatcher) {
            response.use { body ->
                if (!body.isSuccessful) {
                    throw AnivoFlixException("Firestore listen HTTP ${body.code}")
                }
                val payload = body.body?.byteStream()
                    ?: throw AnivoFlixException("Firestore listen returned an empty body")
                val parser = AnivoFlixWire.ChannelStreamParser()
                val reader = payload.reader(Charsets.UTF_8)
                val chars = CharArray(READ_CHARS)
                var seen = 0

                while (!complete && seen < maxStreamBytes) {
                    val read = reader.read(chars)
                    if (read < 0) break
                    if (read == 0) continue
                    seen += read
                    parser.feed(String(chars, 0, read).toByteArray(Charsets.UTF_8))
                    for (frame in parser.drainFrames()) {
                        val batch = AnivoFlixWire.parseChannelFrame(frame)
                        if (batch.error != null && streamError == null) streamError = batch.error
                        titles += batch.titles
                        if (batch.complete) {
                            complete = true
                            break
                        }
                    }
                }
            }
        }

        streamError?.let { return Result.failure(AnivoFlixException(it)) }
        if (!complete) {
            return Result.failure(
                AnivoFlixException("Firestore listen stream ended before the snapshot completed"),
            )
        }

        val unique = titles.associateBy { it.id }.values.toList()
        log("anivoflix page offset=$offset got=${unique.size} complete=$complete")
        return Result.success(
            AnivoFlixPage(
                offset = offset,
                titles = unique,
                hasMore = unique.size >= limit,
            ),
        )
    }

    private companion object {
        const val DEFAULT_ENDPOINT =
            "https://firestore.googleapis.com/google.firestore.v1.Firestore/Listen/channel"
        const val API_CLIENT = "gl-js/ fire/10.12.2"
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
        const val MAX_STREAM_BYTES = 4_000_000
        const val READ_CHARS = 4096
        val FORM_MEDIA_TYPE = FORM_CONTENT_TYPE.toMediaType()
    }
}

/** Transport or protocol failure reading the AnivoFlix catalogue. */
class AnivoFlixException(message: String, cause: Throwable? = null) : IOException(message, cause)
