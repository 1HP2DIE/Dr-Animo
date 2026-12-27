package com.animo.app.data.remote.provider.cinemeta

import com.animo.app.data.remote.Normalize
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of Cinemeta (`v3-cinemeta.strem.io`), live-verified 2026-12-26.
 *
 * ```
 * GET /catalog/{movie|series}/{top|year|imdbRating}.json[ /genre=…&skip=…&search=… ]
 * GET /meta/{movie|series}/{tt…}.json
 * ```
 * Catalog rows carry `imdb_id`, `name`, `year`, `poster`, `background`, `description`, `cast`,
 * `director`, `writer`, `genre`/`genres`, `imdbRating`, `runtime`, `moviedb_id`; the meta endpoint
 * adds `videos[]` (the full episode list) and `status`. No HTTP and no Android here.
 */
object CinemetaWire {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    private val YEAR = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()

    private fun JsonObject.strings(key: String): List<String> {
        val element = this[key] ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }
            is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { listOf(it) }.orEmpty()
            else -> emptyList()
        }
    }

    private fun parseYear(raw: String?): Int? =
        raw?.let { YEAR.find(it)?.groupValues?.get(1)?.toIntOrNull() }

    private fun parseVideo(obj: JsonObject): CinemetaVideo? {
        val season = obj.int("season") ?: return null
        val episode = obj.int("episode") ?: return null
        val id = obj.str("id") ?: return null
        return CinemetaVideo(
            id = id,
            season = season,
            episode = episode,
            name = obj.str("name") ?: "",
            overview = obj.str("overview") ?: obj.str("description") ?: "",
            thumbnail = obj.str("thumbnail") ?: "",
            released = obj.str("released") ?: obj.str("firstAired") ?: "",
            rating = obj.str("rating") ?: "",
        )
    }

    private fun parseMeta(obj: JsonObject): CinemetaMeta? {
        val imdbId = (obj.str("imdb_id") ?: obj.str("id"))?.takeIf { it.startsWith("tt") } ?: return null
        val type = obj.str("type") ?: "movie"
        val genres = obj.strings("genres").ifEmpty { obj.strings("genre") }
        val videos = (obj["videos"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::parseVideo) }
            .orEmpty()
        return CinemetaMeta(
            imdbId = imdbId,
            type = type,
            name = Normalize.cleanText(obj.str("name") ?: imdbId),
            year = parseYear(obj.str("year") ?: obj.str("releaseInfo") ?: obj.str("released")),
            releaseInfo = obj.str("releaseInfo") ?: obj.str("year") ?: "",
            description = Normalize.cleanText(obj.str("description") ?: ""),
            poster = obj.str("poster") ?: "",
            background = obj.str("background") ?: "",
            genres = genres.map { Normalize.cleanText(it) }.filter { it.isNotEmpty() }.distinct(),
            cast = obj.strings("cast"),
            director = obj.strings("director"),
            writer = obj.strings("writer"),
            imdbRating = obj.str("imdbRating") ?: "",
            runtime = obj.str("runtime") ?: "",
            status = obj.str("status") ?: "",
            tmdbId = obj.int("moviedb_id"),
            slug = obj.str("slug") ?: "",
            videos = videos,
            country = obj.strings("country").joinToString(", "),
        )
    }

    /** Parses a catalog response (`{"metas":[…], "hasNext":…}`); empty on malformed input. */
    fun parseCatalog(body: String): CinemetaPage {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return CinemetaPage(emptyList(), hasNext = false)
        val metas = (root["metas"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::parseMeta) }
            .orEmpty()
        val hasNext = (root["hasNext"] as? JsonPrimitive)?.contentOrNull?.equals("true", true) == true
        return CinemetaPage(metas = metas, hasNext = hasNext)
    }

    /** Parses a meta response (`{"meta":{…}}`); `null` on malformed input or a stub without an id. */
    fun parseMeta(body: String): CinemetaMeta? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val meta = root["meta"] as? JsonObject ?: return null
        return parseMeta(meta)
    }
}
