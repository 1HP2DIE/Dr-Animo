package com.animo.app.player.moviebox

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamAlternate
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.domain.repo.wantsDub
import com.animo.app.player.ResolveException
import com.animo.app.player.fallback.FallbackLanguages
import com.animo.app.player.fallback.FallbackMatch
import com.animo.app.provider.ProviderKey
import com.animo.app.provider.ProviderVault
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Server 7: MovieBox (h5-api BFF). The third multi-audio fallback for the MovieLink catalogue.
 *
 * ## Chain
 * ```
 * GET  /home?host=moviebox.ph                     → guest JWT in the `x-user` header (cached)
 * POST /subject/search?host=…  {keyword,page}     → items (subjectId, subjectType, detailPath)
 * GET  /detail?detailPath=…                       → subject.dubs[] (per-language subjectId + slug)
 * GET  /media-player/get-domain                   → player origin (cached)
 * GET  /subject/play?subjectId&se&ep&detailPath   → MP4 streams on bcdnxw.hakunaymatata.com
 * GET  /subject/caption?format&id&subjectId…      → signed SRT subtitle files
 * ```
 * Every metadata/play call needs `Authorization: Bearer <guest JWT>`; the media CDN needs the
 * player-page Referer (`<domain>/spa/videoPlayPage/…`) on every Range request.
 *
 * ## Title → episode heuristic
 * Search is title-only; [FallbackMatch.score] picks the best row by title/year/subjectType. The
 * detail's `subject.dubs[]` is the language menu — each dub is its own subject, so resolving sends
 * that dub's `subjectId` + `detailPath` to `/subject/play`. Films use `se=0&ep=0`; series use the
 * season from the episode title when present (else a positional mapping over the published season
 * lengths, else season 1 / episode number).
 *
 * ## Playback
 * Streams are progressive MP4 (sorted by resolution, `vipLocked` skipped when a free rendition
 * exists). MovieBox's own promotional placeholder (a 23 s `id:"1"` clip on `macdn.aoneroom.com`,
 * served instead of the title) is filtered out by [MovieBoxProtocol.isPromoStream]; when only
 * that placeholder is returned, resolution fails with "only a promotional placeholder" so the
 * fallback chain moves on. The preferred rendition is [PlayableStream.masterUrl]; the others
 * become [PlayableStream.alternates]. Subtitles are mapped from `/subject/caption` (SRT,
 * side-car).
 *
 * ## Failure contract
 * `languages` returns an empty list on any failure; `resolve` maps every error onto
 * [ResolveException]. Plain JVM (`okhttp3`, coroutines, no `android.*`); hosts come only from
 * [ProviderVault].
 */
class MovieBoxSource(
    private val api: () -> String = { ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_API).orEmpty() },
    private val host: () -> String = { ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_HOST).orEmpty() },
    private val referer: () -> String = { ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_REFERER).orEmpty() },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.MOVIEBOX

    private class Cached<T>(val atMs: Long, val value: T)

    private data class Target(
        val row: MovieBoxItem,
        val detail: MovieBoxDetail,
        val isSeries: Boolean,
        val season: Int,
        val episode: Int,
    )

    /** See [box]: the BFF rejects the shared client's extra fingerprint headers. */
    private val plainClient: okhttp3.OkHttpClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var cachedClient: MovieBoxClient? = null

    @Volatile
    private var clientSignature: String = ""

    private val targetCache = ConcurrentHashMap<String, Cached<Target>>()

    // ------------------------------------------------------------------ FallbackStreamSource

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val cacheKey = requestKey(request) ?: return@withContext emptyList()
            val target = loadTarget(request, cacheKey) ?: return@withContext emptyList()
            languagesOf(target.detail)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("moviebox languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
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
            ?: throw ResolveException.NotFound("MovieBox title is missing")
        val target = loadTarget(request, cacheKey)
            ?: throw ResolveException.NotFound("title not on MovieBox")
        val box = box()

        val dubs = dubEntries(target.detail)
        val dub = chooseDub(dubs, audio, languageId)
        if (languageId != null && dub == null && dubs.isNotEmpty()) {
            throw ResolveException.NotFound("language not on MovieBox")
        }
        val subjectId = dub?.subjectId ?: target.row.subjectId
        val detailPath = dub?.detailPath ?: target.row.detailPath
        val code = dub?.let { dubCode(it) }

        val play = box.play(
            subjectId = subjectId,
            detailPath = detailPath,
            season = target.season,
            episode = target.episode,
            isSeries = target.isSeries,
        )
        val streams = pickStreams(play, target.detail.duration)
        if (streams.isEmpty()) {
            val placeholders = play.streams.filter { it.url.isNotBlank() }
            val onlyPromo = placeholders.isNotEmpty() &&
                placeholders.all { MovieBoxProtocol.resolveStream(it, target.detail.duration) == null }
            throw ResolveException.NotFound(
                if (onlyPromo) "MovieBox returned only a promotional placeholder"
                else "MovieBox returned no playable stream",
            )
        }
        val best = streams.first()
        val refererValue = box.refererFor(
            subjectId = subjectId,
            detailPath = detailPath,
            season = target.season,
            episode = target.episode,
            isSeries = target.isSeries,
        )
        val subtitles = if (best.id.isNotEmpty()) {
            runCatching {
                box.captions(
                    format = best.format.ifEmpty { "MP4" },
                    streamId = best.id,
                    subjectId = subjectId,
                    detailPath = detailPath,
                )
            }.getOrDefault(emptyList()).mapNotNull { caption ->
                val url = caption.url.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val language = FallbackLanguages.normalize(caption.lan)
                    ?: FallbackLanguages.normalize(caption.lanName)
                StreamSubtitle(
                    url = url,
                    label = caption.lanName?.trim().orEmpty().ifEmpty {
                        FallbackLanguages.label(caption.lan, null)
                    },
                    language = language,
                    isDefault = false,
                    forced = false,
                )
            }.distinctBy { it.url }
        } else {
            emptyList()
        }

        log("moviebox resolved $subjectId se=${target.season} ep=${target.episode} ${streams.size} stream(s)")

        return PlayableStream(
            masterUrl = best.url,
            referer = refererValue,
            userAgent = box.mediaUserAgent,
            audio = if (dub?.original == true) AudioTrack.SUB else code?.let(FallbackLanguages::audioFor) ?: audio,
            container = StreamContainer.PROGRESSIVE,
            alternates = streams.drop(1).map { stream ->
                StreamAlternate(
                    label = if (stream.resolution > 0) "${stream.resolution}p" else stream.format,
                    height = stream.resolution,
                    url = stream.url,
                )
            },
            subtitles = subtitles,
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
        val box = box()

        val rows = if (request.year != null) {
            box.search("$title ${request.year}")
        } else {
            box.search(title)
        }
        var row = matchRow(rows, title, request.year, request.isSeries)
        if (row == null && request.year != null) {
            // The year in the keyword can filter everything out on some hosts; retry title-only.
            row = matchRow(box.search(title), title, request.year, request.isSeries)
        }
        if (row == null) return null
        val detail = box.detail(row.detailPath)
            ?: throw ResolveException.Parse("MovieBox detail did not parse")
        val isSeries = request.isSeries ?: row.isSeries
            ?: (detail.seasons.isNotEmpty() || (detail.subjectType ?: 0) == 2)
        val (season, episode) = mapEpisode(detail, request, isSeries)
        val target = Target(row = row, detail = detail, isSeries = isSeries, season = season, episode = episode)
        putCached(targetCache, cacheKey, target)
        log("moviebox matched '$title' -> ${row.title} (${row.subjectId}) series=$isSeries se=$season ep=$episode")
        return target
    }

    private fun matchRow(
        rows: List<MovieBoxItem>,
        title: String,
        year: Int?,
        isSeries: Boolean?,
    ): MovieBoxItem? {
        var best: MovieBoxItem? = null
        var bestScore = Int.MIN_VALUE
        for (row in rows) {
            val score = FallbackMatch.score(
                candidateTitle = row.title,
                wantedTitle = title,
                candidateYear = FallbackMatch.yearIn(row.releaseDate),
                wantedYear = year,
                candidateIsSeries = row.isSeries,
                wantedIsSeries = isSeries,
            )
            if (score > bestScore) {
                bestScore = score
                best = row
            }
        }
        return best?.takeIf { FallbackMatch.isAcceptable(bestScore) }
    }

    private fun mapEpisode(
        detail: MovieBoxDetail,
        request: SourceRequest,
        isSeries: Boolean,
    ): Pair<Int, Int> {
        if (!isSeries) return 0 to 0
        val hintSeason = FallbackMatch.seasonFromTitle(request.episode.title)?.takeIf { it > 0 }
        val hintEpisode = FallbackMatch.episodeFromTitle(request.episode.title)?.takeIf { it > 0 }
        if (hintSeason != null) {
            return hintSeason to (hintEpisode ?: request.episode.number)
        }
        val seasons = detail.seasons.filter { it.number > 0 }.sortedBy { it.number }
        val number = request.episode.number.coerceAtLeast(1)
        if (seasons.isEmpty()) return 1 to number
        if (seasons.all { it.maxEpisode != null && it.maxEpisode > 0 }) {
            var consumed = 0
            for (season in seasons) {
                val length = season.maxEpisode ?: continue
                if (number <= consumed + length) {
                    return season.number to (number - consumed)
                }
                consumed += length
            }
        }
        return 1 to number
    }

    // ------------------------------------------------------------------ languages / stream choice

    private fun dubEntries(detail: MovieBoxDetail): List<MovieBoxDub> =
        detail.dubs.filter { it.type == null || it.type == 0 }.ifEmpty {
            // Some titles list only subtitle entries; treat the subject itself as one language.
            emptyList()
        }

    private fun dubCode(dub: MovieBoxDub): String? =
        FallbackLanguages.normalize(dub.lanCode)
            ?: FallbackLanguages.normalize(dub.lanName)

    private fun languagesOf(detail: MovieBoxDetail): List<ServerLanguage> {
        val dubs = dubEntries(detail)
        if (dubs.isEmpty()) {
            return listOf(
                ServerLanguage(
                    id = detail.subjectId.ifEmpty { "original" },
                    label = "Original",
                    audio = AudioTrack.SUB,
                    languageCode = "en",
                ),
            )
        }
        return dubs.mapNotNull { dub ->
            val code = dubCode(dub)
            val label = if (dub.original) "Original" else FallbackLanguages.label(dub.lanCode, dub.lanName)
            ServerLanguage(
                id = dub.subjectId,
                label = label,
                audio = if (dub.original) AudioTrack.SUB else FallbackLanguages.audioFor(code),
                languageCode = code,
            )
        }.distinctBy { it.id }
    }

    private fun chooseDub(
        dubs: List<MovieBoxDub>,
        audio: AudioTrack,
        languageId: String?,
    ): MovieBoxDub? {
        if (dubs.isEmpty()) return null
        val raw = languageId?.trim()?.takeIf { it.isNotEmpty() }
        if (raw != null) {
            dubs.firstOrNull { it.subjectId == raw }?.let { return it }
            val normalized = FallbackLanguages.normalize(raw)
            if (normalized != null) {
                dubs.firstOrNull { dubCode(it) == normalized }?.let { return it }
            }
            return when (wantsDub(raw, audio)) {
                false -> dubs.firstOrNull { it.original } ?: dubs.firstOrNull { dubCode(it) == "ja" }
                true -> dubs.firstOrNull { !it.original && dubCode(it) == "en" }
                    ?: dubs.firstOrNull { !it.original }
                null -> null
            }
        }
        return dubs.firstOrNull { it.original }
            ?: (if (audio == AudioTrack.DUB) dubs.firstOrNull { !it.original } else null)
            ?: dubs.firstOrNull()
    }

    /**
     * Real renditions only: promo/placeholder streams are dropped (see
     * [MovieBoxProtocol.isPromoStream]); a signed `urlprefix=` in `signCookie` is expanded into the
     * real manifest URL before filtering. `vipLocked` entries are used only when no free stream
     * exists.
     */
    internal fun pickStreams(play: MovieBoxPlay, subjectDuration: Long? = null): List<MovieBoxStream> {
        val real = play.streams.mapNotNull { MovieBoxProtocol.resolveStream(it, subjectDuration) }
        val free = real.filter { !it.vipLocked }
        val pool = free.ifEmpty { real }
        return pool
            .filter { it.url.isNotBlank() }
            .sortedWith(
                compareByDescending<MovieBoxStream> { it.resolution }
                    .thenByDescending { it.size ?: 0L },
            )
            .distinctBy { it.resolution }
    }

    // ------------------------------------------------------------------ plumbing

    private fun box(): MovieBoxClient {
        val apiValue = api().trim().trimEnd('/')
        val hostValue = host().trim()
        val refererValue = referer().trim()
        if (apiValue.isEmpty() || hostValue.isEmpty() || refererValue.isEmpty()) {
            throw ResolveException.NotFound("MovieBox is not configured")
        }
        val signature = "$apiValue|$hostValue|$refererValue"
        val existing = cachedClient
        if (existing != null && signature == clientSignature) return existing
        synchronized(this) {
            val again = cachedClient
            if (again != null && signature == clientSignature) return again
            val fresh = MovieBoxClient(
                // Dedicated plain client on purpose: the shared app client adds its generic
                // desktop-Chrome fingerprint headers (sec-ch-ua v124, sec-fetch-*) and a cookie
                // jar; h5-api.aoneroom.com answers 200 to that mix but silently omits the guest
                // JWT (`x-user`/Set-Cookie), which made every probe fail with "no guest token".
                // The BFF wants exactly the headers below and nothing else.
                client = plainClient,
                baseUrl = apiValue,
                host = hostValue,
                refererOrigin = refererValue,
                log = log,
            )
            cachedClient = fresh
            clientSignature = signature
            return fresh
        }
    }

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is MovieBoxException -> when (error.status) {
            401, 403 -> ResolveException.Blocked("MovieBox HTTP ${error.status}")
            404, 410 -> ResolveException.NotFound("MovieBox HTTP ${error.status}")
            else -> ResolveException.Network(error)
        }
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
        private const val TARGET_TTL_MS = 10 * 60 * 1000L
        private const val CACHE_MAX_ENTRIES = 64
    }
}
