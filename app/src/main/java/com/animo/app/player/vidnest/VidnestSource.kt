package com.animo.app.player.vidnest

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 10: VidNest encrypted stream API (TMDB movie/TV, AniList anime servers).
 *
 * ## Chain
 * ```
 * GET {vidnest_api}{prefix}/movie/{tmdb}?_n=<nonce>              → stream list (enc-v2 JSON)
 * GET {vidnest_api}{prefix}/tv/{tmdb}/{season}/{episode}?_n=<nonce> → stream list (enc-v2 JSON)
 * ```
 * Each server prefix (`/allmovies`, `/vidzee`, `/yflix`, `/ophim`, `/flixhq`, …) wraps a different
 * upstream scraper with its own payload shape; [VidnestProtocol] reads them all into one stream
 * list. Requests carry a random base64url nonce and responses are AES-256-GCM envelopes keyed by
 * `SHA-256(nonce + "|" + staticKey)`. The static key may rotate, so both host and key live in the
 * vault slots `vidnest_api` and `vidnest_key`.
 *
 * Resolution walks the configured prefixes in order and returns the first server that has a stream
 * matching the requested language/audio. Plain JVM (`okhttp3`, coroutines, no `android.*`).
 */
class VidnestSource(
    private val client: OkHttpClient,
    private val tmdbLookup: suspend (SourceRequest) -> com.animo.app.domain.model.TmdbRef? = { null },
    private val api: () -> String = { ProviderVault.optionalUrl(ProviderKey.VIDNEST_API)?.trim().orEmpty() },
    private val key: () -> String = { ProviderVault.optionalUrl(ProviderKey.VIDNEST_KEY)?.trim().orEmpty() },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.VIDNEST

    private class Cached(val atMs: Long, val languages: List<ServerLanguage>)

    private val cache = ConcurrentHashMap<String, Cached>()

    private suspend fun refOf(request: SourceRequest): com.animo.app.domain.model.TmdbRef? =
        request.tmdbId?.let { id ->
            com.animo.app.domain.model.TmdbRef(
                id = id,
                isSeries = request.isSeries ?: false,
                imdbId = request.imdbId,
            )
        } ?: tmdbLookup(request)

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val ref = refOf(request)
            if (ref == null) {
                return@withContext animeLanguages(request)
            }
            val season = seasonOf(request)
            val episode = episodeOf(request)
            val cacheKey = "${ref.id}|${ref.isSeries}|$season|$episode"
            cache[cacheKey]?.takeIf { now() - it.atMs < TTL_MS }?.let { return@withContext it.languages }

            val perServer = coroutineScope {
                VidnestProtocol.SERVER_PREFIXES.map { prefix ->
                    async {
                        val path = VidnestProtocol.pathFor(prefix, ref.id, ref.isSeries, season, episode)
                        probeStreams(prefix, path)
                    }
                }.awaitAll()
            }
            val languages = VidnestProtocol.languages(perServer.flatten())
            if (languages.isNotEmpty()) {
                if (cache.size >= MAX_CACHE && !cache.containsKey(cacheKey)) {
                    cache.entries.sortedBy { it.value.atMs }.take(cache.size / 3 + 1)
                        .forEach { cache.remove(it.key) }
                }
                cache[cacheKey] = Cached(now(), languages)
            }
            languages
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidnest languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            val ref = refOf(request)
            val stream = if (ref != null) {
                resolveTmdb(ref, request, audio, languageId)
            } else {
                val anilist = request.anilistId?.trim()?.takeIf { it.isNotEmpty() }
                    ?: throw ResolveException.NotFound("no VidNest title identity for this episode")
                resolveAnime(anilist, request, audio, languageId)
            }
            log("vidnest resolved ${stream.container} ${stream.masterUrl.take(48)}")
            Result.success(stream)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(mapError(error))
        }
    }

    private suspend fun resolveTmdb(
        ref: com.animo.app.domain.model.TmdbRef,
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): PlayableStream {
        val season = seasonOf(request)
        val episode = episodeOf(request)
        var failure: Throwable? = null
        var sawAny = false
        for (prefix in VidnestProtocol.SERVER_PREFIXES) {
            val path = VidnestProtocol.pathFor(prefix, ref.id, ref.isSeries, season, episode)
            val streams = try {
                VidnestProtocol.parseStreams(fetchJson(path))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (failure == null || failure is ResolveException.NotFound) failure = error
                log("vidnest $prefix failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                continue
            }
            if (streams.isEmpty()) continue
            sawAny = true
            val pick = VidnestProtocol.pick(streams, languageId, audio)
            if (pick == null) {
                log("vidnest $prefix has no stream for language=${languageId.orEmpty()} audio=$audio")
                continue
            }
            return PlayableStream(
                masterUrl = pick.url,
                referer = pick.referer ?: DEFAULT_REFERER,
                userAgent = pick.userAgent ?: userAgent,
                audio = pick.audio,
                container = pick.container,
                subtitles = pick.subtitles,
            )
        }
        throw when {
            sawAny -> ResolveException.NotFound("no playable VidNest stream for this episode")
            failure != null -> failure!!
            else -> ResolveException.NotFound("no VidNest server answered")
        }
    }

    private suspend fun resolveAnime(
        anilistId: String,
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): PlayableStream {
        val episode = episodeOf(request)
        val variant = animeVariant(languageId, audio)
        val path = VidnestProtocol.animePath("/hianime", anilistId, episode, variant)
        val payload = VidnestProtocol.parseAnime(fetchJson(path))
            ?: throw ResolveException.NotFound("no VidNest anime sources for this episode")
        val chosen = payload.sources.firstOrNull { stream ->
            val type = stream.type.lowercase(Locale.ROOT)
            type.contains("hls") || stream.url.substringBefore('?').lowercase(Locale.ROOT).endsWith(".m3u8")
        } ?: payload.sources.firstOrNull()
            ?: throw ResolveException.NotFound("no playable VidNest anime source for this episode")
        val type = chosen.type.lowercase(Locale.ROOT)
        val container = if (type.contains("mp4") || type.contains("mkv") || type.contains("webm")) {
            StreamContainer.PROGRESSIVE
        } else {
            StreamContainer.HLS
        }
        val subtitles = payload.tracks.mapNotNull { track ->
            val url = track.url.trim().takeIf { it.startsWith("http", ignoreCase = true) }
                ?: return@mapNotNull null
            val code = FallbackLanguages.normalize(track.language)
                ?: FallbackLanguages.normalize(track.label)
            StreamSubtitle(
                url = VidnestProtocol.proxyAnimeTrack(url),
                label = track.label.trim().ifEmpty { FallbackLanguages.label(code, null) },
                language = code,
                isDefault = false,
                forced = false,
            )
        }.distinctBy { it.url }
        return PlayableStream(
            masterUrl = VidnestProtocol.proxyAnimeSource(chosen.url, userAgent),
            referer = VidnestProtocol.animeReferer(),
            userAgent = userAgent,
            audio = FallbackLanguages.audioFor(if (variant == "sub") "ja" else "en"),
            container = container,
            subtitles = subtitles,
        )
    }

    private suspend fun animeLanguages(request: SourceRequest): List<ServerLanguage> {
        val anilist = request.anilistId?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val episode = episodeOf(request)
        val variants = listOf("sub" to "ja", "dub" to "en", "hindi" to "hi")
        val present = coroutineScope {
            variants.map { (variant, rawCode) ->
                async {
                    val path = VidnestProtocol.animePath("/hianime", anilist, episode, variant)
                    val ok = try {
                        val payload = VidnestProtocol.parseAnime(fetchJson(path, PROBE_TIMEOUT_MS))
                        payload != null && payload.sources.isNotEmpty()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        log("vidnest anime $variant failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                        false
                    }
                    if (ok) FallbackLanguages.serverLanguage(id = variant, rawCode = rawCode, name = null) else null
                }
            }.awaitAll()
        }
        return present.filterNotNull()
    }

    private suspend fun probeStreams(prefix: String, path: String): List<VidnestProtocol.Stream> =
        try {
            VidnestProtocol.parseStreams(fetchJson(path, PROBE_TIMEOUT_MS))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidnest probe $prefix failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }

    private suspend fun fetchJson(path: String, timeoutMs: Long? = null): JsonObject {
        val base = api().trim().trimEnd('/')
        if (!base.startsWith("http://", ignoreCase = true) && !base.startsWith("https://", ignoreCase = true)) {
            throw ResolveException.Parse("VidNest API host missing")
        }
        val nonce = VidnestProtocol.nonce()
        val url = if (path.contains('?')) "$base$path&_n=$nonce" else "$base$path?_n=$nonce"
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("x-encrypted", "v2")
            .get()
            .build()
        val callClient = if (timeoutMs != null) {
            client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        } else {
            client
        }
        val raw = callClient.newCall(request).awaitResponse().use { response ->
            when {
                response.isSuccessful -> response.body?.string().orEmpty()
                response.code == 404 || response.code == 410 ->
                    throw ResolveException.NotFound("VidNest HTTP ${response.code}")
                response.code == 403 -> throw ResolveException.Blocked("VidNest HTTP 403")
                else -> throw IOException("VidNest HTTP ${response.code}")
            }
        }
        val decrypted = VidnestProtocol.decryptBody(raw, nonce, key().trim())
        return runCatching {
            JSON.parseToJsonElement(decrypted) as? JsonObject
        }.getOrNull() ?: throw ResolveException.Parse("VidNest response is not JSON")
    }

    private fun seasonOf(request: SourceRequest): Int =
        FallbackMatch.seasonFromTitle(request.episode.title) ?: 1

    private fun episodeOf(request: SourceRequest): Int =
        FallbackMatch.episodeFromTitle(request.episode.title) ?: request.episode.number.coerceAtLeast(1)

    private fun animeVariant(languageId: String?, audio: AudioTrack): String {
        val raw = languageId?.trim()?.lowercase(Locale.ROOT)
        if (raw == "hi" || raw == "hindi") return "hindi"
        return if (wantsDub(languageId, audio) == true) "dub" else "sub"
    }

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private companion object {
        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
        private const val TTL_MS = 10 * 60 * 1000L
        private const val MAX_CACHE = 64
        private const val PROBE_TIMEOUT_MS = 6_000L
        private const val DEFAULT_REFERER = "https://promox.vidnest.fun/"
    }
}
