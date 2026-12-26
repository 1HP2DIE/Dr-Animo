package com.animo.app.player.vidly

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.domain.repo.wantsDub
import com.animo.app.player.ResolveException
import com.animo.app.player.fallback.FallbackLanguages
import com.animo.app.player.fallback.FallbackMatch
import com.animo.app.player.fallback.awaitResponse
import com.animo.app.provider.ProviderKey
import com.animo.app.provider.ProviderVault
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 11: Vidly (`vidly.pro`) — TMDB-keyed movies/TV and AniList-keyed anime.
 *
 * ## Chain
 * ```
 * GET {vidly_host}/{movie|tv|anime}/…?theme=aurora&preview=1   → HTML with a per-render token
 * GET {vidly_host}/api/sources?kind=…&provider=…&t=<token>&…   → text/plain "v1.<base64url>"
 * decrypt (VidlyProtocol)                                       → {provider, servers[], streams[]}
 * ```
 * The player page is fetched once per title/episode to mint the token; the stream API answers a
 * custom-encrypted JSON envelope that [VidlyProtocol] decrypts offline. No API key, no login, no
 * cookie. `provider=` empty picks the default server (`orbit` for movie/TV, `orbit-sub` for anime);
 * the other servers are tried only when the default returns no streams.
 *
 * ## Playback headers
 * The default `orbit` HLS host requires `Referer: {origin}/` and `Origin: {origin}` on the master,
 * every variant and every segment — [PlayableStream.referer] carries the origin so Media3 derives
 * both. Streams flagged `noReferrer` (the `prism` signed MP4 server) answer 429 when a Referer is
 * sent, so their [PlayableStream.referer] is blank and Media3 sends no Referer/Origin at all.
 *
 * ## Failure contract
 * `languages` returns an empty list on any failure; `resolve` maps every error onto
 * [ResolveException] (404/410 NotFound, 403 Blocked, IOException Network, else Parse) so the
 * caller's fallback order moves on. Plain JVM (`okhttp3`, coroutines, no `android.*`); host and
 * origin come from [ProviderVault].
 */
class VidlySource(
    private val client: OkHttpClient,
    private val tmdbLookup: suspend (SourceRequest) -> TmdbRef? = { null },
    private val host: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIDLY_HOST)?.trim().orEmpty()
    },
    private val origin: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIDLY_ORIGIN)?.trim()?.ifBlank { null } ?: DEFAULT_ORIGIN
    },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.VIDLY

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Identity(
        val kind: String,
        val id: String,
        val season: Int?,
        val episode: Int?,
    ) {
        val pagePath: String
            get() = when (kind) {
                "tv" -> "/tv/$id/${season ?: 1}/${episode ?: 1}"
                "anime" -> "/anime/$id/${episode ?: 1}"
                else -> "/movie/$id"
            }

        val key: String get() = "$kind|$id|${season ?: ""}|${episode ?: ""}"
    }

    private val tokenCache = ConcurrentHashMap<String, Cached<String>>()
    private val sourcesCache = ConcurrentHashMap<String, Cached<VidlyProtocol.Sources>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val identity = identityOf(request) ?: return@withContext emptyList()
            if (identity.kind == "anime") {
                val sub = loadSources(identity, provider = "orbit-sub")
                val dub = loadSources(identity, provider = "orbit-dub")
                buildList {
                    if (sub.streams.isNotEmpty()) {
                        add(
                            ServerLanguage(
                                id = "sub",
                                label = "Original (SUB)",
                                audio = AudioTrack.SUB,
                                languageCode = "ja",
                            ),
                        )
                    }
                    if (dub.streams.isNotEmpty()) {
                        add(
                            ServerLanguage(
                                id = "dub",
                                label = "English (DUB)",
                                audio = AudioTrack.DUB,
                                languageCode = "en",
                            ),
                        )
                    }
                }
            } else {
                val sources = loadSources(identity, provider = "")
                VidlyProtocol.languages(sources.streams, anime = false)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidly languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            Result.success(resolveInternal(request, audio, languageId))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(mapError(error))
        }
    }

    private suspend fun resolveInternal(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): PlayableStream {
        val identity = identityOf(request)
            ?: throw ResolveException.NotFound("no Vidly title identity for this episode")

        val providers = providerOrder(identity, languageId, audio)
        var lastError: Throwable? = null
        for (provider in providers) {
            val sources = try {
                loadSources(identity, provider)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log("vidly $provider failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                lastError = error
                continue
            }
            val stream = VidlyProtocol.pickStream(sources.streams, languageId)
            if (stream == null) {
                log("vidly $provider returned no stream")
                lastError = ResolveException.NotFound("Vidly $provider returned no stream")
                continue
            }
            log(
                "vidly resolved ${sources.provider.id} ${stream.container} " +
                    "${stream.quality.orEmpty()} ${stream.url.take(48)}",
            )
            return PlayableStream(
                masterUrl = stream.url,
                // `noReferrer` streams (prism) answer 429 when a Referer is sent; blank means
                // Media3 sends neither Referer nor Origin.
                referer = if (stream.noReferrer) "" else referer(),
                userAgent = userAgent,
                audio = audioOf(stream.language, languageId, audio),
                container = stream.container,
                subtitles = VidlyProtocol.subtitles(stream),
            )
        }
        throw lastError ?: ResolveException.NotFound("no Vidly server answered")
    }

    // ------------------------------------------------------------------ identity

    private suspend fun identityOf(request: SourceRequest): Identity? {
        val ref = request.tmdbId?.let { id ->
            TmdbRef(id = id, isSeries = request.isSeries ?: false, imdbId = request.imdbId)
        } ?: tmdbLookup(request)
        if (ref != null) {
            val season = if (ref.isSeries) seasonOf(request) else null
            val episode = if (ref.isSeries) episodeOf(request) else null
            return Identity(
                kind = if (ref.isSeries) "tv" else "movie",
                id = ref.id.toString(),
                season = season,
                episode = episode,
            )
        }
        val anilist = request.anilistId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Identity(kind = "anime", id = anilist, season = null, episode = episodeOf(request))
    }

    private fun providerOrder(identity: Identity, languageId: String?, audio: AudioTrack): List<String> =
        if (identity.kind == "anime") {
            val dub = wantsDub(languageId, audio) == true
            if (dub) listOf("orbit-dub", "orbit-sub") else listOf("orbit-sub", "orbit-dub")
        } else {
            // Empty provider = the default `orbit` server; `prism` is the signed-MP4 fallback.
            listOf("", "prism")
        }

    private fun seasonOf(request: SourceRequest): Int =
        (FallbackMatch.seasonFromTitle(request.episode.title) ?: 1).coerceAtLeast(1)

    private fun episodeOf(request: SourceRequest): Int =
        (FallbackMatch.episodeFromTitle(request.episode.title) ?: request.episode.number).coerceAtLeast(1)

    private fun audioOf(streamLanguage: String?, languageId: String?, requested: AudioTrack): AudioTrack {
        val code = FallbackLanguages.normalize(streamLanguage)
            ?: FallbackLanguages.normalize(languageId)?.takeUnless { it == "sub" || it == "dub" }
        if (code != null) return FallbackLanguages.audioFor(code)
        return when (languageId?.trim()?.lowercase(Locale.ROOT)) {
            "sub" -> AudioTrack.SUB
            "dub" -> AudioTrack.DUB
            else -> requested
        }
    }

    // ------------------------------------------------------------------ HTTP

    private suspend fun loadSources(identity: Identity, provider: String): VidlyProtocol.Sources {
        val cacheKey = "${identity.key}|$provider"
        sourcesCache[cacheKey]?.takeIf { now() - it.atMs < TTL_MS }?.let { return it.value }

        val token = tokenFor(identity)
        val base = base()
        val url = buildString {
            append(base).append("/api/sources?kind=").append(identity.kind)
            append("&provider=").append(provider)
            append("&t=").append(token)
            when (identity.kind) {
                "tv" -> append("&tmdb=").append(identity.id)
                    .append("&s=").append(identity.season ?: 1)
                    .append("&e=").append(identity.episode ?: 1)
                "anime" -> append("&anilist=").append(identity.id)
                    .append("&e=").append(identity.episode ?: 1)
                else -> append("&tmdb=").append(identity.id)
            }
        }
        val body = fetch(url, accept = "*/*", document = false)
        val sources = VidlyProtocol.parseEncryptedSources(body)
            ?: throw ResolveException.Parse("Vidly response is not a v1 payload")
        putCached(sourcesCache, cacheKey, sources)
        return sources
    }

    private suspend fun tokenFor(identity: Identity): String {
        val path = identity.pagePath
        tokenCache[path]?.takeIf { now() - it.atMs < TOKEN_TTL_MS }?.let { return it.value }
        val html = fetch("${base()}$path?theme=aurora&preview=1", accept = "text/html", document = true)
        val token = VidlyProtocol.extractToken(html)
            ?: throw ResolveException.Parse("Vidly page carried no token")
        putCached(tokenCache, path, token)
        return token
    }

    private suspend fun fetch(url: String, accept: String, document: Boolean): String {
        // The shared client fills missing browser headers with a top-level navigation fingerprint
        // (`sec-fetch-mode: navigate`, `sec-fetch-site: none`). Vidly's API answers 404 to those on
        // its JSON endpoint, so the fetch metadata is pinned here: a document load for the player
        // page, a same-origin CORS fetch for `/api/sources`.
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", accept)
            .apply {
                if (document) {
                    header("sec-fetch-site", "none")
                    header("sec-fetch-mode", "navigate")
                    header("sec-fetch-dest", "document")
                } else {
                    header("sec-fetch-site", "same-origin")
                    header("sec-fetch-mode", "cors")
                    header("sec-fetch-dest", "empty")
                }
            }
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            when {
                it.isSuccessful -> return it.body?.string().orEmpty()
                it.code == 404 || it.code == 410 -> throw ResolveException.NotFound("Vidly HTTP ${it.code}")
                it.code == 403 -> throw ResolveException.Blocked("Vidly HTTP 403")
                else -> throw IOException("Vidly HTTP ${it.code}")
            }
        }
    }

    private fun base(): String =
        host().trim().trimEnd('/').takeIf { it.startsWith("http") }
            ?: throw ResolveException.NotFound("Vidly is not configured")

    private fun referer(): String {
        val value = origin().trim().ifEmpty { DEFAULT_ORIGIN }
        return if (value.endsWith("/")) value else "$value/"
    }

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private fun <T> putCached(map: ConcurrentHashMap<String, Cached<T>>, key: String, value: T) {
        if (map.size >= MAX_CACHE && !map.containsKey(key)) {
            map.entries.sortedBy { it.value.atMs }
                .take(map.size / 3 + 1)
                .forEach { map.remove(it.key) }
        }
        map[key] = Cached(now(), value)
    }

    companion object {
        const val DEFAULT_ORIGIN = "https://vidly.pro/"

        private const val TTL_MS = 10 * 60 * 1000L
        private const val TOKEN_TTL_MS = 5 * 60 * 1000L
        private const val MAX_CACHE = 64
    }
}
