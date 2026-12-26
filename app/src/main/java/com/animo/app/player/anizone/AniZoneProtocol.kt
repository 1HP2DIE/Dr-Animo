package com.animo.app.player.anizone

import com.animo.app.player.fallback.FallbackMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Wire format of AniZone (research/PROVIDER_MATRIX.md, live-verified shape).
 *
 * ```
 * GET {host}/anime?search={q}   → HTML, Alpine `items: JSON.parse('[…]')` (slug, main_title, title_list, start_year)
 * GET {host}/anime/{slug}       → HTML, Alpine `items: JSON.parse('[…]')` → episodes
 * GET {host}/anime/{slug}/{ep}  → HTML, `vidstackPlayer(JSON.parse('{"src":…,"subtitles":[…] }'))`
 * ```
 *
 * The payloads are JS string literals inside `JSON.parse('…')`: quotes arrive as `\u0022` and
 * slashes as `\\\/` (which decodes to JSON's `\/`). [jsUnescape] performs exactly that one JS
 * string-literal unescape so the result is strict JSON for the serializer.
 *
 * One stream per episode carries every audio language in a single HLS master playlist (audio
 * group with `LANGUAGE="ja"|"en"|…`), which is why `hasDub` cannot be guessed without reading it.
 */
object AniZoneProtocol {

    data class Hit(
        val slug: String,
        val title: String,
        val titles: List<String>,
        val year: Int?,
        val episodeCount: Int?,
        val type: String,
    )

    data class Episode(
        val number: Int,
        val slug: String,
        val title: String,
    )

    data class Subtitle(
        val url: String,
        val label: String,
        val language: String?,
        val isDefault: Boolean,
        val forced: Boolean,
        val format: String,
    )

    data class Playback(
        val url: String,
        val subtitles: List<Subtitle>,
        val snapshot: String? = null,
        val storyboard: String? = null,
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.int(name: String): Int? =
        (this[name] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }

    private fun JsonObject.bool(name: String): Boolean? =
        (this[name] as? JsonPrimitive)?.booleanOrNull

    /** Titles from `title_list` (`{"1":"English","8":"日本語",…}`) plus the main title, deduplicated. */
    private fun titlesOf(obj: JsonObject): List<String> {
        val list = (obj["title_list"] as? JsonObject)?.values
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { value -> value.isNotEmpty() } }
            .orEmpty()
        val main = obj.str("main_title")
        return (listOfNotNull(main) + list).distinct()
    }

    /** `items: JSON.parse('…')` array of the search page. */
    fun searchHits(html: String): List<Hit> {
        val array = parseJsonLiteral(html, ITEMS_MARKER) as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val slug = obj.str("slug") ?: slugFromUrl(obj.str("url")) ?: return@mapNotNull null
            val titles = titlesOf(obj)
            Hit(
                slug = slug,
                title = obj.str("main_title") ?: titles.firstOrNull() ?: slug,
                titles = titles,
                year = obj.int("start_year")?.takeIf { it in 1900..2100 },
                episodeCount = obj.int("episode_count")?.takeIf { it > 0 },
                type = obj.str("type").orEmpty(),
            )
        }
    }

    /**
     * Best search hit for a catalogue row: scored the same way the other fallbacks score titles,
     * with the start year and series shape as tie-breakers.
     */
    fun pick(hits: List<Hit>, titles: List<String>, year: Int? = null): Hit? {
        val wanted = titles.map { it.trim() }.filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return null
        return hits.mapNotNull { hit ->
            val isSeries = when {
                hit.type.contains("movie", ignoreCase = true) -> false
                hit.type.isBlank() -> null
                else -> true
            }
            val score = wanted.maxOfOrNull { title ->
                hit.titles.maxOfOrNull { candidate ->
                    FallbackMatch.score(
                        candidateTitle = candidate,
                        wantedTitle = title,
                        candidateYear = hit.year,
                        wantedYear = year,
                        candidateIsSeries = isSeries,
                        wantedIsSeries = true,
                    )
                } ?: Int.MIN_VALUE
            } ?: Int.MIN_VALUE
            if (FallbackMatch.isAcceptable(score)) hit to score else null
        }.maxByOrNull { it.second }?.first
    }

    /** Episodes from the series page's `items: JSON.parse('…')`, ascending by episode number. */
    fun episodes(seriesHtml: String): List<Episode> {
        val array = parseJsonLiteral(seriesHtml, ITEMS_MARKER) as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val slug = obj.str("slug") ?: slugFromUrl(obj.str("url")) ?: return@mapNotNull null
            val number = slug.toIntOrNull()
                ?: slug.filter { it.isDigit() && it.code < 128 }.takeIf { it.isNotEmpty() }?.toIntOrNull()
                ?: return@mapNotNull null
            val titleList = obj["title_list"] as? JsonObject
            val title = titleList?.str("1")
                ?: titleList?.values
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { v -> v.isNotEmpty() } }
                    ?.firstOrNull()
                ?: ""
            Episode(number = number, slug = slug, title = title)
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    /** Playback payload of an episode page: the HLS master URL plus its subtitle tracks. */
    fun playback(episodeHtml: String): Playback? {
        val root = parseJsonLiteral(episodeHtml, PLAYER_MARKER) as? JsonObject ?: return null
        val url = root.str("src")?.let(::decodeJsonSlashes)?.takeIf { it.startsWith("http") } ?: return null
        val subtitles = (root["subtitles"] as? JsonArray).orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val file = obj.str("file")?.let(::decodeJsonSlashes)?.takeIf { it.startsWith("http") }
                ?: return@mapNotNull null
            val label = obj.str("title")?.ifBlank { null } ?: obj.str("language") ?: "Subtitles"
            val forcedRaw = obj.str("forced")?.lowercase()
            Subtitle(
                url = file,
                label = label,
                language = obj.str("language")?.lowercase()?.substringBefore('-'),
                isDefault = obj.bool("default") == true,
                forced = forcedRaw == "yes" || forcedRaw == "true" ||
                    label.contains("forced", ignoreCase = true) ||
                    label.contains("signs", ignoreCase = true),
                format = obj.str("format").orEmpty().lowercase(),
            )
        }
        return Playback(
            url = url,
            subtitles = subtitles,
            snapshot = root.str("snapshot")?.let(::decodeJsonSlashes)?.takeIf { it.startsWith("http") },
            storyboard = root.str("storyboard")?.let(::decodeJsonSlashes)?.takeIf { it.startsWith("http") },
        )
    }

    /** `LANGUAGE="…"` codes of the `#EXT-X-MEDIA:TYPE=AUDIO` renditions, lowercased and distinct. */
    fun audioLanguages(playlist: String): List<String> =
        playlist.lineSequence()
            .filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }
            .mapNotNull { LANGUAGE.find(it)?.groupValues?.get(1)?.lowercase() }
            .distinct()
            .toList()

    private fun slugFromUrl(url: String?): String? =
        url?.trim()?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

    /**
     * Finds [marker] (e.g. `items: JSON.parse('`) and decodes the single-quoted JS string into its
     * JSON text. Returns `null` when the marker or the closing quote is missing or the JSON is bad.
     */
    internal fun parseJsonLiteral(html: String, marker: Regex): Any? {
        val document = html.take(MAX_DOCUMENT_CHARS)
        val match = marker.find(document) ?: return null
        val start = match.range.last + 1
        if (start >= document.length) return null
        val end = closingQuote(document, start) ?: return null
        val decoded = jsUnescape(document.substring(start, end))
        return runCatching { json.parseToJsonElement(decoded) }.getOrNull()
    }

    /** Index of the first unescaped `'` at or after [start]. */
    private fun closingQuote(text: String, start: Int): Int? {
        var index = start
        while (index < text.length) {
            val char = text[index]
            if (char == '\\') {
                index += 2
                continue
            }
            if (char == '\'') return index
            index++
        }
        return null
    }

    /**
     * JS single-quoted string escapes: `\uXXXX`, `\/`, `\\`, `\"`, `\'`, `\n`, `\r`, `\t`.
     * `\/` becomes `/`; a doubled backslash before a slash yields `\/` for JSON to decode again.
     */
    internal fun jsUnescape(raw: String): String {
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
            when (next) {
                'u' -> {
                    val hex = if (index + 5 < raw.length) raw.substring(index + 2, index + 6) else ""
                    val code = hex.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 6
                    } else {
                        out.append(next)
                        index += 2
                    }
                }
                'n' -> { out.append('\n'); index += 2 }
                'r' -> { out.append('\r'); index += 2 }
                't' -> { out.append('\t'); index += 2 }
                // `\\` → `\` and `\/` → `/`; any other escaped char loses its backslash.
                else -> { out.append(next); index += 2 }
            }
        }
        return out.toString()
    }

    /** Undoes leftover JSON `\/` escapes when a field is read directly from the serializer. */
    private fun decodeJsonSlashes(value: String): String = value.replace("\\/", "/")

    private val ITEMS_MARKER = Regex("""items\s*:\s*JSON\.parse\('""")
    private val PLAYER_MARKER = Regex("""vidstackPlayer\(\s*JSON\.parse\('""")
    private val LANGUAGE = Regex("""LANGUAGE="([^"]+)"""")
    private const val MAX_DOCUMENT_CHARS = 2_000_000
}
