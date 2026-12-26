package com.animo.app.player.moviebox

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Typed failure from the MovieBox BFF (status + short message, never a raw payload). */
class MovieBoxException(val status: Int, message: String) : IOException(message)

/**
 * Client for the MovieBox **H5 BFF** (`wefeed-h5api-bff`) — the anonymous web API.
 *
 * The chain is unauthenticated apart from a free guest JWT that the server hands back in the
 * `x-user` response header of `GET /home`; there is no signing and no payload encryption on this
 * BFF (the Android `wefeed-mobile-bff` is different and not used here).
 *
 * Pure JVM: OkHttp + kotlinx.serialization only, so the whole class is unit-testable against a mock
 * server. All hosts arrive as constructor arguments (the vault supplies them in production).
 *
 * @param client shared OkHttp client.
 * @param baseUrl BFF root, e.g. `https://h5-api.aoneroom.com/wefeed-h5api-bff` (vault slot).
 * @param host site host sent as `?host=`, e.g. `moviebox.ph` (vault slot).
 * @param refererOrigin `Referer`/`Origin` for metadata calls, e.g. `https://moviebox.ph/`.
 * @param userAgent desktop Chrome UA the BFF expects.
 * @param log one-line trace sink (no-op by default).
 */
class MovieBoxClient(
    private val client: OkHttpClient,
    baseUrl: String,
    private val host: String,
    refererOrigin: String,
    private val userAgent: String = UA,
    private val log: (String) -> Unit = {},
) {

    private val base: String = baseUrl.trim().trimEnd('/')
    private val origin: String = refererOrigin.trim().trimEnd('/')
    private val siteReferer: String = origin + "/"

    /** The desktop Chrome UA the BFF expects; also used by the source for media requests. */
    val mediaUserAgent: String get() = userAgent

    @Volatile
    private var bearer: String? = null

    @Volatile
    private var playerDomain: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    // ------------------------------------------------------------------ public API

    suspend fun search(keyword: String, page: Int = 1, perPage: Int = 20): List<MovieBoxItem> {
        val payload = buildJsonObject {
            put("keyword", JsonPrimitive(keyword))
            put("page", JsonPrimitive(page))
            put("perPage", JsonPrimitive(perPage))
        }
        val body = requestWithAuth {
            Request.Builder()
                .url("$base/subject/search?host=$host")
                .headers(metadataHeaders(withAuth = true))
                .post(payload.toString().toRequestBody(JSON_MEDIA))
                .build()
        }
        return MovieBoxProtocol.parseSearch(body)
    }

    suspend fun detail(detailPath: String): MovieBoxDetail? {
        val body = requestWithAuth {
            Request.Builder()
                .url("$base/detail?detailPath=${detailPath.encoded()}&host=$host")
                .headers(metadataHeaders(withAuth = true))
                .get()
                .build()
        }
        return MovieBoxProtocol.parseDetail(body)
    }

    /** The player origin used to build the Referer the media CDN requires. Cached per process. */
    suspend fun playerDomain(): String {
        playerDomain?.let { return it }
        val body = requestWithAuth {
            Request.Builder()
                .url("$base/media-player/get-domain?host=$host")
                .headers(metadataHeaders(withAuth = true))
                .get()
                .build()
        }
        val domain = MovieBoxProtocol.parseDomain(body)
            ?: throw MovieBoxException(500, "moviebox: no player domain in answer")
        playerDomain = domain
        return domain
    }

    /**
     * `GET /subject/play` for one language subject and episode.
     *
     * Returns the streams AND the exact Referer that was sent; the CDN rejects requests without it
     * (429), so the resolver must apply the same Referer to the play request and every MP4 Range
     * request.
     */
    suspend fun play(
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        isSeries: Boolean,
        lang: String = "en",
    ): MovieBoxPlay {
        val referer = refererFor(
            subjectId = subjectId,
            detailPath = detailPath,
            season = season,
            episode = episode,
            isSeries = isSeries,
            lang = lang,
        )
        val body = requestWithAuth {
            Request.Builder()
                .url(
                    "$base/subject/play?subjectId=${subjectId.encoded()}&se=$season&ep=$episode" +
                        "&detailPath=${detailPath.encoded()}&host=$host&streamSignType=1",
                )
                .headers(
                    metadataHeaders(withAuth = true).newBuilder()
                        .set("Referer", referer)
                        // Headers the live site's player adds on `/subject/play`.
                        .set("X-Vip-Restrict", "1")
                        .set("X-No-High-Risk-Restrict", "0")
                        .set("x-fetc-url", "h5sec ")
                        .set("x-fetch-thief", "everyday ")
                        .build(),
                )
                .get()
                .build()
        }
        return MovieBoxProtocol.parsePlay(body)
    }

    /**
     * The exact player-page Referer for one subject/episode. Public so the resolver can hand the
     * same value to Media3 for the MP4 Range requests (the CDN answers 429 without it).
     */
    suspend fun refererFor(
        subjectId: String,
        detailPath: String,
        season: Int,
        episode: Int,
        isSeries: Boolean,
        lang: String = "en",
    ): String = MovieBoxProtocol.playerReferer(
        domain = playerDomain(),
        detailPath = detailPath,
        subjectId = subjectId,
        season = season,
        episode = episode,
        isSeries = isSeries,
        lang = lang,
    )

    /** `GET /subject/caption` → signed SRT URLs for one stream id. */
    suspend fun captions(
        format: String,
        streamId: String,
        subjectId: String,
        detailPath: String,
    ): List<MovieBoxCaption> {
        val body = requestWithAuth {
            Request.Builder()
                .url(
                    "$base/subject/caption?format=${format.encoded()}&id=${streamId.encoded()}" +
                        "&subjectId=${subjectId.encoded()}&detailPath=${detailPath.encoded()}&host=$host",
                )
                .headers(metadataHeaders(withAuth = true))
                .get()
                .build()
        }
        return MovieBoxProtocol.parseCaptions(body)
    }

    /**
     * Fetches a signed subtitle file and returns WebVTT.
     *
     * The signed `cacdn.hakunaymatata.com` URL answers `text/html`/`application/x-subrip`; the body
     * is ordinary SRT, so it is converted locally for Media3.
     */
    suspend fun fetchSubtitleVtt(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            if (!it.isSuccessful) throw MovieBoxException(it.code, "moviebox subtitle HTTP ${it.code}")
            return MovieBoxProtocol.srtToVtt(it.body?.string().orEmpty())
        }
    }

    // ------------------------------------------------------------------ internals

    private fun metadataHeaders(withAuth: Boolean): okhttp3.Headers = okhttp3.Headers.Builder()
        .add("User-Agent", userAgent)
        .add("Referer", siteReferer)
        .add("Origin", origin)
        .add("X-Client-Info", """{"timezone":"Asia/Dhaka"}""")
        .add("X-Request-Lang", "en")
        .add("Accept", "application/json")
        .add("Content-Type", "application/json")
        .apply { if (withAuth) bearer?.let { add("Authorization", "Bearer $it") } }
        .build()

    /**
     * Runs [build] with the guest JWT, harvesting it first when missing and once more on 401/403
     * (a 90-day JWT can still be revoked server-side).
     */
    private suspend fun requestWithAuth(build: () -> Request): String {
        ensureToken()
        var response = execute(build())
        if (response.code == 401 || response.code == 403) {
            log("moviebox: HTTP ${response.code} -> re-harvest guest token")
            response.close()
            bearer = null
            ensureToken()
            response = execute(build())
        }
        return response.use {
            if (!it.isSuccessful) throw MovieBoxException(it.code, "moviebox HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
    }

    private suspend fun ensureToken() {
        if (bearer != null) return
        val request = Request.Builder()
            .url("$base/home?host=$host")
            .headers(metadataHeaders(withAuth = false))
            .get()
            .build()
        val response = execute(request)
        response.use {
            val header = it.header("x-user")
            val cookieToken = it.headers("Set-Cookie")
                .firstNotNullOfOrNull { cookie -> TOKEN_COOKIE.find(cookie)?.groupValues?.get(1) }
            val bodyText = if (header == null && cookieToken == null) it.body?.string().orEmpty() else ""
            val token = MovieBoxProtocol.parseBearer(header)
                ?: cookieToken?.takeIf { value -> value.startsWith("eyJ") && value.count { c -> c == '.' } >= 2 }
                ?: MovieBoxProtocol.parseBearer(bodyText)
                ?: throw MovieBoxException(it.code, "moviebox: no guest token in /home (HTTP ${it.code})")
            bearer = token
            log("moviebox: guest token harvested (${token.length} chars)")
        }
    }

    private suspend fun execute(request: Request): Response =
        client.newCall(request).awaitResponse()

    private fun String.encoded(): String = java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20")

    companion object {
        /** Desktop Chrome UA the BFF expects on metadata, play and media requests. */
        const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/148.0.0.0 Safari/537.36"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val TOKEN_COOKIE = Regex("""(?:^|[;\s])token=([^;]+)""")
    }
}

/**
 * Cancellation-aware OkHttp bridge for [MovieBoxClient]: a probe that times out in
 * `MovieLinkStreamRepository` must not leave a blocking call holding the server menu.
 */
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    response.close()
                    return
                }
                continuation.resume(response)
            }

            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        },
    )
    continuation.invokeOnCancellation { runCatching { cancel() } }
}
