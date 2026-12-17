package com.animo.app.domain.model

/**
 * A resolved TMDB identity for a catalogue row: the numeric TMDB id plus which half of TMDB owns
 * it, because movie ids and TV ids live in separate spaces. [imdbId] is carried along when the
 * resolver saw one, for endpoints (intro segments, subtitles) that key on IMDb instead.
 */
data class TmdbRef(
    val id: Int,
    val isSeries: Boolean,
    val imdbId: String? = null,
)
