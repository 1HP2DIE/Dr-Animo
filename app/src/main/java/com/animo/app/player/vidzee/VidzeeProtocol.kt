package com.animo.app.player.vidzee

import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.player.fallback.FallbackLanguages
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the VidZee core API (`core.vidzee.wtf`), live-verified 2026-12-17.
 *
 * ```
 * GET /streams/movie/{tmdb}?s=peak                  → {"language","url","headers"} | {"error"}
 * GET /streams/tv/{tmdb}/{season}/{episode}?s=peak   → same
 * GET /streams/languages/movie/{tmdb}               → {"languages":["Hindi", …]}
 * GET /subs/movie/{tmdb}                            → [{"label","file"}, …]
 * GET /introdb/segments?imdb_id=…&season=&episode=  → {intro, recap, outro, …}
 * ```
 * The stream endpoint is requested **without** `e=1`: that parameter makes the API return an
 * encrypted `{c}` blob the player decrypts in WASM, while omitting it yields plain JSON.
 *
 * No HTTP and no Android here. The host and player origin come from [VidzeeSource].
 */
object VidzeeProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Stream(
        val language: String,
        val url: String,
        val headers: Map<String, String>,
    )

    data class Subtitle(
        val url: String,
        val label: String,
        val language: String?,
    )

    data class Markers(
        val intro: LongRange? = null,
        val recap: LongRange? = null,
        val outro: LongRange? = null,
    )

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun cleanUrl(raw: String): String = raw.filterNot { it.isWhitespace() }

    /** Parses a stream response; `null` for `{"error":…}`, malformed JSON or a missing url. */
    fun parseStream(body: String): Stream? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val url = root.str("url")?.let { cleanUrl(it) }?.takeIf { it.isNotEmpty() } ?: return null
        val headers = (root["headers"] as? JsonObject)?.mapNotNull { (key, value) ->
            val text = (value as? JsonPrimitive)?.contentOrNull?.trim() ?: return@mapNotNull null
            if (text.isEmpty()) null else key to text
        }?.toMap().orEmpty()
        return Stream(
            language = root.str("language") ?: "Auto",
            url = url,
            headers = headers,
        )
    }

    /** Language names from `{"languages":[…]}` (also tolerates a bare array or named objects). */
    fun parseLanguages(body: String): List<String> {
        val root = runCatching { JSON.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> root["languages"] as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return array.mapNotNull { element ->
            when (element) {
                is JsonPrimitive -> element.contentOrNull
                is JsonObject -> element.str("name") ?: element.str("language") ?: element.str("label")
                else -> null
            }?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
    }

    /** Maps language names onto the repo vocabulary (`Hindi` → `hi`), like [VidsyncProtocol]. */
    fun languages(names: List<String>): List<ServerLanguage> = names.mapNotNull { name ->
        val raw = name.trim()
        if (raw.isEmpty()) return@mapNotNull null
        val code = FallbackLanguages.normalize(raw)
        val id = code ?: raw.lowercase(Locale.ROOT)
        FallbackLanguages.serverLanguage(id = id, rawCode = raw, name = raw)
    }.distinctBy { it.id }

    /** Subtitle list; tolerates `{subtitles:[…]}` and `url`/`language`/`lang` aliases. */
    fun parseSubs(body: String): List<Subtitle> {
        val root = runCatching { JSON.parseToJsonElement(body) }.getOrNull() ?: return emptyList()
        val array = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["subtitles"] ?: root["subs"]) as? JsonArray ?: return emptyList()
            else -> return emptyList()
        }
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = (obj.str("file") ?: obj.str("url"))?.let { cleanUrl(it) }?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val rawLang = obj.str("language") ?: obj.str("lang") ?: obj.str("code")
            val code = FallbackLanguages.normalize(rawLang)
            val label = obj.str("label") ?: obj.str("name") ?: FallbackLanguages.label(rawLang, null)
            val language = code
                ?: FallbackLanguages.normalize(label)
                ?: rawLang?.lowercase(Locale.ROOT)
            Subtitle(url = url, label = label, language = language)
        }.distinctBy { it.url }
    }

    /** HLS for `.m3u8` and anything unrecognised; progressive for `.mp4`/`.mkv` paths. */
    fun pickContainer(url: String): StreamContainer {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            path.contains(".m3u8") -> StreamContainer.HLS
            path.contains(".mp4") || path.contains(".mkv") -> StreamContainer.PROGRESSIVE
            else -> StreamContainer.HLS
        }
    }

    /** Case-insensitive `User-Agent` from the stream response headers, else [fallback]. */
    fun userAgent(headers: Map<String, String>, fallback: String): String =
        headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

    /**
     * Intro/recap/outro markers from `/introdb/segments`. The live shape is `{intro: null, …}`;
     * when populated the entries are read tolerantly (object or two-number array, seconds → ms,
     * or a `segments[]` list tagged with a type).
     */
    fun parseMarkers(body: String): Markers? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        var intro = rangeOf(root["intro"])
        var recap = rangeOf(root["recap"])
        var outro = rangeOf(root["outro"])
        (root["segments"] as? JsonArray)?.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val kind = (obj.str("type") ?: obj.str("kind") ?: obj.str("name") ?: obj.str("label"))
                ?.lowercase(Locale.ROOT) ?: return@forEach
            val range = rangeOf(obj) ?: return@forEach
            when {
                intro == null && (kind.contains("intro") || kind == "op" || kind.contains("opening")) ->
                    intro = range
                recap == null && (kind.contains("recap") || kind.contains("previously")) ->
                    recap = range
                outro == null && (kind.contains("outro") || kind == "ed" || kind.contains("ending")) ->
                    outro = range
            }
        }
        if (intro == null && recap == null && outro == null) return null
        return Markers(intro = intro, recap = recap, outro = outro)
    }

    private fun rangeOf(element: JsonElement?): LongRange? {
        if (element == null || element is JsonNull) return null
        return when (element) {
            is JsonArray -> {
                if (element.size < 2) return null
                rangeOf(number(element[0]), number(element[1]))
            }
            is JsonObject -> {
                val start = number(
                    element["start"] ?: element["start_time"] ?: element["startTime"] ?: element["from"],
                )
                val end = number(
                    element["end"] ?: element["end_time"] ?: element["endTime"] ?: element["to"],
                )
                rangeOf(start, end)
            }
            else -> null
        }
    }

    private fun number(element: JsonElement?): Double? {
        if (element == null || element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.toDoubleOrNull()
    }

    private fun rangeOf(start: Double?, end: Double?): LongRange? {
        if (start == null || end == null || end <= start) return null
        // Seconds per the research contract; a value beyond a day can only be milliseconds.
        val factor = if (start > 100_000 || end > 100_000) 1.0 else 1000.0
        val startMs = (start * factor).toLong()
        val endMs = (end * factor).toLong()
        if (endMs <= startMs) return null
        return startMs until endMs
    }
}
