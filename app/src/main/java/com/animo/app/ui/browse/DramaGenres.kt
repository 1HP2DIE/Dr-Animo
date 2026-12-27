package com.animo.app.ui.browse

/**
 * The drama-genre shortcuts the Home row offers, in render order.
 *
 * Genres are only ever offered when the catalogue actually holds them ([present] filters against the
 * live facet list), so a genre whose rows have not been enriched yet simply does not appear instead
 * of opening an empty grid. The list covers what the drama catalogues publish once their metadata
 * is backfilled (IMDb/Cinemeta genres) plus the existing anime vocabulary for the crossover titles.
 */
object DramaGenres {

    /** Preferred order of the shortcuts; matching is case-insensitive and keeps the facet casing. */
    val SHORTCUTS: List<String> = listOf(
        "Romance", "Thriller", "Crime", "Mystery", "Historical", "Fantasy",
        "Comedy", "Action", "Family", "War", "Biography", "Musical",
        "Documentary", "Boys Love", "Girls Love",
    )

    /** Shortcuts that exist in [facets], in [SHORTCUTS] order, using the catalogue's own spelling. */
    fun present(facets: List<String>): List<String> {
        val byLower = facets.associateBy { it.trim().lowercase() }
        return SHORTCUTS.mapNotNull { wanted -> byLower[wanted.lowercase()] }
    }
}
