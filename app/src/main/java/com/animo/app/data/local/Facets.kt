package com.animo.app.data.local

import com.animo.app.data.remote.Normalize
import com.animo.app.domain.model.FilterFacets

/**
 * The five columns the filter sheet is built from — one row per catalog title.
 *
 * A single projection (rather than a `DISTINCT` query per facet) because every facet is a function
 * of the same table: one scan, one invalidation reaction, and the CSV split happens in Kotlin where
 * [Normalize.splitCsv] already lives.
 */
data class FacetRow(
    val genres: String,
    val year: Int?,
    val type: String,
    val statusNorm: String,
    val titleNorm: String,
)

/**
 * Folds catalog rows into the facet lists the filter sheet renders.
 *
 * Everything here is derived from what is actually in the catalogue, so a facet can never offer a
 * value that returns zero rows. Sorting is part of the contract:
 *  - genres alphabetically (case-insensitive, first-seen casing wins so `Sci-Fi` stays `Sci-Fi`)
 *  - years newest first
 *  - letters ascending, so an A–Z strip renders left to right
 *
 * Statuses are translated to the three values [com.animo.app.domain.model.Filters.status] accepts —
 * raw API spellings never reach the UI.
 */
/**
 * Genre vocabulary the catalogue is allowed to offer.
 *
 * Measured on the real 12,377-row table: 65 distinct values, of which several are **not genres at
 * all** — `Crunchyroll` (33 rows), `Doraemon` (12), `Ancient Magus`, `Ben 10`, `Beyblade`,
 * `Detective Conan`, `DuckTales`, `English`, `Hindi`, `unknown`. They come from the upstream CSV
 * being polluted with studio/franchise/language names, and they were showing up as filter chips.
 * A closed vocabulary is the only rule that keeps them out without hardcoding each one.
 */
internal val KnownGenres: Set<String> = setOf(
    "action", "action & adventure", "adventure", "animation", "avant garde", "award winning",
    "biography", "boys love", "cars", "comedy", "crime", "dementia", "demons", "documentary",
    "drama", "ecchi", "erotica", "family", "fantasy", "film noir", "game", "game show", "gourmet",
    "girls love", "gore", "harem", "hentai", "historical", "horror", "isekai", "iyashikei",
    "josei", "kids", "magic", "mahou shoujo", "martial arts", "mecha", "military", "music",
    "musical", "mystery", "mythology", "news", "parody", "police", "psychological", "reality",
    "reincarnation", "romance", "samurai", "school", "sci-fi", "sci-fi & fantasy", "seinen",
    "short", "shoujo", "shoujo ai", "shounen", "shounen ai", "slice of life", "soap", "space",
    "sports", "strategy game", "super power", "supernatural", "survival", "suspense", "talk show",
    "thriller", "time travel", "vampire", "war", "western",
)

/**
 * Canonical spelling of one genre token, or `null` when it is not in [KnownGenres].
 *
 * The metadata bridges (IMDb/Cinemeta) spell a few genres the way IMDb does — `History`, `Sport`,
 * `Film-Noir`, `Reality-TV` — while the anime catalogue says `Historical`, `Sports`, `Film Noir`.
 * Mapping them here keeps one chip per genre instead of two near-duplicates, and every mapping is a
 * real genre name so nothing outside the closed vocabulary can sneak back in.
 */
internal fun canonicalGenre(raw: String): String? {
    val cleaned = Normalize.cleanText(raw)
    if (cleaned.isEmpty()) return null
    val mapped = when (cleaned.lowercase()) {
        "history" -> "Historical"
        "sport" -> "Sports"
        "film-noir", "film noir" -> "Film Noir"
        "reality-tv" -> "Reality"
        "talk-show" -> "Talk Show"
        "game-show" -> "Game Show"
        "life" -> null
        else -> cleaned
    } ?: return null
    return if (mapped.lowercase() in KnownGenres) mapped else null
}

fun filterFacetsOf(rows: List<FacetRow>): FilterFacets {
    if (rows.isEmpty()) return FilterFacets()

    val genres = LinkedHashMap<String, String>()
    val years = LinkedHashSet<Int>()
    val types = LinkedHashSet<String>()
    val statuses = LinkedHashSet<String>()
    val letters = LinkedHashSet<Char>()

    for (row in rows) {
        for (genre in Normalize.splitCsv(row.genres)) {
            // Only the closed vocabulary: the raw column carries studio, franchise and language
            // names next to real genres (see [KnownGenres]).
            val canonical = canonicalGenre(genre) ?: continue
            genres.putIfAbsent(canonical.lowercase(), canonical)
        }
        row.year?.let(years::add)
        Normalize.normalizeType(row.type)?.let(types::add)
        statusLabel(row.statusNorm)?.let(statuses::add)
        row.titleNorm.firstOrNull()?.uppercaseChar()?.let(letters::add)
    }

    return FilterFacets(
        genres = genres.values.sortedBy { it.lowercase() },
        years = years.sortedDescending(),
        types = types.sorted(),
        statuses = statuses.sorted(),
        letters = letters.sorted(),
    )
}

/** Stored `statusNorm` -> the domain value, which is also what `Filters.status` round-trips through. */
private fun statusLabel(statusNorm: String): String? = when (statusNorm) {
    "currently_airing" -> "airing"
    "finished_airing" -> "finished"
    "not_yet_aired" -> "upcoming"
    else -> null
}
