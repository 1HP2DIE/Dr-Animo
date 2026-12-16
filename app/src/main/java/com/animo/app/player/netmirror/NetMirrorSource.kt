package com.animo.app.player.netmirror

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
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
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 6: NetMirror TV API. The second multi-audio fallback for the MovieLink catalogue.
 *
 * ## Chain
 * ```
 * GET  /newtv/otp.php                       header otp: 111111       → usertoken (cached per session)
 * GET  /newtv/search.php?s=<title>          header ott: nf|pv|hs     → searchResult[]
 * GET  /newtv/post.php?id=<id>              header ott, usertoken    → title/year/seasons/episodes
 * GET  /newtv/player.php?id=<episodeId>&ott=<ott>                     → video_link (master m3u8)
 * GET  <video_link>                         Referer = vault slot     → multi-audio master playlist
 * ```
 * Every request carries `x-requested-with: NetmirrorNewTV v1.0`, a `… /OS.GatuNewTV v1.0` UA and
 * the vault referer. `usertoken` is cached for the session and refreshed once on HTTP 401 or a JSON
 * `status: "otp"` answer; a second rejection is reported as a typed failure so the caller's server
 * fallback moves on (tokens are IP-bound and can age out mid-session).
 *
 * ## Title → episode heuristic
 * Search is title-only, so [NetMirrorProtocol.match] scores titles against the MovieLink title and
 * year. `post.php` is tried with `ott=nf`, then `pv`, then `hs`; an empty detail or a target
 * episode that the platform does not carry moves to the next platform. A film uses `main_id` (or
 * the search id). A series uses the same heuristic as Castle: an explicit season in the MovieLink
 * episode title selects that season and its local episode number; otherwise an episode whose
 * `number` equals the MovieLink number wins, and failing that the flattened episode list is indexed
 * at `number - 1` (MovieLink numbers are positional across the whole show).
 *
 * ## Playback
 * `player.php` returns a fresh master playlist URL with an IP-bound `in=` token. The master is
 * probed once to parse its `EXT-X-MEDIA` AUDIO tracks (ServerLanguage menu) and subtitle tracks
 * (mapped into [PlayableStream.subtitles]). Resolve returns `masterUrl = video_link`, the vault
 * referer, and `preferredAudioLanguage` set to the selected track's raw `LANGUAGE` tag (Media3
 * selects that rendition). Media3's existing TS sniffing handles the `.woff2`-labelled segments.
 *
 * Plain JVM (`okhttp3`, coroutines, no `android.*`); hosts come only from [ProviderVault].
 */
class NetMirrorSource(
    private val client: OkHttpClient,
    private val api: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.NETMIRROR_API).orEmpty()
    },
    private val referer: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.NETMIRROR_REFERER).orEmpty()
    },
    private val userAgent: String = DEFAULT_USER_AGENT,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val ottOrder: List<String> = DEFAULT_OTT_ORDER,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.NETMIRROR

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Target(val episodeId: String, val ott: String, val title: String)

    private val tokenLock = Mutex()

    @Volatile
    private var token: String? = null

    private val targetCache = ConcurrentHashMap<String, Cached<Target>>()
    private val probeCache = ConcurrentHashMap<String, Cached<List<ServerLanguage>>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        val cacheKey = requestKey(request) ?: return@withContext emptyList()
        probeCache[cacheKey]?.takeIf { now() - it.atMs < PROBE_TTL_MS }?.let {
            return@withContext it.value
        }
        try {
            val target = loadTarget(request, cacheKey) ?: return@withContext emptyList()
            val link = playerLink(target)
            val master = fetchMaster(link)
            val languages = NetMirrorProtocol.languages(master)
            if (languages.isNotEmpty()) putCached(probeCache, cacheKey, languages)
            languages
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("netmirror languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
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
        val cacheKey = requestKey(request)
            ?: throw ResolveException.NotFound("NetMirror title is missing")
        val target = loadTarget(request, cacheKey)
            ?: throw ResolveException.NotFound("title not on NetMirror")
        val link = playerLink(target)
        val master = fetchMaster(link)

        val selected = chooseAudio(master.audio, languageId)
        if (master.audio.isNotEmpty() && selected == null) {
            throw ResolveException.NotFound("language not on NetMirror")
        }
        val preferred = selected?.language?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: preferredFromRequest(languageId)
        val selectedCode = selected?.let {
            FallbackLanguages.normalize(it.language) ?: it.language.lowercase(Locale.ROOT)
        }
        return PlayableStream(
            masterUrl = link,
            referer = refererValue(),
            userAgent = userAgent,
            audio = selectedCode?.let(FallbackLanguages::audioFor) ?: audio,
            container = StreamContainer.HLS,
            subtitles = NetMirrorProtocol.subtitles(master, link),
            preferredAudioLanguage = preferred,
        )
    }

    // ------------------------------------------------------------------ target resolution

    private fun requestKey(request: SourceRequest): String? {
        val title = request.titles.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        return "${FallbackMatch.normalizeTitle(title)}|${request.year}|${request.isSeries}|" +
            "${request.episode.number}|${request.episode.title}"
    }

    private suspend fun loadTarget(request: SourceRequest, cacheKey: String): Target? {
        targetCache[cacheKey]?.takeIf { now() - it.atMs < TARGET_TTL_MS }?.let { return it.value }
        val title = request.titles.firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val order = ottOrder.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { DEFAULT_OTT_ORDER }

        for (ott in order) {
            val target = try {
                lookupOnOtt(request, title, ott)
            } catch (error: ResolveException.NotFound) {
                // This platform does not carry the title/episode; try the next catalog.
                log("netmirror $ott: ${error.message}")
                null
            }
            if (target != null) {
                putCached(targetCache, cacheKey, target)
                return target
            }
        }
        return null
    }

    private suspend fun lookupOnOtt(
        request: SourceRequest,
        title: String,
        ott: String,
    ): Target? {
        val searchJson = fetchJson("/newtv/search.php?s=${encode(title)}", ott)
        val hits = NetMirrorProtocol.searchHits(searchJson.toString())
        if (hits.isEmpty()) return null
        val hit = NetMirrorProtocol.match(hits, title, request.year, request.isSeries) ?: return null

        val postJson = fetchJson("/newtv/post.php?id=${encode(hit.id)}", ott)
        val post = NetMirrorProtocol.post(postJson.toString()) ?: return null
        val postTitle = post.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (!FallbackMatch.isAcceptable(FallbackMatch.scoreTitle(postTitle, title))) return null
        if (request.year != null && post.year != null &&
            kotlin.math.abs(post.year - request.year) > 1
        ) {
            return null
        }

        val isSeries = when (request.isSeries) {
            true -> true
            false -> false
            null -> NetMirrorProtocol.isSeriesPost(post)
        }
        val targetId = if (!isSeries) {
            post.mainId?.trim()?.takeIf { it.isNotEmpty() } ?: hit.id
        } else {
            pickEpisode(post, request, ott) ?: return null
        }
        return Target(episodeId = targetId, ott = ott, title = postTitle)
    }

    /**
     * MovieLink episode number → NetMirror episode id.
     *
     * `post.php` returns the seasons list (`season[]` with ids) plus, by default, the episodes of
     * the platform's selected season (usually the latest). A requested season is loaded through
     * `episodes.php?id=<seasonId>`. Mapping:
     * 1. an explicit `S2 · Ep 1` in the episode title picks that season and its local number;
     * 2. otherwise, when every season publishes an episode count (`Season 1 (8 EP)`), the global
     *    MovieLink number is walked across seasons to a (season, local) pair;
     * 3. a single season (or unknown lengths) falls back to season 1 / the first season and the
     *    positional episode number.
     * Within the season the matching `ep` number wins, then the positional index.
     */
    private suspend fun pickEpisode(
        post: NetMirrorProtocol.Post,
        request: SourceRequest,
        ott: String,
    ): String? {
        val seasons = post.seasons.filter { it.number > 0 }.sortedBy { it.number }
        if (post.episodes.isEmpty() && post.mainId != null && seasons.isEmpty()) {
            return post.mainId.takeIf { it.isNotBlank() }
        }

        val hintSeason = FallbackMatch.seasonFromTitle(request.episode.title)
        val hintEpisode = FallbackMatch.episodeFromTitle(request.episode.title)
        val desired: Pair<Int, Int> = when {
            hintSeason != null -> hintSeason to (hintEpisode ?: request.episode.number)
            seasons.size == 1 -> seasons[0].number to request.episode.number
            seasons.isNotEmpty() && seasons.all { (it.maxEpisode ?: 0) > 0 } -> {
                val number = request.episode.number.coerceAtLeast(1)
                var consumed = 0
                var picked = seasons.last().number to (number - consumed)
                for (season in seasons) {
                    val length = season.maxEpisode ?: continue
                    if (number <= consumed + length) {
                        picked = season.number to (number - consumed)
                        break
                    }
                    consumed += length
                }
                picked
            }
            seasons.isNotEmpty() -> seasons.first().number to request.episode.number
            else -> 1 to request.episode.number
        }
        val (seasonNumber, localNumber) = desired

        val chosenSeason = seasons.firstOrNull { it.number == seasonNumber }
            ?: seasons.getOrNull(seasonNumber - 1)
        val postFirstSeason = post.episodes.firstOrNull()?.season
        val episodes = when {
            chosenSeason != null && chosenSeason.id.isNotBlank() &&
                postFirstSeason != null && postFirstSeason != chosenSeason.number -> {
                fetchEpisodes(chosenSeason.id, ott).ifEmpty { post.episodes }
            }
            chosenSeason != null && chosenSeason.id.isNotBlank() && post.episodes.isEmpty() -> {
                fetchEpisodes(chosenSeason.id, ott)
            }
            else -> post.episodes
        }
        if (episodes.isEmpty()) return post.mainId?.takeIf { it.isNotBlank() }

        val inSeason = if (episodes.any { it.season != null }) {
            episodes.filter {
                it.season == seasonNumber || (it.season == null && seasonNumber == 1)
            }.ifEmpty { episodes }
        } else {
            episodes
        }
        inSeason.firstOrNull { it.number == localNumber }?.let { return it.id }
        return inSeason.getOrNull(localNumber - 1)?.id
    }

    private suspend fun fetchEpisodes(seasonId: String, ott: String): List<NetMirrorProtocol.Episode> {
        val json = fetchJson("/newtv/episodes.php?id=${encode(seasonId)}", ott)
        return NetMirrorProtocol.episodes(json.toString())
    }

    // ------------------------------------------------------------------ API calls

    private suspend fun ensureToken(): String {
        token?.let { return it }
        return tokenLock.withLock {
            token?.let { return@withLock it }
            val fresh = requestToken()
            token = fresh
            fresh
        }
    }

    private suspend fun clearToken() {
        tokenLock.withLock { token = null }
    }

    private suspend fun requestToken(): String {
        val base = base()
        val request = Request.Builder()
            .url("$base/newtv/otp.php")
            .header("x-requested-with", X_REQUESTED_WITH)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", refererValue())
            .header("otp", OTP_CODE)
            .get()
            .build()
        val (code, body) = execute(request)
        when {
            code in 200..299 -> Unit
            code == 403 -> throw ResolveException.Blocked("NetMirror OTP HTTP 403")
            code == 404 || code == 410 -> throw ResolveException.NotFound("NetMirror OTP HTTP $code")
            else -> throw IOException("NetMirror OTP HTTP $code")
        }
        val fresh = NetMirrorProtocol.usertoken(body)
            ?: throw ResolveException.Parse("NetMirror OTP returned no usertoken")
        log("netmirror session token acquired")
        return fresh
    }

    /**
     * One JSON call with the session token. HTTP 401 or a JSON `status:"otp"` invalidates the
     * cached token and replays exactly once; a second rejection is a typed failure so the caller's
     * next server gets its turn instead of the app hammering OTP.
     */
    private suspend fun fetchJson(path: String, ott: String): kotlinx.serialization.json.JsonObject {
        val base = base()
        val url = base + path
        var refreshed = false
        while (true) {
            val session = ensureToken()
            val request = Request.Builder()
                .url(url)
                .header("x-requested-with", X_REQUESTED_WITH)
                .header("User-Agent", userAgent)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", refererValue())
                .header("ott", ott)
                .header("usertoken", session)
                .get()
                .build()
            val (code, body) = execute(request)
            if (code == 401) {
                if (!refreshed) {
                    log("netmirror HTTP 401; refreshing session token")
                    clearToken()
                    refreshed = true
                    continue
                }
                throw ResolveException.Network(IOException("NetMirror HTTP 401"))
            }
            when {
                code in 200..299 -> Unit
                code == 403 -> throw ResolveException.Blocked("NetMirror HTTP 403")
                code == 404 || code == 410 -> throw ResolveException.NotFound("NetMirror HTTP $code")
                else -> throw IOException("NetMirror HTTP $code")
            }
            val obj = NetMirrorProtocol.parseObject(body)
                ?: throw ResolveException.Parse("NetMirror returned non-JSON")
            if (NetMirrorProtocol.status(obj) == "otp") {
                if (!refreshed) {
                    log("netmirror status otp; refreshing session token")
                    clearToken()
                    refreshed = true
                    continue
                }
                throw ResolveException.Blocked("NetMirror rejected the session token")
            }
            return obj
        }
    }

    private suspend fun playerLink(target: Target): String {
        val obj = fetchJson(
            "/newtv/player.php?id=${encode(target.episodeId)}&ott=${encode(target.ott)}",
            target.ott,
        )
        val player = NetMirrorProtocol.player(obj.toString())
            ?: throw ResolveException.Parse("NetMirror player response did not parse")
        val link = player.videoLink.trim()
        if (link.isEmpty()) throw ResolveException.NotFound("NetMirror returned no video link")
        return link
    }

    private suspend fun fetchMaster(url: String): NetMirrorProtocol.Master {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("x-requested-with", X_REQUESTED_WITH)
            .header("Referer", refererValue())
            .header("Accept", "*/*")
            .get()
            .build()
        val (code, body) = execute(request)
        when {
            code in 200..299 -> Unit
            code == 403 -> throw ResolveException.Blocked("NetMirror playlist HTTP 403")
            code == 404 || code == 410 -> throw ResolveException.NotFound("NetMirror playlist HTTP $code")
            else -> throw IOException("NetMirror playlist HTTP $code")
        }
        if (body.isBlank()) throw ResolveException.Parse("NetMirror playlist is empty")
        return NetMirrorProtocol.master(body)
    }

    private suspend fun execute(request: Request): Pair<Int, String> {
        val response = client.newCall(request).awaitResponse()
        response.use { result ->
            return result.code to result.body?.string().orEmpty()
        }
    }

    // ------------------------------------------------------------------ selection

    private fun chooseAudio(
        tracks: List<NetMirrorProtocol.AudioTrack>,
        languageId: String?,
    ): NetMirrorProtocol.AudioTrack? {
        if (tracks.isEmpty()) return null
        val raw = languageId?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: return tracks.firstOrNull { it.default } ?: tracks.first()
        tracks.firstOrNull { it.language.equals(raw, ignoreCase = true) }?.let { return it }
        val normalized = FallbackLanguages.normalize(raw)
        if (normalized != null) {
            tracks.firstOrNull {
                FallbackLanguages.normalize(it.language) == normalized ||
                    FallbackLanguages.normalize(it.name) == normalized
            }?.let { return it }
        }
        return when (raw) {
            "sub", "ja" -> tracks.firstOrNull { FallbackLanguages.normalize(it.language) == "ja" }
                ?: tracks.firstOrNull { it.default }
                ?: tracks.first()
            "dub", "en" -> tracks.firstOrNull { FallbackLanguages.normalize(it.language) == "en" }
                ?: tracks.firstOrNull { it.default }
                ?: tracks.first()
            else -> null
        }
    }

    private fun preferredFromRequest(languageId: String?): String? {
        val raw = languageId?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        if (raw in GENERIC_LANGUAGE_IDS) return null
        return FallbackLanguages.normalize(raw)?.let { normalized ->
            // Keep a 3-letter tag when that is what the master uses; 2-letter codes are returned as-is
            // only when no track list named one.
            if (normalized.length == 3) normalized else raw
        } ?: raw
    }

    private fun base(): String =
        api().trim().trimEnd('/').takeIf { it.isNotEmpty() }
            ?: throw ResolveException.NotFound("NetMirror is not configured")

    private fun refererValue(): String =
        referer().trim().takeIf { it.isNotEmpty() } ?: (base() + "/")

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private fun <T> putCached(map: ConcurrentHashMap<String, Cached<T>>, key: String, value: T) {
        if (map.size >= CACHE_MAX_ENTRIES && !map.containsKey(key)) {
            map.entries.sortedBy { it.value.atMs }
                .take(map.size / 3 + 1)
                .forEach { map.remove(it.key) }
        }
        map[key] = Cached(now(), value)
    }

    companion object {
        const val X_REQUESTED_WITH = "NetmirrorNewTV v1.0"
        const val OTP_CODE = "111111"
        const val NETMIRROR_UA_SUFFIX = " /OS.GatuNewTV v1.0"
        const val DEFAULT_USER_AGENT = HttpClientFactory.UA_DESKTOP + NETMIRROR_UA_SUFFIX
        val DEFAULT_OTT_ORDER: List<String> = listOf("nf", "pv", "hs")

        private const val TARGET_TTL_MS = 5 * 60 * 1000L
        private const val PROBE_TTL_MS = 5 * 60 * 1000L
        private const val CACHE_MAX_ENTRIES = 64

        private val GENERIC_LANGUAGE_IDS = setOf("sub", "dub", "original", "orig")
    }
}
