package com.animo.app.player.vidzee

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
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
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 9: VidZee core API (TMDB-keyed movies and TV, unencrypted HLS).
 *
 * ## Chain
 * ```
 * tmdbLookup(request)                                       → TmdbRef(id, isSeries, imdbId)
 * GET {vidzee_core}/streams/languages/{movie|tv}/…          → {"languages":["Hindi", …]}
 * GET {vidzee_core}/streams/{movie|tv}/{tmdb}/…?s=peak      → {"language","url","headers"}
 * GET {vidzee_core}/subs/{movie|tv}/{tmdb}/…                → [{"label","file"}]
 * GET {vidzee_core}/introdb/segments?imdb_id=…              → intro/recap/outro markers
 * ```
 * The stream endpoint is requested **without** `e=1` (that returns an encrypted `{c}` blob the
 * web player decrypts in WASM); without it the response is plain JSON. Servers are tried in order
 * `peak`, `dcloud`, `tik` (`?s=<name>` is lowercase and required). The returned media host only
 * answers requests carrying the player `Origin`/`Referer`, so [PlayableStream.referer] is the
 * configured player origin and Media3 derives both headers from it.
 *
 * TV episodes use the MovieLink title hints (`S2 · Ep 1`): season defaults to 1 and the episode to
 * the catalogue number when the title carries none. A requested `languageId` is enforced — a
 * server whose response names a different mapped language is skipped rather than played.
 *
 * ## Failure contract
 * `languages` returns an empty list on any failure; `resolve` maps every error onto
 * [ResolveException] (404/410 NotFound, 403 Blocked, IOException Network, else Parse) so the
 * caller's fallback order moves on. Subtitles and markers are best-effort and never fail resolve.
 * Plain JVM (`okhttp3`, coroutines, no `android.*`); host and origin come from [ProviderVault].
 */
class VidzeeSource(
    private val client: OkHttpClient,
    private val tmdbLookup: suspend (SourceRequest) -> TmdbRef? = { null },
    private val core: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIDZEE_CORE)?.trim().orEmpty()
    },
    private val origin: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIDZEE_ORIGIN)?.trim()?.ifBlank { null } ?: DEFAULT_ORIGIN
    },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.VIDZEE

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Resolved(val serverName: String, val stream: VidzeeProtocol.Stream)

    private val refCache = ConcurrentHashMap<String, Cached<TmdbRef>>()
    private val streamCache = ConcurrentHashMap<String, Cached<Resolved>>()
    private val subsCache = ConcurrentHashMap<String, Cached<List<VidzeeProtocol.Subtitle>>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val ref = resolveRef(request) ?: return@withContext emptyList()
            val base = base()
            val path = if (ref.isSeries) {
                val (season, episode) = seasonEpisode(request)
                "/streams/languages/tv/${ref.id}/$season/$episode"
            } else {
                "/streams/languages/movie/${ref.id}"
            }
            val body = fetch("$base$path")
            VidzeeProtocol.languages(VidzeeProtocol.parseLanguages(body))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidzee languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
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
        val ref = resolveRef(request) ?: throw ResolveException.NotFound("no TMDB id for VidZee")
        val base = base()
        val seasonEpisode = if (ref.isSeries) seasonEpisode(request) else null
        val streamPath = if (ref.isSeries && seasonEpisode != null) {
            "/streams/tv/${ref.id}/${seasonEpisode.first}/${seasonEpisode.second}"
        } else {
            "/streams/movie/${ref.id}"
        }
        val resolved = loadStream(base, streamPath, ref, seasonEpisode, languageId)
        val stream = resolved.stream
        val subtitles = loadSubtitles(base, ref, seasonEpisode)
        val markers = loadMarkers(base, ref, seasonEpisode)
        log("vidzee resolved ${resolved.serverName} ${VidzeeProtocol.pickContainer(stream.url)} ${stream.url.take(48)}")
        return PlayableStream(
            masterUrl = stream.url,
            referer = referer(),
            userAgent = VidzeeProtocol.userAgent(stream.headers, userAgent),
            audio = audioOf(stream.language, languageId, audio),
            container = VidzeeProtocol.pickContainer(stream.url),
            subtitles = subtitles,
            intro = markers?.intro,
            recap = markers?.recap,
            outro = markers?.outro,
        )
    }

    // ------------------------------------------------------------------ stream selection

    private suspend fun loadStream(
        base: String,
        path: String,
        ref: TmdbRef,
        seasonEpisode: Pair<Int, Int>?,
        languageId: String?,
    ): Resolved {
        val key = "${ref.id}|${seasonEpisode?.first ?: ""}|${seasonEpisode?.second ?: ""}|" +
            languageId?.trim()?.lowercase().orEmpty()
        streamCache[key]?.takeIf { System.currentTimeMillis() - it.atMs < TTL_MS }?.let { return it.value }

        var lastError: Throwable? = null
        for (name in SERVERS) {
            try {
                val body = fetch("$base$path?s=$name")
                val stream = VidzeeProtocol.parseStream(body)
                if (stream == null) {
                    log("vidzee $name returned no stream")
                    lastError = ResolveException.Parse("VidZee $name returned no stream")
                    continue
                }
                if (contradicts(stream.language, languageId)) {
                    log("vidzee $name language ${stream.language} contradicts ${languageId.orEmpty()}")
                    lastError = ResolveException.NotFound("VidZee has no ${languageId.orEmpty()} stream")
                    continue
                }
                val resolved = Resolved(name, stream)
                putCached(streamCache, key, resolved)
                return resolved
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                log("vidzee $name failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
                lastError = error
            }
        }
        throw lastError ?: ResolveException.NotFound("no VidZee server answered")
    }

    /** `true` when both sides name a language and they differ; `"Auto"` never contradicts. */
    private fun contradicts(responseLanguage: String, languageId: String?): Boolean {
        val raw = languageId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        val responseCode = FallbackLanguages.normalize(responseLanguage) ?: return false
        val wanted = when (raw) {
            "sub" -> return false
            "dub" -> "en"
            else -> FallbackLanguages.normalize(raw) ?: return false
        }
        return responseCode != wanted
    }

    private fun audioOf(streamLanguage: String, languageId: String?, requested: AudioTrack): AudioTrack {
        val code = FallbackLanguages.normalize(streamLanguage)
            ?: FallbackLanguages.normalize(languageId)?.takeUnless { it == "sub" || it == "dub" }
        if (code != null) return FallbackLanguages.audioFor(code)
        return when (languageId?.trim()?.lowercase()) {
            "sub" -> AudioTrack.SUB
            "dub" -> AudioTrack.DUB
            else -> requested
        }
    }

    // ------------------------------------------------------------------ side-car data

    private suspend fun loadSubtitles(
        base: String,
        ref: TmdbRef,
        seasonEpisode: Pair<Int, Int>?,
    ): List<StreamSubtitle> {
        val key = "${ref.id}|${seasonEpisode?.first ?: ""}|${seasonEpisode?.second ?: ""}"
        subsCache[key]?.takeIf { System.currentTimeMillis() - it.atMs < TTL_MS }?.let { cached ->
            return cached.value.map { it.toStreamSubtitle() }
        }
        return try {
            val path = if (ref.isSeries && seasonEpisode != null) {
                "/subs/tv/${ref.id}/${seasonEpisode.first}/${seasonEpisode.second}"
            } else {
                "/subs/movie/${ref.id}"
            }
            val body = fetch("$base$path")
            val subs = VidzeeProtocol.parseSubs(body)
            if (subs.isNotEmpty()) putCached(subsCache, key, subs)
            subs.map { it.toStreamSubtitle() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidzee subs failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    private suspend fun loadMarkers(
        base: String,
        ref: TmdbRef,
        seasonEpisode: Pair<Int, Int>?,
    ): VidzeeProtocol.Markers? {
        val imdb = ref.imdbId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            val season = seasonEpisode?.first?.toString().orEmpty()
            val episode = seasonEpisode?.second?.toString().orEmpty()
            val body = fetch("$base/introdb/segments?imdb_id=${encode(imdb)}&season=$season&episode=$episode")
            VidzeeProtocol.parseMarkers(body)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidzee markers failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            null
        }
    }

    private fun VidzeeProtocol.Subtitle.toStreamSubtitle(): StreamSubtitle = StreamSubtitle(
        url = url,
        label = label,
        language = language,
        isDefault = false,
        forced = false,
    )

    // ------------------------------------------------------------------ identity / request

    private suspend fun resolveRef(request: SourceRequest): TmdbRef? {
        // A row that already carries its TMDB id (Cinemeta) skips the title lookup chain.
        request.tmdbId?.let { id ->
            return TmdbRef(id = id, isSeries = request.isSeries ?: false, imdbId = request.imdbId)
        }
        val key = requestKey(request)
        if (key != null) {
            refCache[key]?.takeIf { System.currentTimeMillis() - it.atMs < TTL_MS }?.let { return it.value }
        }
        val ref = tmdbLookup(request) ?: return null
        if (key != null) putCached(refCache, key, ref)
        return ref
    }

    private fun requestKey(request: SourceRequest): String? {
        val title = request.titles.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        return "${FallbackMatch.normalizeTitle(title)}|${request.year}|${request.isSeries}"
    }

    /** TV season/episode: title hints (`S2 · Ep 1`) first, else season 1 / catalogue number. */
    private fun seasonEpisode(request: SourceRequest): Pair<Int, Int> {
        val title = request.episode.title
        val season = (FallbackMatch.seasonFromTitle(title) ?: 1).coerceAtLeast(1)
        val episode = (FallbackMatch.episodeFromTitle(title) ?: request.episode.number).coerceAtLeast(1)
        return season to episode
    }

    // ------------------------------------------------------------------ HTTP

    private suspend fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            when {
                it.isSuccessful -> return it.body?.string().orEmpty()
                it.code == 404 || it.code == 410 -> throw ResolveException.NotFound("VidZee HTTP ${it.code}")
                it.code == 403 -> throw ResolveException.Blocked("VidZee HTTP 403")
                else -> throw IOException("VidZee HTTP ${it.code}")
            }
        }
    }

    private fun base(): String =
        core().trim().trimEnd('/').takeIf { it.startsWith("http") }
            ?: throw ResolveException.NotFound("VidZee is not configured")

    private fun referer(): String {
        val value = origin().trim().ifEmpty { DEFAULT_ORIGIN }
        return if (value.endsWith("/")) value else "$value/"
    }

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)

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
        map[key] = Cached(System.currentTimeMillis(), value)
    }

    companion object {
        const val DEFAULT_ORIGIN = "https://player.vidzee.wtf/"

        /** Lowercase server ids, tried in this order; anything else answers 400 Unknown server. */
        private val SERVERS = listOf("peak", "dcloud", "tik")

        private const val TTL_MS = 10 * 60 * 1000L
        private const val MAX_CACHE = 64
    }
}
