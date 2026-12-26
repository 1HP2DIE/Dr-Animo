package com.animo.app.data.repo

import com.animo.app.data.remote.provider.kisskh.KisskhDetail
import com.animo.app.data.remote.provider.kisskh.KisskhEpisode
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.player.ResolveException
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

/**
 * Playback seam for the KissKH drama catalogue — catalogue only.
 *
 * ## Why playback always fails here
 * The drama catalogue API is open, but the playback endpoint answers 403 without a per-episode
 * `kkey` that the site produces only inside an obfuscated browser script. There is no native way to
 * mint one, so this repository never invents a stream: [resolve] returns a typed
 * [ResolveException.NotFound] with a clear message, which the player already renders as its normal
 * error card. Episodes still exist as real catalogue rows (from the detail endpoint), so the detail
 * screen is browsable and never crashes.
 *
 * Plain JVM (no `android.*`), so the rules are unit-testable.
 *
 * @param detailOf detail lookup for the drama id parsed out of `originUrl`.
 */
class KisskhStreamRepository(
    private val detailOf: suspend (Int) -> KisskhDetail?,
    private val log: (String) -> Unit = {},
) : StreamRepository {

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
    ): Result<PlayableStream> = Result.failure(ResolveException.NotFound(NO_SOURCE_MESSAGE))

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
        server: StreamServer?,
        languageId: String?,
    ): Result<PlayableStream> = Result.failure(ResolveException.NotFound(NO_SOURCE_MESSAGE))

    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = emptyList()

    override suspend fun invalidate(episodeId: Long) {
        // Nothing is cached here.
    }

    /**
     * Episode rows for one drama, for `AnimeRepositoryImpl.ensureEpisodes`.
     *
     * The rows carry the provider's real episode metadata (`embedId` = episode id) but no stream
     * URL: no link exists until a `kkey` is obtainable. Ids are derived from
     * `(animeId, positional number)` by [KisskhIds.episodeId], so a second load upserts the same
     * keys instead of duplicating the list.
     *
     * @param originUrl the row's key (`"drama/<id>"`).
     */
    suspend fun episodes(animeId: Int, originUrl: String): Result<List<Episode>> {
        if (!CatalogIds.isKisskh(animeId)) {
            return Result.failure(IllegalArgumentException("not a kisskh id: $animeId"))
        }
        val dramaId = KisskhIds.dramaIdOf(originUrl)
            ?: return Result.failure(ResolveException.NotFound("KissKH title $animeId has no drama key"))

        return try {
            val detail = detailOf(dramaId)
                ?: return Result.failure(ResolveException.NotFound("KissKH drama $dramaId is unavailable"))
            val rows = KisskhEpisodes.rows(animeId, detail.episodes, System.currentTimeMillis() / 1000L)
            if (rows.isEmpty()) {
                log("kisskh drama $dramaId published no episodes")
                Result.failure(ResolveException.NotFound("KissKH drama $dramaId published no episodes"))
            } else {
                log("kisskh drama $dramaId: ${rows.size} episode rows")
                Result.success(rows)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: IOException) {
            Result.failure(ResolveException.Network(error))
        } catch (error: Exception) {
            Result.failure(ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}"))
        }
    }

    companion object {
        /** Honest, hostname-free message shown by the player's standard error card. */
        const val NO_SOURCE_MESSAGE = "No source available for this drama"
    }
}

/** The KissKH id space and its origin/episode keys. */
internal object KisskhIds {

    fun isKisskh(id: Int): Boolean = CatalogIds.isKisskh(id)

    /**
     * Drama id out of a stored `originUrl`: accepts `"drama/8714"`, a bare `"8714"`, or a full
     * detail URL; `null` when no positive numeric id is present.
     */
    fun dramaIdOf(originUrl: String?): Int? {
        val raw = originUrl?.trim()?.trim('/').orEmpty()
        if (raw.isEmpty()) return null
        val tail = raw.substringAfterLast('/').substringBefore('?').substringBefore('#')
        return tail.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * Episode primary key: `-(|animeId| * 1000 + number)` — the same block scheme the other
     * negative catalogues use. KissKH ids live in `-1_999_999_999 … -1_900_000_000`, above the Hindi
     * bands, so the resulting episode ids sit above Hindi episode ids and never collide.
     */
    fun episodeId(animeId: Int, number: Int): Long {
        val series = abs(animeId.toLong())
        val slot = number.coerceIn(1, (EPISODE_BLOCK - 1).toInt()).toLong()
        return -(series * EPISODE_BLOCK + slot)
    }

    private const val EPISODE_BLOCK = 1_000L
}

/** KissKH detail episodes → catalogue episode rows. Pure, so numbering is testable on its own. */
internal object KisskhEpisodes {

    fun rows(animeId: Int, episodes: List<KisskhEpisode>, nowEpochSeconds: Long): List<Episode> {
        val ordered = episodes.sortedBy { it.number }
        return ordered.mapIndexed { index, source ->
            val number = index + 1
            Episode(
                id = KisskhIds.episodeId(animeId, number),
                animeId = animeId,
                number = number,
                title = labelOf(source.number),
                embedId = source.id?.toString().orEmpty(),
                // No stream URL is written: playback has no native source (see NO_SOURCE_MESSAGE).
                subUrl = null,
                dubUrl = null,
                updatedAtEpoch = nowEpochSeconds,
            )
        }
    }

    /** `16.0` → `Episode 16`; `16.2` → `Episode 16.2` (special episodes keep their fractional label). */
    fun labelOf(number: Double): String =
        if (number % 1.0 == 0.0) "Episode ${number.toInt()}" else "Episode $number"
}
