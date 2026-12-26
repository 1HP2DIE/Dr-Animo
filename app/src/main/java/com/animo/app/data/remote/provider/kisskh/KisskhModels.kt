package com.animo.app.data.remote.provider.kisskh

/**
 * One card from the drama listing or search response.
 *
 * The listing endpoint publishes only `id`, `title`, `thumbnail`, `episodesCount`, `label` and
 * `favoriteID`. Everything else (`country`, `status`, `type`, `releaseDate`, `episodes`) lives on
 * the per-title detail endpoint ([KisskhDetail]), so a catalogue row built from a card leaves those
 * columns empty instead of guessing them.
 */
data class KisskhCard(
    val id: Int,
    val title: String,
    val poster: String = "",
    val episodesCount: Int = 0,
    val label: String = "",
)

/**
 * One listing page. `totalCount`/`pageSize` come from the response body so the walker can recognise
 * the last page without hardcoding a page count that changes whenever the catalogue grows.
 */
data class KisskhPage(
    val page: Int,
    val cards: List<KisskhCard>,
    val totalCount: Int = 0,
    val pageSize: Int = 0,
) {
    val isEmpty: Boolean get() = cards.isEmpty()

    /** True when the response metadata says a further page exists (or when metadata is absent). */
    val hasNext: Boolean
        get() = when {
            cards.isEmpty() -> false
            totalCount > 0 && pageSize > 0 -> page * pageSize < totalCount
            else -> true
        }
}

/** One episode entry on the detail response (`{id, number, sub}`). `number` may be fractional. */
data class KisskhEpisode(
    val id: Long? = null,
    val number: Double = 0.0,
    val sub: Int = 0,
)

/**
 * One drama detail response, flattened and cleaned.
 *
 * `year` is parsed from `releaseDate` (`"2024-03-09T23:18:28"` → 2024). Empty strings mean the
 * provider did not publish the field, never a fabricated default.
 */
data class KisskhDetail(
    val id: Int,
    val title: String,
    val poster: String = "",
    val country: String = "",
    val status: String = "",
    val type: String = "",
    val releaseDate: String = "",
    val year: Int? = null,
    val description: String = "",
    val episodesCount: Int = 0,
    val episodes: List<KisskhEpisode> = emptyList(),
)
