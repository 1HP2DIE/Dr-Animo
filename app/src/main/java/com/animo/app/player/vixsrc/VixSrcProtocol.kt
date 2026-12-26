package com.animo.app.player.vixsrc

import com.animo.app.domain.model.ServerLanguage
import com.animo.app.player.fallback.FallbackLanguages
import java.net.URLEncoder
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of VixSrc (TMDB-keyed movie/TV), live-verified 2026-12-26:
 *
 * ```
 * GET /api/movie/{tmdb}                       → {"src":"/embed/<id>?token=…&expires=…"}
 * GET /api/tv/{tmdb}/{season}/{episode}       → same (with an extra `d=` episode label)
 * GET /embed/<id>?…                           → HTML with window.streams[] and window.masterPlaylist
 * GET <stream url>?<masterPlaylist.params…>   → HLS master (EXT-X-MEDIA audio + subtitle groups)
 * ```
 * The embed page is JavaScript config, not JSON: `window.streams` is a JSON array while
 * `window.masterPlaylist` uses single-quoted keys/values and a trailing comma, so it is read with a
 * small attribute-style parser. The playlist URL is built the way the embed script builds it: the
 * active stream URL plus every non-empty `masterPlaylist.params` entry (and `h=1` when the embed URL
 * asks for `canPlayFHD`).
 *
 * No HTTP and no Android here; the host comes from [VixSrcSource].
 */
object VixSrcProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Stream(
        val name: String?,
        val url: String,
        val active: Boolean,
    )

    data class MasterPlaylist(
        val url: String?,
        val params: Map<String, String>,
    )

    data class Embed(
        val streams: List<Stream>,
        val masterPlaylist: MasterPlaylist?,
    )

    data class AudioLanguage(
        val language: String?,
        val name: String?,
        val default: Boolean,
    )

    private val STREAMS = Regex("""window\.streams\s*=\s*(\[.*?\])\s*;""", RegexOption.DOT_MATCHES_ALL)
    private val PARAMS_BLOCK = Regex("""params\s*:\s*\{([^}]*)\}""", RegexOption.DOT_MATCHES_ALL)
    private val PARAM_PAIR = Regex("""['"]?([A-Za-z0-9_]+)['"]?\s*:\s*['"]([^'"]*)['"]""")
    private val MASTER_URL = Regex("""\burl\s*:\s*['"]([^'"]+)['"]""")
    private val MEDIA_LINE = Regex("""^#EXT-X-MEDIA:(.+)$""")
    private val ATTR = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * The `src` path from the API answer (`{"src":"/embed/…?token=…"}`), or `null` when the body
     * is not that shape. The value is returned verbatim (relative or absolute).
     */
    fun parseSrc(body: String): String? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val src = root.str("src")?.takeIf { it.startsWith("/") || it.startsWith("http", ignoreCase = true) }
            ?: return null
        return src
    }

    /** Reads `window.streams` and `window.masterPlaylist` out of an embed page. */
    fun parseEmbed(html: String): Embed? {
        val streams = parseStreams(html)
        val master = parseMaster(html)
        if (streams.isEmpty() && master == null) return null
        return Embed(streams = streams, masterPlaylist = master)
    }

    private fun parseStreams(html: String): List<Stream> {
        val match = STREAMS.find(html) ?: return emptyList()
        val array = runCatching { JSON.parseToJsonElement(match.groupValues[1]) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = obj.str("url") ?: return@mapNotNull null
            val active = (obj["active"] as? JsonPrimitive)?.booleanOrNull == true
            Stream(name = obj.str("name"), url = url, active = active)
        }
    }

    private fun parseMaster(html: String): MasterPlaylist? {
        val start = html.indexOf("window.masterPlaylist")
        if (start < 0) return null
        val tail = html.substring(start)
        val scriptEnd = tail.indexOf("</script>").let { if (it >= 0) it else tail.length }
        val block = tail.substring(0, scriptEnd)
        val params = PARAMS_BLOCK.find(block)?.groupValues?.get(1)?.let(::parseParams).orEmpty()
        val url = MASTER_URL.find(block)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        if (url == null && params.isEmpty()) return null
        return MasterPlaylist(url = url, params = params)
    }

    private fun parseParams(raw: String): Map<String, String> =
        PARAM_PAIR.findAll(raw).associate { it.groupValues[1] to it.groupValues[2] }

    /** Absolute URL for a site-relative path (`/embed/…`) against [host]. */
    fun absoluteUrl(host: String, raw: String): String {
        val value = raw.trim()
        return when {
            value.startsWith("http://", ignoreCase = true) ||
                value.startsWith("https://", ignoreCase = true) -> value
            value.startsWith("//") -> "https:$value"
            value.startsWith("/") -> host.trim().trimEnd('/') + value
            value.isEmpty() -> ""
            else -> host.trim().trimEnd('/') + "/" + value
        }
    }

    /**
     * Candidate HLS playlist URLs in the order the player tries its servers: the active
     * `window.streams` entry first, then the other stream entries, then `masterPlaylist.url`.
     * Each base gets every non-empty `masterPlaylist.params` entry appended, plus `h=1` when [src]
     * carried a `canPlayFHD` query flag (the embed script's own rule).
     */
    fun playlistCandidates(host: String, src: String, embed: Embed): List<String> {
        val params = embed.masterPlaylist?.params.orEmpty().filterValues { it.isNotBlank() }
        val fhd = allowsFhd(src)
        val bases = buildList {
            embed.streams.sortedByDescending { it.active }.forEach { add(absoluteUrl(host, it.url)) }
            embed.masterPlaylist?.url?.let { add(absoluteUrl(host, it)) }
        }.filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
            .distinct()
        return bases.map { base ->
            val query = LinkedHashMap<String, String>()
            params.forEach { (key, value) -> query[key] = value }
            if (fhd) query["h"] = "1"
            appendQuery(base, query)
        }.distinct()
    }

    private fun allowsFhd(src: String): Boolean {
        val raw = src.substringAfter('?', "")
        if (raw.isEmpty()) return false
        return raw.split('&').any { entry ->
            val key = entry.substringBefore('=')
            if (!key.equals("canPlayFHD", ignoreCase = true)) return@any false
            val value = entry.substringAfter('=', "").trim().lowercase(Locale.ROOT)
            value.isNotEmpty() && value != "0" && value != "false"
        }
    }

    private fun appendQuery(base: String, params: Map<String, String>): String {
        if (params.isEmpty()) return base
        val separator = if (base.contains('?')) '&' else '?'
        val suffix = params.entries.joinToString("&") { (key, value) ->
            "${encode(key)}=${encode(value)}"
        }
        return "$base$separator$suffix"
    }

    private fun encode(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)

    /** Audio renditions from an HLS master (`#EXT-X-MEDIA:TYPE=AUDIO,…`), in playlist order. */
    fun parseAudio(playlist: String): List<AudioLanguage> {
        val out = mutableListOf<AudioLanguage>()
        for (line in playlist.lineSequence()) {
            val match = MEDIA_LINE.find(line.trim()) ?: continue
            val attrs = parseAttributes(match.groupValues[1])
            if (!attrs["TYPE"].equals("AUDIO", ignoreCase = true)) continue
            val language = attrs["LANGUAGE"]?.trim()?.takeIf { it.isNotEmpty() }
            val name = attrs["NAME"]?.trim()?.takeIf { it.isNotEmpty() }
            if (language == null && name == null) continue
            val default = attrs["DEFAULT"]?.equals("YES", ignoreCase = true) == true
            out += AudioLanguage(language = language, name = name, default = default)
        }
        return out.distinctBy { (it.language ?: it.name).orEmpty().lowercase(Locale.ROOT) }
    }

    private fun parseAttributes(raw: String): Map<String, String> =
        ATTR.findAll(raw).associate { match ->
            val key = match.groupValues[1].uppercase(Locale.ROOT)
            val value = match.groupValues[2].trim().removeSurrounding("\"")
            key to value
        }

    /** Maps playlist audio renditions onto the repo's selectable language vocabulary. */
    fun languages(audio: List<AudioLanguage>): List<ServerLanguage> = audio.mapNotNull { track ->
        val raw = track.language ?: track.name ?: return@mapNotNull null
        val normalized = FallbackLanguages.normalize(track.language) ?: FallbackLanguages.normalize(track.name)
        FallbackLanguages.serverLanguage(
            id = normalized ?: raw.lowercase(Locale.ROOT),
            rawCode = raw,
            name = track.name ?: track.language,
        )
    }.distinctBy { it.id }

    /** The playlist audio rendition matching a requested `languageId`, or `null`. */
    fun matchAudio(audio: List<AudioLanguage>, languageId: String?): AudioLanguage? {
        val wanted = FallbackLanguages.normalize(languageId) ?: return null
        return audio.firstOrNull { track ->
            FallbackLanguages.normalize(track.language) == wanted ||
                FallbackLanguages.normalize(track.name) == wanted
        }
    }
}
