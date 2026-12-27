package com.animo.app.data.repo

import com.animo.app.data.remote.provider.anivoflix.AnivoFlixEpisode
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixMediaSource
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixSeason
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.player.ResolveException
import com.animo.app.player.anivoflix.AnivoFlixPlayback
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

/**
 * Playback for the AnivoFlix catalogue (Hindi movies/dramas, its own band below the KissKH
 * catalogue).
 *
 * ## The chain
 * The catalogue document only says *that* a title exists; the episode documents say *how to play*
 * it. For one title the Firestore client reads `movies/{id}/seasons` and then each season's
 * `movies/{id}/seasons/{sid}/episodes`, where every episode carries an embed link
 * (`https://…/embed/<key>`). Those episode rows are written to Room with the embed link in
 * `subUrl`, so the detail screen shows a real list and play resolves [com.animo.app.player.anivoflix.AnivoFlixPlayback]
 * against that link.
 *
 * ## Track shape
 * Every episode is one file with one audio track. A `SUB` request is served it and labelled `SUB`;
 * a `DUB` request is served the same file, since the catalogue publishes no per-track alternates.
 *
 * ## Failure contract
 * `resolve` never throws; cancellation is the single exception. Missing seasons/episodes/links
 * become [ResolveException.NotFound] with a hostname-free message, a transport failure becomes
 * [ResolveException.Network].
 *
 * Plain JVM (no `android.*`), so the rules are unit-testable.
 *
 * @param media the Firestore subcollection reader.
 * @param playback resolves an episode's embed link into a progressive stream.
 * @param originOf the catalogue row's document id (`originUrl`), read lazily for the case where a
 *   row was written before the episode list was stored.
 */
class AnivoFlixStreamRepository(
    private val media: AnivoFlixMediaSource,
    private val playback: AnivoFlixPlayback,
    private val originOf: suspend (animeId: Int) -> String? = { null },
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val log: (String) -> Unit = {},
) : StreamRepository {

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
        if (!CatalogIds.isAnivoFlix(animeId)) {
            return Result.failure(IllegalArgumentException("not an anivoflix id: $animeId"))
        }
        if (audio == AudioTrack.DUB) {
            log("anivoflix publishes one track per episode; serving it for the dub request")
        }
        val link = episode.subUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: linkForNumber(animeId, episode.number)
            ?: return Result.failure(ResolveException.NotFound(AnivoFlixPlayback.NO_SOURCE_MESSAGE))

        return playback.resolve(link, AudioTrack.SUB).map { stream -> stream.copy(audio = AudioTrack.SUB) }
    }

    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = emptyList()

    override suspend fun invalidate(episodeId: Long) = Unit

    /**
     * Episode rows for one title, for `AnimeRepositoryImpl.ensureEpisodes`.
     *
     * Seasons are walked in `season_number` order and their episodes in `episode_number` order, then
     * numbered positionally `1..N` (a single-file movie has one row). Each row keeps the provider's
     * document id in `embedId` and its embed link in `subUrl`. Ids come from
     * [AnivoFlixIds.episodeId], so a second load upserts the same keys instead of duplicating.
     *
     * @param originUrl the row's key — the Firestore document id.
     */
    suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>> {
        if (!CatalogIds.isAnivoFlix(animeId)) {
            return Result.failure(IllegalArgumentException("not an anivoflix id: $animeId"))
        }
        val docId = originUrl.trim().trim('/')
        if (docId.isEmpty() || docId.contains('/')) {
            return Result.failure(ResolveException.NotFound("AnivoFlix title $animeId has no document id"))
        }
        return try {
            val seasons = media.seasons(docId).getOrElse { throw it }
            if (seasons.isEmpty()) {
                return Result.failure(ResolveException.NotFound(NO_EPISODES_MESSAGE))
            }
            val collected = ArrayList<AnivoFlixEpisode>()
            for (season in seasons.sortedWith(compareBy<AnivoFlixSeason> { it.number ?: Int.MAX_VALUE })) {
                val episodes = media.episodes(docId, season.id).getOrElse { throw it }
                collected += episodes.sortedWith(compareBy<AnivoFlixEpisode> { it.number ?: Int.MAX_VALUE })
            }
            if (collected.isEmpty()) {
                return Result.failure(ResolveException.NotFound(NO_EPISODES_MESSAGE))
            }
            val rows = AnivoFlixEpisodes.rows(animeId, collected, now())
            log("anivoflix doc=$docId: ${rows.size} episode rows")
            Result.success(rows)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: ResolveException) {
            Result.failure(error)
        } catch (error: IOException) {
            Result.failure(ResolveException.Network(error))
        } catch (error: Exception) {
            Result.failure(ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}"))
        }
    }

    /** Fallback for a row written before its episode list was stored: look the number up fresh. */
    private suspend fun linkForNumber(animeId: Int, number: Int): String? {
        val origin = originOf(animeId)?.takeIf { it.isNotBlank() } ?: return null
        val rows = episodes(animeId, origin).getOrNull().orEmpty()
        return rows.firstOrNull { it.number == number }?.subUrl?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val NO_EPISODES_MESSAGE = "No episodes published for this title"
    }
}

/** AnivoFlix document id space for episode keys. */
internal object AnivoFlixIds {

    /**
     * Episode primary key: `-(|animeId| * 1000 + number)`. AnivoFlix ids live in
     * `-1_899_999_999 … -1_890_000_000`, so the episode keys sit above the KissKH episode ids and
     * never collide with another catalogue's.
     */
    fun episodeId(animeId: Int, number: Int): Long {
        val series = abs(animeId.toLong())
        val slot = number.coerceIn(1, (EPISODE_BLOCK - 1).toInt()).toLong()
        return -(series * EPISODE_BLOCK + slot)
    }

    private const val EPISODE_BLOCK = 1_000L
}

/** AnivoFlix episode documents → catalogue episode rows. Pure, so numbering is testable on its own. */
internal object AnivoFlixEpisodes {

    fun rows(animeId: Int, episodes: List<AnivoFlixEpisode>, nowEpochSeconds: Long): List<Episode> =
        episodes.mapIndexed { index, source ->
            val number = index + 1
            Episode(
                id = AnivoFlixIds.episodeId(animeId, number),
                animeId = animeId,
                number = number,
                title = source.title.ifBlank { "Episode $number" },
                embedId = source.id,
                subUrl = source.playUrl.takeIf { it.isNotBlank() },
                dubUrl = null,
                updatedAtEpoch = nowEpochSeconds,
            )
        }
}
