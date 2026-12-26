package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.Normalize
import com.animo.app.data.remote.provider.cinemeta.CinemetaMeta
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers

/**
 * Cinemeta record → `anime` row.
 *
 * Kept out of [CinemetaSyncer] so the mapping is a pure function and every rule is testable against
 * a fixture without a database, a coroutine or a network.
 *
 * ## What a record fills
 * Catalog rows carry title, year, poster, background, description, cast/director/writer, genres,
 * IMDb rating, runtime and `moviedb_id`; the meta endpoint adds the episode list and status. The
 * row stores the TMDB id ([AnimeEntity.tmdbId]) and IMDb id ([AnimeEntity.imdbId]) so the
 * TMDB-keyed stream providers can resolve directly instead of title-matching.
 *
 * ## What is carried forward
 * [previous] is the stored row's state. `detailFetchedAt` and `episodeCount` belong to the detail
 * pass, so a catalog upsert must not reset them — the same rule the other catalogues follow.
 */
internal object CinemetaRows {

    /** Value of `anime.source` for this catalogue. Never blank, so a row says where it came from. */
    const val SOURCE = "cinemeta"

    private const val TYPE_MOVIE = "Movie"
    private const val TYPE_TV = "TV"

    /** Stable catalogue key: `"movie/tt0137523"` / `"series/tt4574334"`. */
    fun keyOf(meta: CinemetaMeta): String = "${meta.kind}/${meta.imdbId}"

    fun row(
        meta: CinemetaMeta,
        previous: SlugStamp?,
        now: Long,
    ): AnimeEntity {
        val key = keyOf(meta)
        val id = CatalogIds.forCinemetaKey(key)
        val title = Normalize.cleanText(meta.name).ifEmpty { meta.imdbId }
        val kind = if (meta.isSeries) TYPE_TV else TYPE_MOVIE

        // A film is one playable entry; a series' episode count is whatever the detail pass learned.
        val listedEpisodes = if (meta.isSeries) 0 else 1
        val episodeCount = maxOf(previous?.episodeCount ?: 0, listedEpisodes)
        val contentKind = if (meta.isSeries) ContentKind.SERIES else ContentKind.MOVIE

        return AnimeEntity(
            id = id,
            title = title,
            alternative = "",
            titles = "",
            native = "",
            slug = meta.imdbId,
            rating = "",
            ratingNorm = "",
            poster = meta.poster,
            isDub = null,
            isSub = null,
            description = meta.description,
            aired = meta.releaseInfo,
            season = "",
            seasonNorm = "",
            year = meta.year,
            duration = meta.runtime,
            status = statusOf(meta.status),
            statusNorm = Normalize.normalizeStatus(statusOf(meta.status)),
            score = meta.imdbRating.toDoubleOrNull(),
            malId = null,
            episodesDeclared = null,
            episodeCount = episodeCount,
            aniId = null,
            source = SOURCE,
            sId = 0L,
            backgroundImage = meta.background,
            genres = Normalize.joinCsv(meta.genres),
            studios = "",
            producers = "",
            type = kind,
            updatedAt = "",
            updatedAtEpoch = now,
            nextAirAt = null,
            nextAirEp = null,
            detailFetchedAt = previous?.detailFetchedAt,
            // Host-relative key: the meta endpoint rebuilds the URL from the current base, so a
            // row survives a base change.
            originUrl = key,
            providerId = Providers.CINEMETA,
            contentKind = contentKind.name,
            // Cinemeta states no language; null keeps the row out of language filters instead of
            // guessing one.
            language = null,
            tmdbId = meta.tmdbId,
            imdbId = meta.imdbId,
        )
    }

    /** Cinemeta's `Continuing`/`Ended` → the app's status vocabulary before normalising. */
    private fun statusOf(raw: String): String = when (raw.trim().lowercase()) {
        "continuing" -> "airing"
        "ended" -> "finished"
        else -> raw
    }
}
