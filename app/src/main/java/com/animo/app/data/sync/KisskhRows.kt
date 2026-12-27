package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.Normalize
import com.animo.app.data.remote.provider.kisskh.KisskhCard
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers

/**
 * KissKH listing card → `anime` row.
 *
 * Kept out of [KisskhSyncer] so the mapping is a pure function and every rule is testable without
 * a database, a coroutine or a network.
 *
 * ## What a card fills, and what it cannot
 * The listing card publishes `id`, `title`, `thumbnail` and `episodesCount` — no country, status,
 * description or genres (those are on the per-title detail endpoint, fetched only when a viewer
 * opens the title). A year is taken from a trailing `(YYYY)` in the title (`"Hidden Love (2023)"`)
 * because that is the only year the listing gives; an absent year stays `null` rather than being
 * guessed, and the detail endpoint's `releaseDate` is the authoritative source when it is fetched.
 *
 * ## What is carried forward
 * [previous] is the stored row's state. `detailFetchedAt` and a larger known `episodeCount` belong
 * to the detail pass and must survive a listing upsert — the same rule the other catalogues follow.
 * Genres, language and description are written later by the title-metadata backfill (IMDb +
 * Cinemeta) and also ride through [keepingEnrichment], so a re-listing never erases them.
 */
internal object KisskhRows {

    /** Value of `anime.source` for this catalogue. Never blank, so a row says where it came from. */
    const val SOURCE = "kisskh"

    private const val TYPE_TV = "TV"
    private const val TYPE_MOVIE = "Movie"
    private const val ORIGIN_PREFIX = "drama/"

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100

    private val YEAR_IN_TITLE = Regex("""\((19\d{2}|20\d{2}|21\d{2})\)\s*$""")

    /**
     * Unique slug across every catalogue. The provider id is the whole key, so the prefix keeps it
     * disjoint from a same-shaped slug in another catalogue (`anime.slug` is globally unique).
     */
    fun slugOf(card: KisskhCard): String = "kisskh-${card.id}"

    /** Stable page key stored in `originUrl`: `"drama/<id>"`, host-independent. */
    fun originOf(card: KisskhCard): String = "$ORIGIN_PREFIX${card.id}"

    /** Year printed at the end of a title, e.g. `"Hidden Love (2023)"` → 2023. */
    fun yearOf(title: String): Int? =
        YEAR_IN_TITLE.find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?.takeIf { it in MIN_YEAR..MAX_YEAR }

    /**
     * One row. [poster] is already absolute; [previous] is the stored state for this id, or `null`
     * for a new title.
     */
    fun row(
        card: KisskhCard,
        previous: SlugStamp?,
        poster: String,
        now: Long,
    ): AnimeEntity {
        val id = CatalogIds.forKisskhDrama(card.id)
        val title = Normalize.cleanText(card.title).ifEmpty { "Drama #${card.id}" }
        val listedEpisodes = card.episodesCount.coerceAtLeast(0)
        val episodeCount = maxOf(previous?.episodeCount ?: 0, listedEpisodes)
        val contentKind = ContentKind.SERIES

        return AnimeEntity(
            id = id,
            title = title,
            alternative = "",
            titles = "",
            native = "",
            slug = slugOf(card),
            rating = "",
            ratingNorm = "",
            poster = poster,
            isDub = null,
            isSub = null,
            description = "",
            aired = "",
            season = "",
            seasonNorm = "",
            year = yearOf(title),
            duration = "",
            status = "",
            statusNorm = "",
            score = null,
            malId = null,
            episodesDeclared = listedEpisodes.takeIf { it > 0 },
            episodeCount = episodeCount,
            aniId = null,
            source = SOURCE,
            sId = 0L,
            backgroundImage = "",
            genres = "",
            studios = "",
            producers = "",
            type = if (contentKind == ContentKind.MOVIE) TYPE_MOVIE else TYPE_TV,
            updatedAt = "",
            updatedAtEpoch = now,
            nextAirAt = null,
            nextAirEp = null,
            detailFetchedAt = previous?.detailFetchedAt,
            originUrl = originOf(card),
            providerId = Providers.KISSKH,
            contentKind = contentKind.name,
            // The catalogue spans several countries and does not state a per-row language. The
            // metadata backfill fills language (from the production country) and genres later; a
            // null here simply means "not stated yet", never a guess.
            language = null,
        ).keepingEnrichment(previous)
    }
}
