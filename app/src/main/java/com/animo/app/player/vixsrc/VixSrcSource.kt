package com.animo.app.player.vixsrc

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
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
 * Server 12: VixSrc (TMDB-keyed movies and series, HLS).
 *
 * ## Chain
 * ```
 * GET {vixsrc_host}/api/{movie|tv}/…              → {"src":"/embed/<id>?token=…"}
 * GET {vixsrc_host}{src}                          → HTML window.streams + masterPlaylist
 * GET <stream url>?<masterPlaylist.params>        → HLS master (audio/subtitle groups)
 * ```
 * The API keys on TMDB id only: a film is `/api/movie/{tmdb}` and a series is
 * `/api/tv/{tmdb}/{season}/{episode}`. A Cinemeta row carries the ids directly; other rows go
 * through [tmdbLookup]. TV season/episode come from the catalogue title hint (`S2 · Ep 5`) with
 * season 1 / the catalogue number as fallbacks, the same rule the other TMDB-keyed sources use.
 *
 * The embed page is fetched with the API host as `Referer` and the playlist with the same origin;
 * [PlayableStream.referer] carries that origin so Media3 derives `Referer`/`Origin` for the master
 * and every rendition. The HLS master's `#EXT-X-MEDIA:TYPE=AUDIO` renditions become the server's
 * language list, and a requested language is passed to Media3 as
 * [PlayableStream.preferredAudioLanguage] (the playlist's raw `eng`/`ita` tag).
 *
 * ## Failure contract
 * `languages` returns an empty list on any failure; `resolve` maps every error onto
 * [ResolveException] (404/410 NotFound, 403 Blocked, IOException Network, else Parse) so the
 * caller's fallback order moves on. Plain JVM (`okhttp3`, coroutines, no `android.*`); host comes
 * from [ProviderVault].
 */
class VixSrcSource(
    private val client: OkHttpClient,
    private val tmdbLookup: suspend (SourceRequest) -> TmdbRef? = { null },
    private val host: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIXSRC_HOST)?.trim().orEmpty()
    },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.currentTimeMillis() },
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.VIXSRC

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Resolved(
        val playlistUrl: String,
        val audio: List<VixSrcProtocol.AudioLanguage>,
    )

    private val cache = ConcurrentHashMap<String, Cached<Resolved>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val resolved = load(request)
            VixSrcProtocol.languages(resolved.audio).ifEmpty { listOf(AUTO_LANGUAGE) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vixsrc languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            val resolved = load(request)
            val track = VixSrcProtocol.matchAudio(resolved.audio, languageId)
            val preferred = track?.let { it.language ?: it.name }
            Result.success(
                PlayableStream(
                    masterUrl = resolved.playlistUrl,
                    referer = referer(),
                    userAgent = userAgent,
                    audio = if (track != null) {
                        FallbackLanguages.audioFor(
                            FallbackLanguages.normalize(track.language)
                                ?: FallbackLanguages.normalize(track.name),
                        )
                    } else {
                        requestedAudio(languageId, audio)
                    },
                    container = StreamContainer.HLS,
                    preferredAudioLanguage = preferred,
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(mapError(error))
        }
    }

    // ------------------------------------------------------------------ chain

    private suspend fun load(request: SourceRequest): Resolved {
        val ref = request.tmdbId?.let { id ->
            TmdbRef(id = id, isSeries = request.isSeries ?: false, imdbId = request.imdbId)
        } ?: tmdbLookup(request)
            ?: throw ResolveException.NotFound("no TMDB id for VixSrc")
        val season = if (ref.isSeries) seasonOf(request) else null
        val episode = if (ref.isSeries) episodeOf(request) else null
        val key = "${ref.id}|${ref.isSeries}|${season ?: 0}|${episode ?: 0}"
        cache[key]?.takeIf { now() - it.atMs < TTL_MS }?.let { return it.value }

        val base = base()
        val apiPath = if (ref.isSeries) {
            "/api/tv/${ref.id}/$season/$episode"
        } else {
            "/api/movie/${ref.id}"
        }
        val apiBody = fetch(base + apiPath, accept = "application/json")
        val src = VixSrcProtocol.parseSrc(apiBody)
            ?: throw ResolveException.Parse("VixSrc API returned no src")

        val embedUrl = VixSrcProtocol.absoluteUrl(base, src)
        val html = fetch(embedUrl, accept = "text/html", referer = "$base/")
        val embed = VixSrcProtocol.parseEmbed(html)
            ?: throw ResolveException.Parse("VixSrc embed page did not parse")

        val candidates = VixSrcProtocol.playlistCandidates(base, src, embed)
        if (candidates.isEmpty()) throw ResolveException.Parse("VixSrc embed page carried no playlist")
        var lastError: Throwable? = null
        for (candidate in candidates) {
            try {
                val playlist = fetch(candidate, accept = "*/*", referer = "$base/")
                if (!playlist.trimStart().startsWith("#EXTM3U")) {
                    lastError = ResolveException.Parse("VixSrc playlist is not HLS")
                    continue
                }
                val resolved = Resolved(
                    playlistUrl = candidate,
                    audio = VixSrcProtocol.parseAudio(playlist),
                )
                putCached(cache, key, resolved)
                log("vixsrc resolved ${resolved.playlistUrl.take(64)}")
                return resolved
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log("vixsrc playlist failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                lastError = error
            }
        }
        throw lastError ?: ResolveException.NotFound("no VixSrc playlist answered")
    }

    private fun seasonOf(request: SourceRequest): Int =
        (FallbackMatch.seasonFromTitle(request.episode.title) ?: 1).coerceAtLeast(1)

    private fun episodeOf(request: SourceRequest): Int =
        (FallbackMatch.episodeFromTitle(request.episode.title) ?: request.episode.number).coerceAtLeast(1)

    private fun requestedAudio(languageId: String?, requested: AudioTrack): AudioTrack =
        when (languageId?.trim()?.lowercase(Locale.ROOT)) {
            "sub", "ja" -> AudioTrack.SUB
            "dub", "en" -> AudioTrack.DUB
            else -> requested
        }

    // ------------------------------------------------------------------ HTTP

    private suspend fun fetch(url: String, accept: String, referer: String? = null): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", accept)
        if (referer != null) builder.header("Referer", referer)
        val response = client.newCall(builder.get().build()).awaitResponse()
        response.use {
            when {
                it.isSuccessful -> return it.body?.string().orEmpty()
                it.code == 404 || it.code == 410 -> throw ResolveException.NotFound("VixSrc HTTP ${it.code}")
                it.code == 403 -> throw ResolveException.Blocked("VixSrc HTTP 403")
                else -> throw IOException("VixSrc HTTP ${it.code}")
            }
        }
    }

    private fun base(): String =
        host().trim().trimEnd('/').takeIf { it.startsWith("http") }
            ?: throw ResolveException.NotFound("VixSrc is not configured")

    private fun referer(): String = "${base()}/"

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
        private const val TTL_MS = 10 * 60 * 1000L
        private const val MAX_CACHE = 64

        private val AUTO_LANGUAGE = ServerLanguage(
            id = "auto",
            label = "Auto",
            audio = AudioTrack.SUB,
        )
    }
}
