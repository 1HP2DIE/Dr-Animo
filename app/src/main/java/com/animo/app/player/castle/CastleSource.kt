package com.animo.app.player.castle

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
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Server 5: Castle (hlowb). The first multi-audio fallback for the MovieLink catalogue.
 *
 * ## Chain
 * ```
 * GET  /v0.1/system/getSecurityKey/1          → base64 key material (cached per session)
 * GET  /film-api/v1.1.0/movie/searchByKeyword → encrypted {data.rows[]}
 * GET  /film-api/v1.9.9/movie?movieId=…       → encrypted detail (episodes, tracks, seasons)
 * POST /film-api/v2.0.1/movie/getVideo2       → encrypted {data.videoUrl,expireTime}
 * ```
 * Every `/film-api` response is base64 AES-128-CBC (PKCS7) under the key derived by
 * [CastleProtocol.deriveKey]. A decryption failure re-fetches the security key once and replays the
 * request — the key rotates, and a cached stale key would otherwise look like a parse error for the
 * rest of the session.
 *
 * ## Title → episode heuristic
 * The search is keyword-only and the catalogue row carries a MovieLink title/year/kind, not a
 * Castle id. [CastleProtocol.match] scores rows by normalised title, year and movieType consistency.
 * A film uses the first episode of its detail. A series:
 * 1. if the MovieLink episode title names a season (`S2 · Ep 1`, `Season 2`), that season's
 *    `movieId` is fetched and the episode's local number (from the title when present, else the
 *    MovieLink number) is matched by `episode.number`, then by position;
 * 2. otherwise a single-season show is matched by `episode.number`, then by position;
 * 3. a show with more than one season and no season in the title is refused. Castle resets episode
 *    numbering per season, so matching by number would silently play the same number out of
 *    Season 1 (the reported case: a MovieLink `S03` row's episode 3 played Castle S01E03). The
 *    caller's server order moves on instead of handing the viewer the wrong episode.
 *
 * ## Playback
 * `videoUrl` is a fresh signed HLS playlist (`expireTime` in milliseconds). Castle's CDN labels TS
 * segments `.jpg`/`image/jpeg`; Media3's existing TS sniffing (Megaplay/archive) handles them. The
 * playlist is requested with the API origin as referer and the okhttp/4.9.3 UA the API expects.
 *
 * ## Failure contract
 * `languages` returns an empty list on any failure (the menu shows the server unreachable);
 * `resolve` maps every error onto [ResolveException] so the caller's fallback order moves on.
 * Plain JVM (`okhttp3`, coroutines, javax.crypto, no `android.*`), host comes from [ProviderVault].
 */
class CastleSource(
    private val client: OkHttpClient,
    private val api: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.CASTLE_API).orEmpty()
    },
    private val userAgent: String = CASTLE_USER_AGENT,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.CASTLE

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Target(
        val detailId: String,
        val detail: CastleProtocol.Detail,
        val episode: CastleProtocol.Episode,
    ) {
        val tracks: List<CastleProtocol.Track>
            get() = CastleProtocol.preferredTracks(episode.tracks.ifEmpty { detail.tracks })
    }

    private val keyLock = Mutex()

    @Volatile
    private var securityKeyValue: String? = null

    private val searchCache = ConcurrentHashMap<String, Cached<List<CastleProtocol.SearchRow>>>()
    private val detailCache = ConcurrentHashMap<String, Cached<CastleProtocol.Detail>>()
    private val targetCache = ConcurrentHashMap<String, Cached<Target>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val cacheKey = requestKey(request) ?: return@withContext emptyList()
            targetCache[cacheKey]?.takeIf { now() - it.atMs < TARGET_TTL_MS }?.let {
                return@withContext CastleProtocol.languages(it.value.tracks)
            }
            val target = loadTarget(request, cacheKey) ?: return@withContext emptyList()
            CastleProtocol.languages(target.tracks)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("castle languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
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
        @Suppress("UNUSED_PARAMETER") audio: AudioTrack,
        languageId: String?,
    ): PlayableStream {
        val cacheKey = requestKey(request)
            ?: throw ResolveException.NotFound("castle title is missing")
        val target = loadTarget(request, cacheKey)
            ?: throw ResolveException.NotFound("title not on Castle")
        val tracks = target.tracks
        if (tracks.isEmpty()) throw ResolveException.NotFound("Castle has no audio tracks for this title")

        val track = chooseTrack(tracks, languageId)
            ?: throw ResolveException.NotFound("language not on Castle")
        val base = base()
        val url = "$base/film-api/v2.0.1/movie/getVideo2" +
            "?clientType=$CLIENT_TYPE&packageName=$PACKAGE&channel=$CHANNEL&lang=$LANG"
        val body = buildJsonObject {
            put("mode", "1")
            put("appMarket", "GuanWang")
            put("clientType", CLIENT_TYPE)
            put("woolUser", "false")
            put("apkSignKey", SIGN_KEY)
            put("androidVersion", "13")
            put("movieId", target.detailId)
            put("episodeId", target.episode.id)
            put("languageId", track.languageId)
            put("isNewUser", "true")
            put("resolution", RESOLUTION)
            put("packageName", PACKAGE)
        }.toString()

        val json = requestDecrypted(url, body)
        val video = CastleProtocol.video(json)
            ?: throw ResolveException.Parse("Castle getVideo2 response did not parse")
        if (video.videoUrl.isBlank()) throw ResolveException.NotFound("Castle returned no video url")

        val code = track.languageCode
        return PlayableStream(
            masterUrl = video.videoUrl,
            // The API origin is the referer the signed playlists accept; segments work with the
            // same header map Media3 applies to every hop.
            referer = "$base/",
            userAgent = userAgent,
            audio = FallbackLanguages.audioFor(code),
            container = StreamContainer.HLS,
            preferredAudioLanguage = code,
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
        val rows = searchRows(title, request.year)
        val row = CastleProtocol.match(rows, title, request.year, request.isSeries) ?: return null
        val root = detail(row.id)
        val isSeries = request.isSeries ?: CastleProtocol.isSeriesDetail(root)
        val target = if (!isSeries) {
            val episode = root.episodes.firstOrNull() ?: return null
            Target(row.id, root, episode)
        } else {
            selectSeriesTarget(row.id, root, request) ?: return null
        }
        putCached(targetCache, cacheKey, target)
        return target
    }

    private suspend fun selectSeriesTarget(
        rootId: String,
        root: CastleProtocol.Detail,
        request: SourceRequest,
    ): Target? {
        val hintSeason = FallbackMatch.seasonFromTitle(request.episode.title)
        val hintEpisode = FallbackMatch.episodeFromTitle(request.episode.title)
        val seasonRefs = if (root.seasons.isNotEmpty()) {
            root.seasons.sortedBy { it.number }
        } else {
            listOf(CastleProtocol.Season(rootId, 1))
        }

        if (hintSeason != null) {
            val ref = seasonRefs.firstOrNull { it.number == hintSeason }
                ?: seasonRefs.getOrNull(hintSeason - 1)
                ?: return null
            val (detailId, detail) = detailForRef(ref, rootId, root)
            val local = hintEpisode ?: request.episode.number
            val episode = detail.episodes.firstOrNull { it.number == local }
                ?: detail.episodes.getOrNull(local - 1)
                ?: return null
            return Target(detailId, detail, episode)
        }

        // No season in the title. More than one season makes the episode ambiguous: Castle numbers
        // episodes from 1 in every season, so picking by number would always land in Season 1.
        // Refusing lets the caller try the next server rather than play the wrong episode.
        if (seasonRefs.size > 1) return null

        val ref = seasonRefs.singleOrNull() ?: return null
        val (detailId, detail) = detailForRef(ref, rootId, root)
        val episode = detail.episodes.firstOrNull { it.number == request.episode.number }
            ?: detail.episodes.getOrNull(request.episode.number - 1)
            ?: return null
        return Target(detailId, detail, episode)
    }

    private suspend fun detailForRef(
        ref: CastleProtocol.Season,
        rootId: String,
        root: CastleProtocol.Detail,
    ): Pair<String, CastleProtocol.Detail> =
        if (ref.movieId == rootId) rootId to root else ref.movieId to detail(ref.movieId)

    private fun chooseTrack(
        tracks: List<CastleProtocol.Track>,
        languageId: String?,
    ): CastleProtocol.Track? {
        if (tracks.isEmpty()) return null
        val raw = languageId?.trim()?.takeIf { it.isNotEmpty() } ?: return tracks.first()
        tracks.firstOrNull { it.languageId == raw }?.let { return it }
        val normalized = FallbackLanguages.normalize(raw)
        if (normalized != null) {
            tracks.firstOrNull { it.languageCode == normalized }?.let { return it }
        }
        return when (raw.lowercase()) {
            "sub", "ja" -> tracks.firstOrNull { it.languageCode == "ja" } ?: tracks.first()
            "dub", "en" -> tracks.firstOrNull { it.languageCode == "en" } ?: tracks.first()
            else -> null
        }
    }

    // ------------------------------------------------------------------ API calls

    private suspend fun searchRows(title: String, year: Int?): List<CastleProtocol.SearchRow> {
        val keyword = if (year != null) "$title $year" else title
        val cacheKey = FallbackMatch.normalizeTitle(keyword)
        searchCache[cacheKey]?.takeIf { now() - it.atMs < SEARCH_TTL_MS }?.let { return it.value }

        val base = base()
        val url = "$base/film-api/v1.1.0/movie/searchByKeyword" +
            "?channel=$CHANNEL&clientType=$CLIENT_TYPE&keyword=${encode(keyword)}" +
            "&lang=$LANG&mode=1&packageName=$PACKAGE&page=1&size=30"
        val rows = CastleProtocol.searchRows(requestDecrypted(url))
        if (rows.isNotEmpty()) putCached(searchCache, cacheKey, rows)
        return rows
    }

    private suspend fun detail(movieId: String): CastleProtocol.Detail {
        detailCache[movieId]?.takeIf { now() - it.atMs < DETAIL_TTL_MS }?.let { return it.value }
        val base = base()
        val url = "$base/film-api/v1.9.9/movie" +
            "?channel=$CHANNEL&clientType=$CLIENT_TYPE&lang=$LANG" +
            "&movieId=${encode(movieId)}&packageName=$PACKAGE"
        val detail = CastleProtocol.detail(requestDecrypted(url))
            ?: throw ResolveException.Parse("Castle detail response did not parse")
        putCached(detailCache, movieId, detail)
        return detail
    }

    private suspend fun securityKey(force: Boolean): String {
        if (!force) securityKeyValue?.let { return it }
        return keyLock.withLock {
            if (!force) securityKeyValue?.let { return@withLock it }
            if (force) securityKeyValue = null
            val base = base()
            val url = "$base/v0.1/system/getSecurityKey/1" +
                "?channel=$CHANNEL&clientType=$CLIENT_TYPE&lang=$LANG"
            val body = execute(url, null)
            val key = CastleProtocol.securityKey(body)
                ?: throw ResolveException.Parse("Castle security key response had no key")
            securityKeyValue = key
            log("castle security key refreshed")
            key
        }
    }

    /**
     * One encrypted API call: decrypts with the cached key, and on a padding/decrypt failure
     * re-fetches the security key and replays exactly once. A second failure is a provider change,
     * not a stale key, and becomes [ResolveException.Parse].
     */
    private suspend fun requestDecrypted(url: String, body: String? = null): String {
        var refreshedKey = false
        while (true) {
            val security = securityKey(force = refreshedKey)
            val raw = execute(url, body)
            val cipher = CastleProtocol.extractCipher(raw)
            val key = try {
                CastleProtocol.deriveKey(security)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                throw ResolveException.Parse("Castle security key material is malformed")
            }
            try {
                return CastleProtocol.decrypt(cipher, key)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (refreshedKey) {
                    throw ResolveException.Parse("Castle response did not decrypt with a fresh key")
                }
                log("castle decrypt failed (${error.javaClass.simpleName}); refreshing security key")
                refreshedKey = true
            }
        }
    }

    private suspend fun execute(url: String, body: String?): String {
        val base = base()
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "$base/")
        if (body != null) {
            builder.post(body.toRequestBody(JSON_MEDIA_TYPE))
        }
        val response = client.newCall(builder.build()).awaitResponse()
        response.use { result ->
            return when {
                result.code in 200..299 -> result.body?.string().orEmpty()
                result.code == 403 -> throw ResolveException.Blocked("Castle HTTP 403")
                result.code == 404 || result.code == 410 ->
                    throw ResolveException.NotFound("Castle HTTP ${result.code}")
                else -> throw IOException("Castle HTTP ${result.code}")
            }
        }
    }

    private fun base(): String =
        api().trim().trimEnd('/').takeIf { it.isNotEmpty() }
            ?: throw ResolveException.NotFound("Castle is not configured")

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

    private companion object {
        const val CASTLE_USER_AGENT = "okhttp/4.9.3"
        const val CHANNEL = "IndiaA"
        const val CLIENT_TYPE = "1"
        const val LANG = "en-US"
        const val PACKAGE = "com.external.castle"
        const val SIGN_KEY = "ED0955EB04E67A1D9F3305B95454FED485261475"
        const val RESOLUTION = "2"

        val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** Detail/search answers are stable for a session; probes are cached a few minutes. */
        const val SEARCH_TTL_MS = 10 * 60 * 1000L
        const val DETAIL_TTL_MS = 30 * 60 * 1000L
        const val TARGET_TTL_MS = 5 * 60 * 1000L
        const val CACHE_MAX_ENTRIES = 64
    }
}
