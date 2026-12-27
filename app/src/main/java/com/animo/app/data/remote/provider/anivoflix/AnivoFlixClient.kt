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
 * Firestore WebChannel client for AnivoFlix's public `movies` collection and its episode
 * subcollections.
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
 * One call reads one structured-query page and closes the back channel as soon as the snapshot is
 * complete. The same primitive serves three queries:
 *
 * ```
 * movies                                        → catalogue rows
 * movies/{id}/seasons                           → season list
 * movies/{id}/seasons/{sid}/episodes            → episode list (each with its embed link)
 * ```
 *
 * Plain JVM (`okhttp3`, coroutines, no `android.*`), so the page loop is unit-testable with an
 * OkHttp interceptor.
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
) : AnivoFlixCatalogue, AnivoFlixMediaSource {

    override val isConfigured: Boolean
        get() = project().trim().isNotEmpty() && apiKey().trim().isNotEmpty()

    override suspend fun cataloguePage(offset: Int, limit: Int): Result<AnivoFlixPage> {
        if (!isConfigured) {
            return Result.failure(AnivoFlixException("AnivoFlix Firestore project or API key is not configured"))
        }
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 1_000)
        return try {
            val titles = listen(
                collectionId = AnivoFlixCatalogue.COLLECTION,
                parentDocument = null,
                offset = safeOffset,
                limit = safeLimit,
                parseFrame = { frame ->
                    val batch = AnivoFlixWire.parseChannelFrame(frame)
                    AnivoFlixDocBatch(
                        sid = batch.sid,
                        docs = batch.titles,
                        complete = batch.complete,
                        error = batch.error,
                    )
                },
            )
            val unique = titles.associateBy { it.id }.values.toList()
            log("anivoflix page offset=$safeOffset got=${unique.size} complete=true")
            Result.success(
                AnivoFlixPage(
                    offset = safeOffset,
                    titles = unique,
                    hasMore = unique.size >= safeLimit,
                ),
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix page $safeOffset failed: ${error.javaClass.simpleName}")
            Result.failure(error)
        }
    }

    /**
     * Seasons of one title: `movies/{docId}/seasons`.
     *
     * The Firestore documents are read fresh on every call — they are tiny and the provider adds a
     * season without touching the catalogue row.
     */
    override suspend fun seasons(docId: String): Result<List<AnivoFlixSeason>> {
        val id = docId.trim().trim('/')
        if (!isConfigured) {
            return Result.failure(AnivoFlixException("AnivoFlix Firestore project or API key is not configured"))
        }
        if (id.isEmpty() || id.contains('/')) {
            return Result.failure(AnivoFlixException("AnivoFlix title id is invalid"))
        }
        return try {
            val seasons = listen(
                collectionId = COLLECTION_SEASONS,
                parentDocument = "${AnivoFlixCatalogue.COLLECTION}/$id",
                offset = 0,
                limit = SUBCOLLECTION_LIMIT,
                parseFrame = AnivoFlixWire::parseSeasonsFrame,
            )
            val unique = seasons.associateBy { it.id }.values.toList()
            log("anivoflix seasons doc=$id got=${unique.size}")
            Result.success(unique)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix seasons doc=$id failed: ${error.javaClass.simpleName}")
            Result.failure(error)
        }
    }

    /** Episodes of one season: `movies/{docId}/seasons/{seasonId}/episodes`. */
    override suspend fun episodes(docId: String, seasonId: String): Result<List<AnivoFlixEpisode>> {
        val id = docId.trim().trim('/')
        val season = seasonId.trim().trim('/')
        if (!isConfigured) {
            return Result.failure(AnivoFlixException("AnivoFlix Firestore project or API key is not configured"))
        }
        if (id.isEmpty() || id.contains('/') || season.isEmpty() || season.contains('/')) {
            return Result.failure(AnivoFlixException("AnivoFlix season id is invalid"))
        }
        return try {
            val episodes = listen(
                collectionId = COLLECTION_EPISODES,
                parentDocument = "${AnivoFlixCatalogue.COLLECTION}/$id/$COLLECTION_SEASONS/$season",
                offset = 0,
                limit = SUBCOLLECTION_LIMIT,
                parseFrame = AnivoFlixWire::parseEpisodesFrame,
            )
            val unique = episodes.associateBy { it.id }.values.toList()
            log("anivoflix episodes doc=$id season=$season got=${unique.size}")
            Result.success(unique)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("anivoflix episodes doc=$id season=$season failed: ${error.javaClass.simpleName}")
            Result.failure(error)
        }
    }

    // ------------------------------------------------------------------ WebChannel transport

    /**
     * Runs one Listen snapshot for [collectionId] under [parentDocument] (a document path relative
     * to `documents/`, or `null` for a top-level collection) and returns the mapped documents of
     * the completed snapshot. Throws on transport/protocol failure; callers wrap into a `Result`.
     */
    private suspend fun <T> listen(
        collectionId: String,
        parentDocument: String?,
        offset: Int,
        limit: Int,
        parseFrame: (String) -> AnivoFlixDocBatch<T>,
    ): List<T> {
        val projectId = project().trim()
        val key = apiKey().trim()
        val database = "projects/$projectId/databases/(default)"
        val base = endpoint.toHttpUrlOrNull()
            ?: throw AnivoFlixException("AnivoFlix Firestore endpoint is invalid")

        val handshakeUrl = base.newBuilder()
            .addQueryParameter("VER", "8")
            .addQueryParameter("database", database)
            .addQueryParameter("RID", "1")
            .addQueryParameter("CVER", "22")
            .addQueryParameter("X-HTTP-Session-Id", "gsessionid")
            .apply { if (key.isNotEmpty()) addQueryParameter("key", key) }
            .build()

        val listenJson = AnivoFlixWire.listenRequest(
            database = database,
            offset = offset,
            limit = limit,
            collectionId = collectionId,
            parentDocument = parentDocument,
        )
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

        val docs = ArrayList<T>(INITIAL_DOCS)
        var complete = false
        var streamError: String? = null
        var frames = 0
        var seenChars = 0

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
                    seenChars += read
                    parser.feed(String(chars, 0, read).toByteArray(Charsets.UTF_8))
                    for (frame in parser.drainFrames()) {
                        frames++
                        val batch = parseFrame(frame)
                        if (batch.error != null && streamError == null) streamError = batch.error
                        docs += batch.docs
                        if (batch.complete) {
                            complete = true
                            break
                        }
                    }
                }
            }
        }

        log("anivoflix listen $collectionId: frames=$frames chars=$seenChars docs=${docs.size} complete=$complete")
        streamError?.let { throw AnivoFlixException(it) }
        if (!complete) {
            throw AnivoFlixException("Firestore listen stream ended before the snapshot completed")
        }
        return docs
    }

    private companion object {
        const val DEFAULT_ENDPOINT =
            "https://firestore.googleapis.com/google.firestore.v1.Firestore/Listen/channel"
        const val API_CLIENT = "gl-js/ fire/10.12.2"
        const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"
        const val MAX_STREAM_BYTES = 4_000_000
        const val READ_CHARS = 4096
        const val INITIAL_DOCS = 128
        const val SUBCOLLECTION_LIMIT = 200
        const val COLLECTION_SEASONS = "seasons"
        const val COLLECTION_EPISODES = "episodes"
        val FORM_MEDIA_TYPE = FORM_CONTENT_TYPE.toMediaType()
    }
}

/** Transport or protocol failure reading the AnivoFlix catalogue. */
class AnivoFlixException(message: String, cause: Throwable? = null) : IOException(message, cause)
