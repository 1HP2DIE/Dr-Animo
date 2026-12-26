package com.animo.app.data.repo

import com.animo.app.data.remote.provider.cinemeta.CinemetaMeta
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.player.ResolveException
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Playback for the Cinemeta catalogue — the TMDB-keyed movie/TV band below MovieLink.
 *
 * ## The chain
 * Cinemeta is metadata only: a row carries the TMDB id and IMDb id, and the streams come from the
 * configured fallback servers (Vidly, VixSrc, VidZee, VidNest, Castle, NetMirror, MovieBox). Because the
 * row already knows its TMDB id, [SourceRequest.tmdbId] is filled in and the TMDB-keyed sources
 * skip the title → IMDb → Cinemeta lookup chain entirely.
 *
 * ## Episodes
 * There is no episode API: the list is the title's Cinemeta meta (`videos[]`). A film is one
 * playable entry; a series' episodes are numbered positionally (1…N) with the true
 * `S{season} · Ep {episode}` kept in the title, which is what the fallback sources parse back into
 * a season/episode pair.
 *
 * ## Failure contract
 * `resolve` never throws; cancellation is the single exception. Every other error is mapped onto
 * [ResolveException] so the caller's fallback order moves on. Plain JVM (no `android.*`).
 *
 * @param fallbacks numbered servers in try order; empty when no stream source is provisioned.
 * @param rowOf catalogue row facts for an id (title, year, shape, TMDB/IMDb ids, page key).
 * @param metaOf Cinemeta meta lookup, used only to build the episode list.
 * @param probeTimeoutMs how long the server menu waits for any one fallback's language probe.
 */
class CinemetaStreamRepository(
    private val fallbacks: List<FallbackStreamSource>,
    private val rowOf: suspend (animeId: Int) -> CinemetaRow?,
    private val metaOf: suspend (kind: String, imdbId: String) -> CinemetaMeta?,
    private val probeTimeoutMs: Long = PROBE_TIMEOUT_MS,
    private val log: (String) -> Unit = {},
) : StreamRepository {

    /** Catalogue facts a [SourceRequest] needs; read lazily so this layer never touches Room. */
    data class CinemetaRow(
        val title: String,
        val year: Int?,
        val isSeries: Boolean,
        val tmdbId: Int?,
        val imdbId: String?,
        val originUrl: String,
    )

    // ------------------------------------------------------------------ StreamRepository

    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = coroutineScope {
        if (!CatalogIds.isCinemeta(animeId)) return@coroutineScope emptyList()
        val row = rowOf(animeId) ?: return@coroutineScope emptyList()
        val request = requestOf(row, episode)
        fallbacks.map { source ->
            async {
                val languages = withTimeoutOrNull(probeTimeoutMs) {
                    runCatching { source.languages(request) }.getOrNull()
                }.orEmpty()
                ServerOption(
                    server = source.server,
                    languages = languages,
                    probed = true,
                    reachable = languages.isNotEmpty(),
                )
            }
        }.awaitAll()
    }

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
    ): Result<PlayableStream> = resolve(animeId, episode, audio, server = null, languageId = null)

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
        server: StreamServer?,
        languageId: String?,
    ): Result<PlayableStream> {
        if (!CatalogIds.isCinemeta(animeId)) {
            return Result.failure(IllegalArgumentException("not a cinemeta id: $animeId"))
        }
        val row = runCatching { rowOf(animeId) }.getOrNull()
            ?: return Result.failure(ResolveException.NotFound("no Cinemeta title with id $animeId"))
        val request = requestOf(row, episode)

        val all = fallbacks.map { it.server }
        val order = if (server == null || server !in all) all else listOf(server) + (all - server)
        var last: Result<PlayableStream>? = null
        for (candidate in order) {
            val source = fallbacks.firstOrNull { it.server == candidate } ?: continue
            val attempt = try {
                source.resolve(request, audio, languageId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(classify(error))
            }
            if (attempt.isSuccess) {
                val stream = attempt.getOrThrow()
                log("cinemeta resolved ep${episode.id} via $candidate ${stream.container} ${stream.masterUrl.take(48)}")
                return Result.success(stream.copy(server = candidate))
            }
            last = attempt
        }
        val failure = last
            ?: Result.failure(ResolveException.NotFound("no Cinemeta server available"))
        log("cinemeta failed ep${episode.id}: ${failure.exceptionOrNull()?.message}")
        return failure
    }

    override suspend fun invalidate(episodeId: Long) {
        // Fallback sources own their caches; nothing is cached here.
    }

    // ------------------------------------------------------------------ catalogue

    /**
     * Episode rows for one Cinemeta title, for `AnimeRepositoryImpl.ensureEpisodes`.
     *
     * @param originUrl the row's page key (`"movie/tt…"` / `"series/tt…"`).
     */
    suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>> {
        if (!CatalogIds.isCinemeta(animeId)) {
            return Result.failure(IllegalArgumentException("not a cinemeta id: $animeId"))
        }
        val key = originUrl.trim().trim('/')
        val kind = key.substringBefore('/')
        val imdbId = key.substringAfter('/', "")
        if (imdbId.isBlank()) {
            return Result.failure(ResolveException.NotFound("Cinemeta title $animeId has no page key"))
        }
        return try {
            val meta = metaOf(kind, imdbId)
                ?: return Result.failure(ResolveException.NotFound("Cinemeta meta unavailable for $key"))
            val rows = CinemetaEpisodes.rows(animeId, meta, System.currentTimeMillis() / 1000L)
            if (rows.isEmpty()) {
                log("$key published no playable episode")
                Result.failure(ResolveException.NotFound("$key published no playable episode"))
            } else {
                log("$key: ${rows.size} episode rows")
                Result.success(rows)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(classify(error))
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun requestOf(row: CinemetaRow, episode: Episode): SourceRequest = SourceRequest(
        episode = episode,
        anilistId = null,
        titles = listOfNotNull(row.title.trim().takeIf { it.isNotEmpty() }),
        year = row.year,
        isSeries = row.isSeries,
        tmdbId = row.tmdbId,
        imdbId = row.imdbId,
    )

    internal fun classify(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private companion object {
        const val PROBE_TIMEOUT_MS = 6_000L
    }
}

/** The Cinemeta id space and its episode keys. */
internal object CinemetaIds {

    fun isCinemeta(id: Int): Boolean = CatalogIds.isCinemeta(id)

    /**
     * Episode primary key: `-(|animeId| * 1000 + number)` — the same block scheme MovieLink and
     * Hindi use, and it stays clear of every other id space:
     *
     *  - original-catalogue ids are positive;
     *  - Hindi: `|animeId| <= 1_999_999_999` → `|id| <= 1_999_999_999_999`;
     *  - MovieLink: `|animeId| >= 2_000_000_001` → `|id| >= 2_000_000_001_001`;
     *  - Cinemeta: `|animeId| >= 2_100_000_001` → `|id| >= 2_100_000_001_001`.
     */
    fun episodeId(animeId: Int, number: Int): Long {
        val series = abs(animeId.toLong())
        val slot = number.coerceIn(1, (EPISODE_BLOCK - 1).toInt()).toLong()
        return -(series * EPISODE_BLOCK + slot)
    }

    private const val EPISODE_BLOCK = 1_000L
}

/** Cinemeta meta → catalogue episode rows. Pure, so the numbering rules are testable on their own. */
internal object CinemetaEpisodes {

    fun rows(animeId: Int, meta: CinemetaMeta, nowEpochSeconds: Long): List<Episode> {
        if (!meta.isSeries) {
            return listOf(
                Episode(
                    id = CinemetaIds.episodeId(animeId, 1),
                    animeId = animeId,
                    number = 1,
                    title = meta.runtime.trim().ifEmpty { "Movie" },
                    embedId = meta.imdbId,
                    subUrl = null,
                    dubUrl = null,
                    updatedAtEpoch = nowEpochSeconds,
                ),
            )
        }
        val videos = meta.videos
            .filter { it.season >= 1 }
            .sortedWith(compareBy({ it.season }, { it.episode }))
        return videos.mapIndexed { index, video ->
            val number = index + 1
            val label = buildString {
                append("S").append(video.season).append(" · Ep ").append(video.episode)
                if (video.name.isNotBlank()) append(" · ").append(video.name)
            }
            Episode(
                id = CinemetaIds.episodeId(animeId, number),
                animeId = animeId,
                number = number,
                title = label,
                embedId = video.id,
                subUrl = null,
                dubUrl = null,
                updatedAtEpoch = nowEpochSeconds,
            )
        }
    }
}
