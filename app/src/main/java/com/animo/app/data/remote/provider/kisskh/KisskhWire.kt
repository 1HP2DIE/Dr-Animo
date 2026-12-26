package com.animo.app.data.remote.provider.kisskh

import com.animo.app.data.remote.Normalize
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the drama catalogue API.
 *
 * ```
 * GET /api/DramaList/List?page={n}&pageSize={ps}&type=0&sub=0&country=0&status=0&order=1
 * GET /api/DramaList/Search?q={query}&type=0
 * GET /api/DramaList/Drama/{id}?isq=false
 * ```
 *
 * The listing answers `{"page","pageSize","totalCount","data":[card…]}`; search answers the same
 * card shape as a bare array; the detail endpoint answers one flat object with an `episodes[]` list.
 * No HTTP and no Android here, so every parse rule is unit-testable against the JSON fixtures.
 */
object KisskhWire {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    private val LEADING_YEAR = Regex("""^(\d{4})""")

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull()

    private fun JsonObject.double(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()

    private fun JsonObject.takeArray(): JsonArray? {
        this["data"]?.let { return it as? JsonArray }
        return this as? JsonArray
    }

    private fun parseCard(obj: JsonObject): KisskhCard? {
        val id = obj.int("id") ?: return null
        if (id <= 0) return null
        return KisskhCard(
            id = id,
            title = Normalize.cleanText(obj.str("title").orEmpty()),
            poster = obj.str("thumbnail").orEmpty(),
            episodesCount = (obj.int("episodesCount") ?: 0).coerceAtLeast(0),
            label = Normalize.cleanText(obj.str("label").orEmpty()),
        )
    }

    private fun cardsOf(array: JsonArray?): List<KisskhCard> =
        array?.mapNotNull { (it as? JsonObject)?.let(::parseCard) }.orEmpty()

    /** Parses a listing response; a malformed body degrades to an empty page instead of throwing. */
    fun parsePage(body: String): KisskhPage {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return KisskhPage(page = 1, cards = emptyList())
        val cards = cardsOf(root["data"] as? JsonArray)
        return KisskhPage(
            page = root.int("page")?.takeIf { it > 0 } ?: 1,
            cards = cards,
            totalCount = (root.int("totalCount") ?: 0).coerceAtLeast(0),
            pageSize = (root.int("pageSize") ?: 0).coerceAtLeast(0),
        )
    }

    /**
     * Parses a search response. Live-verified shape is a bare array of cards; an object wrapper is
     * accepted too so `type` variants that page their hits keep working.
     */
    fun parseSearch(body: String): List<KisskhCard> {
        val root = runCatching { JSON.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        return when (root) {
            is JsonArray -> cardsOf(root)
            is JsonObject -> cardsOf(root.takeArray())
            else -> emptyList()
        }
    }

    /** Parses one detail response; `null` when the body is malformed or carries no usable id. */
    fun parseDetail(body: String): KisskhDetail? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val id = root.int("id") ?: return null
        if (id <= 0) return null

        val episodes = (root["episodes"] as? JsonArray)
            ?.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                KisskhEpisode(
                    id = obj.long("id"),
                    number = obj.double("number") ?: 0.0,
                    sub = (obj.int("sub") ?: 0).coerceAtLeast(0),
                )
            }
            .orEmpty()

        val releaseDate = root.str("releaseDate").orEmpty()
        return KisskhDetail(
            id = id,
            title = Normalize.cleanText(root.str("title").orEmpty()),
            poster = root.str("thumbnail").orEmpty(),
            country = Normalize.cleanText(root.str("country").orEmpty()),
            status = Normalize.cleanText(root.str("status").orEmpty()),
            type = Normalize.cleanText(root.str("type").orEmpty()),
            releaseDate = releaseDate,
            year = LEADING_YEAR.find(releaseDate)?.groupValues?.getOrNull(1)?.toIntOrNull(),
            description = Normalize.cleanText(root.str("description").orEmpty()),
            episodesCount = (root.int("episodesCount") ?: episodes.size).coerceAtLeast(0),
            episodes = episodes,
        )
    }
}
