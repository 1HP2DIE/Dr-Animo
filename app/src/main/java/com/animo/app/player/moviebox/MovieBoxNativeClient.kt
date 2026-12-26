package com.animo.app.player.moviebox

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The part of the native mobile BFF the MovieBox source falls back to. */
interface MovieBoxNativeApi {
    suspend fun playInfoV2(subjectId: String, season: Int, episode: Int): MovieBoxNativePlay

    /** Progressive MP4 mirrors for one episode (`resource/v2`); empty when none has a link. */
    suspend fun resourceV2(subjectId: String, season: Int, episode: Int): List<MovieBoxNativeResource>
}

/**
 * Client for the MovieBox **native Android BFF** (`api6.aoneroom.com/wefeed-mobile-bff`).
 *
 * The H5 BFF (`[MovieBoxClient]`) started answering a 23 s placeholder clip for the real movie or
 * episode. The native endpoints still return the episode: `play-info/v2` yields a DASH (or HLS)
 * manifest whose directory is base64 `urlprefix=…` inside `signCookie`, and that cookie is the
 * key the CDN demands on the manifest AND every segment.
 *
 * Every call is signed (see [MovieBoxNativeProtocol]) and carries `X-Client-Info` (with a 32-hex
 * `device_id`) — the server uses that header to decide whether to return the real stream or the
 * placeholder. `POST /user-api/visitor-login` gives a guest bearer; it is cached per process and
 * refreshed once on 401/403. `play-info/v2` was measured to answer without the bearer, so a failed
 * visitor-login is logged and the call goes out anyway (it is not fatal).
 *
 * Pure JVM: OkHttp + kotlinx.serialization + javax.crypto. Hosts, [secret] and [deviceId] are
 * constructor arguments so the client is unit-testable against an interceptor.
 *
 * @param client shared OkHttp client.
 * @param baseUrl API origin, default [MovieBoxNativeProtocol.BASE_URL].
 * @param secret gateway signing key, default [MovieBoxNativeProtocol.DEFAULT_SECRET].
 * @param apiPrefix path prefix, default `/wefeed-mobile-bff`.
 * @param hostParam `host=` query value for metadata calls (e.g. `moviebox.ph`).
 * @param userAgent native identity UA; also the UA for native streams.
 * @param deviceId 32-hex device id sent inside `X-Client-Info` (a fresh one per process by default).
 * @param now wall clock for the signature timestamp (injectable for tests).
 * @param log one-line trace sink (no-op by default).
 */
class MovieBoxNativeClient(
    private val client: OkHttpClient,
    baseUrl: String = MovieBoxNativeProtocol.BASE_URL,
    private val secret: String = MovieBoxNativeProtocol.DEFAULT_SECRET,
    private val apiPrefix: String = MovieBoxNativeProtocol.MOBILE_PREFIX,
    private val hostParam: String = DEFAULT_HOST_PARAM,
    private val userAgent: String = MovieBoxNativeProtocol.USER_AGENT,
    private val deviceId: String = MovieBoxNativeProtocol.newDeviceId(),
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
) : MovieBoxNativeApi {

    private val origin: String = baseUrl.trim().trimEnd('/')
    private val prefix: String = apiPrefix.trim().let { if (it.startsWith("/")) it else "/$it" }.trimEnd('/')
    private val clientInfo: String = MovieBoxNativeProtocol.clientInfo(deviceId)

    @Volatile
    private var bearer: String? = null

    @Volatile
    private var loginAttempted: Boolean = false

    // ------------------------------------------------------------------ public API

    suspend fun search(keyword: String, page: Int = 1, pageSize: Int = 20): List<MovieBoxNativeItem> {
        val payload = buildJsonObject {
            put("keyword", JsonPrimitive(keyword))
            put("type", JsonPrimitive(0))
            put("page", JsonPrimitive(page))
            put("pageSize", JsonPrimitive(pageSize))
        }.toString()
        val body = requestSigned("POST", "/subject-api/search", emptyList(), payload)
        return MovieBoxNativeProtocol.parseSearch(body)
    }

    suspend fun subject(subjectId: String): MovieBoxNativeSubject? {
        val body = requestSigned(
            "GET",
            "/subject-api/get",
            listOf("subjectId" to subjectId, "host" to hostParam),
            null,
        )
        return MovieBoxNativeProtocol.parseSubject(body)
    }

    override suspend fun playInfoV2(
        subjectId: String,
        season: Int,
        episode: Int,
    ): MovieBoxNativePlay {
        val body = requestSigned(
            "GET",
            "/subject-api/play-info/v2",
            listOf(
                "subjectId" to subjectId,
                "se" to season.toString(),
                "ep" to episode.toString(),
            ),
            null,
        )
        return MovieBoxNativeProtocol.parsePlayInfoV2(body)
    }

    override suspend fun resourceV2(
        subjectId: String,
        season: Int,
        episode: Int,
    ): List<MovieBoxNativeResource> {
        val body = requestSigned(
            "GET",
            "/subject-api/resource/v2",
            listOf(
                "subjectId" to subjectId,
                "page" to "1",
                "perPage" to "20",
                "se" to season.toString(),
                "epFrom" to episode.toString(),
                "epTo" to episode.toString(),
            ),
            null,
        )
        return MovieBoxNativeProtocol.parseResourceV2(body)
    }

    // ------------------------------------------------------------------ auth

    /** Visitor-login once per process; failures are logged and not fatal (play-info works anyway). */
    suspend fun ensureToken() {
        if (bearer != null || loginAttempted) return
        login()
    }

    private suspend fun login() {
        val payload = "{}"
        val pathAndQuery = prefix + "/user-api/visitor-login"
        val response = execute(signedRequest("POST", pathAndQuery, payload, includeAuth = false))
        response.use {
            val text = it.body?.string().orEmpty()
            val token = MovieBoxNativeProtocol.parseLoginToken(text)
            if (token != null) {
                bearer = token
                log("moviebox native: visitor token acquired (${token.length} chars)")
            } else {
                log("moviebox native: visitor-login answered HTTP ${it.code}")
            }
        }
        loginAttempted = true
    }

    // ------------------------------------------------------------------ plumbing

    private suspend fun requestSigned(
        method: String,
        path: String,
        query: List<Pair<String, String>>,
        body: String?,
    ): String {
        val pathAndQuery = MovieBoxNativeProtocol.pathAndQuery(prefix + path, query)
        ensureToken()
        var response = execute(signedRequest(method, pathAndQuery, body, includeAuth = true))
        if (response.code == 401 || response.code == 403) {
            log("moviebox native: HTTP ${response.code} -> visitor-login again")
            response.close()
            bearer = null
            loginAttempted = false
            ensureToken()
            response = execute(signedRequest(method, pathAndQuery, body, includeAuth = true))
        }
        return response.use {
            val text = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw MovieBoxException(it.code, "moviebox native HTTP ${it.code}")
            val code = MovieBoxNativeProtocol.errorCode(text)
            if (code != null && code != 0) {
                throw MovieBoxException(code, MovieBoxNativeProtocol.errorMessage(text).orEmpty())
            }
            text
        }
    }

    private fun signedRequest(
        method: String,
        pathAndQuery: String,
        body: String?,
        includeAuth: Boolean,
    ): Request {
        val timestampMs = now().toString()
        val builder = Request.Builder()
            .url(origin + pathAndQuery)
            .headers(headers(method, pathAndQuery, body, timestampMs, includeAuth))
        if (body != null) {
            builder.method(method.uppercase(), body.toRequestBody(MovieBoxNativeProtocol.CONTENT_TYPE.toMediaType()))
        } else {
            builder.method(method.uppercase(), null)
        }
        return builder.build()
    }

    private fun headers(
        method: String,
        pathAndQuery: String,
        body: String?,
        timestampMs: String,
        includeAuth: Boolean,
    ): Headers = Headers.Builder()
        .add("User-Agent", userAgent)
        .add("Accept", MovieBoxNativeProtocol.ACCEPT)
        .add("Content-Type", MovieBoxNativeProtocol.CONTENT_TYPE)
        .add("X-M-Version", MovieBoxNativeProtocol.MOVIE_VERSION)
        .add("X-Request-Lang", "en")
        .add("Referer", "$origin/")
        .add("X-Play-Mode", "2")
        .add("X-Client-Info", clientInfo)
        .add("X-Client-Token", MovieBoxNativeProtocol.clientToken(timestampMs))
        .add("x-tr-signature", MovieBoxNativeProtocol.signatureHeader(secret, method, pathAndQuery, body, timestampMs))
        .apply { if (includeAuth) bearer?.let { add("Authorization", "Bearer $it") } }
        .build()

    private suspend fun execute(request: Request) = client.newCall(request).awaitResponse()

    private companion object {
        const val DEFAULT_HOST_PARAM = "moviebox.ph"
    }
}
