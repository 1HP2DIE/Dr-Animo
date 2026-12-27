package com.animo.app.data.remote.provider.cinemeta

/**
 * One episode entry from a Cinemeta series meta (`videos[]`).
 *
 * `id` is `tt<series>:<season>:<episode>`; `season` 0 holds specials and is kept separate from the
 * numbered seasons so the episode grid does not mix them into the main run.
 */
data class CinemetaVideo(
    val id: String,
    val season: Int,
    val episode: Int,
    val name: String,
    val overview: String,
    val thumbnail: String,
    val released: String,
    val rating: String,
)

/**
 * One movie/series record from Cinemeta (Stremio's official metadata addon).
 *
 * The same shape is returned by catalog rows (`metas[]`, no `videos`) and by the per-title meta
 * endpoint (`meta`, with `videos[]`). [tmdbId] is the `moviedb_id` field — the key the TMDB-keyed
 * stream providers (VidZee, VidNest, Vidly) need, which is why this catalogue exists.
 */
data class CinemetaMeta(
    val imdbId: String,
    /** `"movie"` or `"series"`. */
    val type: String,
    val name: String,
    val year: Int?,
    val releaseInfo: String,
    val description: String,
    val poster: String,
    val background: String,
    val genres: List<String>,
    val cast: List<String>,
    val director: List<String>,
    val writer: List<String>,
    val imdbRating: String,
    val runtime: String,
    val status: String,
    val tmdbId: Int?,
    val slug: String,
    val videos: List<CinemetaVideo>,
    /**
     * Production country(s) as published (`"South Korea"`, `"Japan"`, `"India"`). Empty when the
     * meta does not state one; used to derive the language of origin for drama rows.
     */
    val country: String = "",
) {
    val isSeries: Boolean get() = type.equals("series", ignoreCase = true)

    /** `"movie"` / `"series"` — the path segment Cinemeta uses for meta lookups. */
    val kind: String get() = if (isSeries) "series" else "movie"
}

/** One catalog page: up to 50 records plus whether a further `skip` page exists. */
data class CinemetaPage(
    val metas: List<CinemetaMeta>,
    val hasNext: Boolean,
)
