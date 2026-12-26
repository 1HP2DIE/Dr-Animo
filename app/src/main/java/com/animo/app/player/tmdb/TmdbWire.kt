package com.animo.app.player.tmdb

import com.animo.app.player.fallback.FallbackMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the keyless TMDB-id bridges (`research/TMDB_FREE.md`, live-verified
 * 2026-12-17): IMDb suggestion JSON → `tt` id, Cinemeta meta → `moviedb_id`, ani.zip mappings →
 * TMDB/IMDb ids, Wikidata search + SPARQL claims.
 *
 * No HTTP and no Android here, so every response shape can be unit-tested from fixtures.
 */
object TmdbWire {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /** One entry of the IMDb suggestion list (`d[]`). */
    data class Suggestion(
        val imdbId: String,
        val title: String,
        val qid: String?,
        val year: Int?,
        /** IMDb's own poster URL (`i.imageUrl`) when the suggestion carries one. */
        val poster: String? = null,
    ) {
        /** IMDb `qid` → media kind; `null` when the entry is neither a film nor a series. */
        val isSeries: Boolean? get() = seriesOfQid(qid)
    }

    /** `mappings` object of `api.ani.zip/mappings?anilist_id=…`. */
    data class AniZipMapping(
        val tmdbId: Int?,
        val imdbId: String?,
        val isSeries: Boolean?,
        /** The mapping's own AniList id, echoed back when present. */
        val anilistId: Int? = null,
        /** The mapping's MAL id — used to reject a mapping for the wrong row. */
        val malId: Int? = null,
    )

    data class WikidataEntity(
        val qid: String,
        val label: String,
        val description: String?,
    )

    data class WikidataClaims(
        val imdbId: String?,
        val movieTmdbId: Int?,
        val tvTmdbId: Int?,
    )

    private fun parseObject(body: String): JsonObject? =
        runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.int(key: String): Int? = str(key)?.toIntOrNull()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    /** `movie`/`tvMovie`/`video` → film, `tvSeries`/`tvMiniSeries`/`tvSpecial` → series. */
    fun seriesOfQid(qid: String?): Boolean? = when (qid?.trim()?.lowercase()) {
        "movie", "tvmovie", "video" -> false
        "tvseries", "tvminiseries", "tvspecial" -> true
        else -> null
    }

    /** Parses the `d[]` array; entries that are not `tt…` titles (people, promos) are dropped. */
    fun parseSuggestions(body: String): List<Suggestion> {
        val root = parseObject(body) ?: return emptyList()
        val entries = root.arr("d") ?: return emptyList()
        return entries.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.startsWith("tt") && it.length > 2 }
                ?: return@mapNotNull null
            val title = obj.str("l") ?: obj.str("name") ?: return@mapNotNull null
            Suggestion(
                imdbId = id,
                title = title,
                qid = obj.str("qid"),
                year = obj.int("y"),
                poster = obj.obj("i")?.str("imageUrl")?.takeIf { it.startsWith("http") },
            )
        }.distinctBy { it.imdbId }
    }

    /**
     * Acceptable suggestions ordered best-first, scored by [FallbackMatch.score] against each wanted
     * title variant. The order is stable, so equal scores keep IMDb's own relevance order.
     */
    fun rankCandidates(
        candidates: List<Suggestion>,
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
    ): List<Suggestion> {
        val wanted = titles.map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return emptyList()
        return candidates.mapNotNull { candidate ->
            val score = wanted.maxOfOrNull { title ->
                FallbackMatch.score(
                    candidateTitle = candidate.title,
                    wantedTitle = title,
                    candidateYear = candidate.year,
                    wantedYear = year,
                    candidateIsSeries = candidate.isSeries,
                    wantedIsSeries = isSeries,
                )
            } ?: Int.MIN_VALUE
            if (FallbackMatch.isAcceptable(score)) candidate to score else null
        }.sortedByDescending { it.second }.map { it.first }
    }

    fun bestCandidate(
        candidates: List<Suggestion>,
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
    ): Suggestion? = rankCandidates(candidates, titles, year, isSeries).firstOrNull()

    /**
     * `meta.moviedb_id` from a Cinemeta meta response. The id arrives as a string or a number; an
     * unknown `tt` id yields a stub meta without `moviedb_id`, which is a miss, not a match.
     */
    fun parseCinemetaTmdbId(body: String): Int? {
        val root = parseObject(body) ?: return null
        val meta = root.obj("meta") ?: return null
        return meta.int("moviedb_id")?.takeIf { it > 0 }
    }

    /**
     * Parses an ani.zip mapping. The fields normally live under `mappings`, but the flat form is
     * accepted too. A mapping with neither a TMDB id nor an IMDb id is useless and returns null.
     */
    fun parseAniZipMapping(body: String): AniZipMapping? {
        val root = parseObject(body) ?: return null
        val map = root.obj("mappings") ?: root
        val tmdbId = map.int("themoviedb_id")?.takeIf { it > 0 }
        val imdbId = map.str("imdb_id")?.takeIf { it.startsWith("tt") && it.length > 2 }
        val isSeries = when (map.str("type")?.lowercase()) {
            "tv", "series", "tvseries" -> true
            "movie", "film" -> false
            else -> null
        }
        if (tmdbId == null && imdbId == null) return null
        return AniZipMapping(
            tmdbId = tmdbId,
            imdbId = imdbId,
            isSeries = isSeries,
            anilistId = map.int("anilist_id")?.takeIf { it > 0 } ?: map.int("anilistId")?.takeIf { it > 0 },
            malId = map.int("mal_id")?.takeIf { it > 0 } ?: map.int("malId")?.takeIf { it > 0 },
        )
    }

    /** `search[]` of `action=wbsearchentities`. */
    fun parseWikidataSearch(body: String): List<WikidataEntity> {
        val root = parseObject(body) ?: return emptyList()
        val results = root.arr("search") ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val qid = obj.str("id")?.takeIf { it.startsWith("Q") } ?: return@mapNotNull null
            val label = obj.str("label") ?: return@mapNotNull null
            WikidataEntity(qid = qid, label = label, description = obj.str("description"))
        }
    }

    /**
     * SPARQL JSON bindings of the claims query: `imdb` (P345), `movie` (P4947), `tv` (P4983).
     * Rows are merged because OPTIONAL clauses can yield several rows or none.
     */
    fun parseWikidataClaims(body: String): WikidataClaims? {
        val root = parseObject(body) ?: return null
        val bindings = root.obj("results")?.arr("bindings") ?: return null
        var imdbId: String? = null
        var movieTmdbId: Int? = null
        var tvTmdbId: Int? = null
        for (element in bindings) {
            val row = element as? JsonObject ?: continue
            row.obj("imdb")?.str("value")?.takeIf { it.startsWith("tt") && it.length > 2 }
                ?.let { imdbId = it }
            row.obj("movie")?.str("value")?.toIntOrNull()?.takeIf { it > 0 }
                ?.let { movieTmdbId = it }
            row.obj("tv")?.str("value")?.toIntOrNull()?.takeIf { it > 0 }
                ?.let { tvTmdbId = it }
        }
        if (imdbId == null && movieTmdbId == null && tvTmdbId == null) return null
        return WikidataClaims(imdbId = imdbId, movieTmdbId = movieTmdbId, tvTmdbId = tvTmdbId)
    }
}
