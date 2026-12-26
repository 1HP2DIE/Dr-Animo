package com.animo.app.player.reanime

import com.animo.app.player.fallback.FallbackMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Wire format of ReAnime (research/PROVIDER_MATRIX.md): search JSON plus the episode list embedded
 * in the watch page's flight payload. Pure JVM, no HTTP, so every rule is unit-testable.
 *
 * The stream chain itself (`/api/flix/{anilistId}/{ep}` → flixcloud file ticket) is shared with
 * Server 3 through [com.animo.app.player.MirrorProtocol]; this file only covers what ReAnime adds:
 * title → AniList id resolution and its per-episode sub/dub/filler flags.
 */
object ReAnimeProtocol {

    /** One `results[]` row of `/api/v1/search`. */
    data class Hit(
        val animeId: String,
        val anilistId: Int?,
        val titles: List<String>,
        val year: Int?,
        val episodes: Int?,
        val subbed: Int?,
        val dubbed: Int?,
    )

    /** One entry of the watch page's `episodes` array. */
    data class Episode(
        val number: Int,
        val title: String,
        val subbed: Boolean,
        val dubbed: Boolean,
        val filler: Boolean,
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(name: String): Int? =
        (this[name] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }

    /**
     * `results[]` of `GET {base}/api/v1/search?limit=20&typeahead=1&q=`. Every series carries its
     * `anilist_id`; `title` holds `english`/`romaji`/`native`, all of which a catalogue row may be
     * keyed by.
     */
    fun searchHits(body: String): List<Hit> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val results = root["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val animeId = obj.str("anime_id") ?: return@mapNotNull null
            val titles = (obj["title"] as? JsonObject)?.let { title ->
                listOf("english", "romaji", "native").mapNotNull { title.str(it) }
            }.orEmpty().distinct()
            Hit(
                animeId = animeId,
                anilistId = obj.int("anilist_id")?.takeIf { it > 0 },
                titles = titles,
                year = obj.int("season_year")?.takeIf { it in 1900..2100 },
                episodes = obj.int("episodes")?.takeIf { it > 0 },
                subbed = obj.int("subbed")?.takeIf { it >= 0 },
                dubbed = obj.int("dubbed")?.takeIf { it >= 0 },
            )
        }
    }

    /**
     * The hit that is this row: an explicit AniList id wins outright, otherwise the best title score
     * (all of the row's title variants against all of the hit's), with the year breaking ties.
     */
    fun pick(
        hits: List<Hit>,
        titles: List<String>,
        year: Int? = null,
        anilistId: String? = null,
    ): Hit? {
        val wantedId = anilistId?.trim()?.toIntOrNull()
        if (wantedId != null) {
            hits.firstOrNull { it.anilistId == wantedId }?.let { return it }
        }
        val wanted = titles.map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return null
        return hits.mapNotNull { hit ->
            val score = wanted.maxOfOrNull { title ->
                hit.titles.maxOfOrNull { candidate ->
                    FallbackMatch.score(
                        candidateTitle = candidate,
                        wantedTitle = title,
                        candidateYear = hit.year,
                        wantedYear = year,
                        candidateIsSeries = true,
                        wantedIsSeries = true,
                    )
                } ?: Int.MIN_VALUE
            } ?: Int.MIN_VALUE
            if (FallbackMatch.isAcceptable(score)) hit to score else null
        }.maxByOrNull { it.second }?.first
    }

    /**
     * Episodes from the watch page's flight payload:
     * `episodes:[{aired:"…",dubbed:true,episode_number:1,is_filler:false,playable:true,subbed:true,title:"…",…}]`.
     *
     * The payload is not strict JSON (keys are unquoted), so objects are sliced by brace balance and
     * read field-by-field with the same bounded regexes the rest of the app uses for JS payloads.
     */
    fun episodes(watchHtml: String): List<Episode> {
        val document = watchHtml.take(MAX_DOCUMENT_CHARS)
        val marker = document.indexOf("episodes:[")
        if (marker < 0) return emptyList()
        val arrayStart = marker + "episodes:".length
        val array = balanced(document, arrayStart, '[', ']') ?: return emptyList()
        val inner = array.substring(1, array.length - 1)

        val objects = mutableListOf<String>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for ((index, char) in inner.withIndex()) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = index
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth == 0 && start >= 0) {
                        objects += inner.substring(start, index + 1)
                        start = -1
                    }
                }
            }
        }

        return objects.mapNotNull { objectText ->
            val number = NUMBER.find(objectText)?.groupValues?.get(1)?.toIntOrNull()
                ?: return@mapNotNull null
            val title = TITLE.find(objectText)?.groupValues?.get(1)?.let(::unescape).orEmpty()
            Episode(
                number = number,
                title = title,
                subbed = flag(objectText, "subbed"),
                dubbed = flag(objectText, "dubbed"),
                filler = flag(objectText, "is_filler") || flag(objectText, "filler"),
            )
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    /** Balanced `[`…`]` slice starting at [start] (or `{`…`}`), `null` when it never closes. */
    private fun balanced(text: String, start: Int, open: Char, close: Char): String? {
        if (start >= text.length || text[start] != open) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }

    private fun flag(objectText: String, name: String): Boolean =
        Regex("""\b$name\s*:\s*(true|false)""").find(objectText)?.groupValues?.get(1) == "true"

    private fun unescape(raw: String): String {
        if ('\\' !in raw) return raw
        val out = StringBuilder(raw.length)
        var index = 0
        while (index < raw.length) {
            val char = raw[index]
            if (char != '\\' || index + 1 >= raw.length) {
                out.append(char)
                index++
                continue
            }
            val next = raw[index + 1]
            if (next == 'u' && index + 5 < raw.length) {
                val code = raw.substring(index + 2, index + 6).toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    index += 6
                    continue
                }
            }
            out.append(next)
            index += 2
        }
        return out.toString()
    }

    private val NUMBER = Regex("""\bepisode_number\s*:\s*(\d+)""")
    private val TITLE = Regex("""(?:^|[,{\s])title\s*:\s*"((?:\\.|[^"\\])*)"""")
    private const val MAX_DOCUMENT_CHARS = 2_000_000
}
