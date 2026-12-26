package com.animo.app.player.animegg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Wire format of AnimEgg (research/PROVIDER_MATRIX.md). Pure JVM, no HTTP.
 *
 * ```
 * GET {host}/search/auto/?q={title}        → [{name, url:"/series/<slug>", thumbnailUrl}]
 * GET {host}/series/<slug>                 → div.newmanga children reversed → episodes
 * GET {host}{episodePath}                  → a[data-version=subbed|dubbed][data-id]
 * GET {host}/embed/{id}                    → var videoSources = [{file, label}, …]
 * GET {host}{file}  Referer: embed         → direct MP4 (per quality, range-capable)
 * ```
 *
 * Title matching is deliberately strict (normalised equality): the listing carries every season as
 * its own series, and a near-match would play the wrong show, which is worse than this server
 * simply not having the title.
 */
object AnimeEggProtocol {

    data class Hit(val name: String, val path: String, val thumbnail: String = "")

    data class Episode(val number: Int, val path: String)

    data class Source(val path: String, val label: String, val height: Int)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    /** Search hits; cards without a usable path are dropped rather than failing the page. */
    fun searchHits(body: String): List<Hit> {
        val list = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            val path = obj.str("url")?.let(::pathOf) ?: return@mapNotNull null
            Hit(name = name, path = path, thumbnail = obj.str("thumbnailUrl").orEmpty())
        }
    }

    /** `/series/x` from either a relative path or an absolute URL. */
    private fun pathOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.startsWith("/")) return trimmed.substringBefore('?').substringBefore('#').trimEnd('/')
        val scheme = trimmed.indexOf("://")
        if (scheme < 0) return null
        val slash = trimmed.indexOf('/', scheme + 3)
        if (slash < 0) return null
        return trimmed.substring(slash).substringBefore('?').substringBefore('#').trimEnd('/')
            .takeIf { it.length > 1 }
    }

    /** The hit that *is* this title — exact after normalising case, `&` and punctuation. */
    fun match(hits: List<Hit>, titles: List<String>): Hit? {
        val wanted = titles.map(::normalize).filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return null
        return hits.firstOrNull { normalize(it.name) in wanted }
    }

    fun normalize(title: String): String =
        title.lowercase().replace("&", "and").replace(Regex("""[^a-z0-9]+"""), "")

    /**
     * Episode links from the series page. The episode list lives inside a `newmanga` container
     * whose children are newest-first, so the collected links are reversed to episode order.
     * Duplicate numbers keep the first occurrence.
     */
    fun episodes(seriesHtml: String): List<Episode> {
        val document = seriesHtml.take(MAX_DOCUMENT_CHARS)
        val marker = document.indexOf("newmanga")
        val slice = if (marker >= 0) document.substring(marker) else document
        val collected = EPISODE_HREF.findAll(slice).mapNotNull { match ->
            val path = match.groupValues[1]
            val number = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            Episode(number = number, path = path)
        }.toList().asReversed()
        return collected.distinctBy { it.number }
    }

    /** Link for a specific episode number; scans the whole page so paging/order never hides it. */
    fun episodePath(seriesHtml: String, number: Int): String? {
        episodes(seriesHtml).firstOrNull { it.number == number }?.let { return it.path }
        return EPISODE_HREF.findAll(seriesHtml.take(MAX_DOCUMENT_CHARS))
            .firstOrNull { it.groupValues[2].toIntOrNull() == number }
            ?.groupValues?.get(1)
    }

    /** `data-version` → embed id, e.g. `subbed` → `131519`; attribute order does not matter. */
    fun versions(watchHtml: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (tag in ANCHOR.findAll(watchHtml.take(MAX_DOCUMENT_CHARS))) {
            val text = tag.value
            val version = VERSION_ATTR.find(text)?.groupValues?.get(1)?.lowercase() ?: continue
            val id = ID_ATTR.find(text)?.groupValues?.get(1) ?: continue
            out[version] = id
        }
        return out
    }

    /** `var baseUrl = "https://…"` on the embed page, when the page names one. */
    fun baseUrl(embedHtml: String): String? =
        BASE_URL.find(embedHtml)?.groupValues?.get(1)?.trim()?.takeIf { it.startsWith("http") }

    /**
     * `var videoSources = [{file:"/play/…", label:"720p"}, …]` → playable files, highest first.
     * The regex is bounded to the array literal so a huge page cannot make the match expensive.
     */
    fun sources(embedHtml: String): List<Source> {
        val block = VIDEO_SOURCES.find(embedHtml.take(MAX_DOCUMENT_CHARS))
            ?.groupValues?.get(1) ?: return emptyList()
        return OBJECT.findAll(block).mapNotNull { match ->
            val objectText = match.value
            val path = FILE.find(objectText)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            val label = LABEL.find(objectText)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Auto" }
            val height = HEIGHT.find(label)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            Source(path = path, label = label, height = height)
        }.toList().sortedByDescending { it.height }
    }

    private val EPISODE_HREF = Regex("""href=["'](/[^"']*?-episode-(\d+)[^"']*)["']""")
    private val ANCHOR = Regex("""<a\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val VERSION_ATTR = Regex("""data-version=["']([a-zA-Z]+)["']""")
    private val ID_ATTR = Regex("""data-id=["'](\d+)["']""")
    private val VIDEO_SOURCES = Regex("""var\s+videoSources\s*=\s*(\[[\s\S]*?])\s*;""")
    private val OBJECT = Regex("""\{[^{}]*\}""")
    private val FILE = Regex("""["']?file["']?\s*:\s*["']([^"']+)["']""")
    private val LABEL = Regex("""["']?label["']?\s*:\s*["']([^"']*)["']""")
    private val HEIGHT = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)
    private val BASE_URL = Regex("""var\s+baseUrl\s*=\s*["']([^"']+)["']""")
    private const val MAX_DOCUMENT_CHARS = 2_000_000
}
