package com.animo.app.player.netmirror

import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.player.fallback.FallbackLanguages
import com.animo.app.player.fallback.FallbackMatch
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Pure wire format of the NetMirror TV API, verified live on 2026-12-16.
 *
 * ```
 * GET  /newtv/otp.php                        header otp: 111111      → {status, usertoken}
 * GET  /newtv/search.php?s=<title>           header ott: nf|pv|hs    → {searchResult:[{id,title}]}
 * GET  /newtv/post.php?id=<id>               header ott, usertoken   → {title, year, seasons, episodes}
 * GET  /newtv/player.php?id=<episodeId>&ott=<ott>                    → {status, video_link, referer}
 * GET  <video_link>                          Referer from vault      → master m3u8
 * ```
 *
 * The master playlist is multi-audio: `EXT-X-MEDIA:TYPE=AUDIO` lines carry the language tracks
 * (`LANGUAGE="hin"`, `NAME="Hindi"`), `TYPE=SUBTITLES` lines carry subtitle playlist URLs on the
 * subtitle CDN. [NetMirrorSource] probes this master to build its language menu and re-reads it on
 * resolve so the subtitle list matches the episode being played.
 *
 * No HTTP and no Android here; host and referer come from [NetMirrorSource]'s vault slots.
 */
object NetMirrorProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private val DIGITS = Regex("""\d+""")

    data class SearchHit(
        val id: String,
        val title: String,
        val year: Int? = null,
        val ott: String? = null,
        val type: String? = null,
    )

    data class Season(val id: String, val number: Int, val maxEpisode: Int? = null)

    data class Episode(val id: String, val season: Int? = null, val number: Int? = null)

    data class Post(
        val title: String?,
        val year: Int? = null,
        val mainId: String? = null,
        val type: String? = null,
        val seasons: List<Season> = emptyList(),
        val episodes: List<Episode> = emptyList(),
    )

    data class AudioTrack(val language: String, val name: String, val default: Boolean)

    data class SubtitleTrack(
        val language: String,
        val name: String,
        val uri: String,
        val default: Boolean,
        val forced: Boolean,
    )

    data class Master(
        val audio: List<AudioTrack> = emptyList(),
        val subtitles: List<SubtitleTrack> = emptyList(),
    )

    data class Player(val status: String?, val videoLink: String, val referer: String?)

    // ------------------------------------------------------------------ JSON parsing

    fun parseObject(text: String): JsonObject? =
        runCatching { JSON.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()

    fun status(obj: JsonObject): String? = obj.str("status")?.lowercase()

    /** OTP endpoint response → session token (`usertoken`). */
    fun usertoken(body: String): String? {
        val root = parseObject(body) ?: return null
        val data = root["data"] as? JsonObject
        return root.str("usertoken", "userToken", "token")
            ?: data?.str("usertoken", "userToken", "token")
    }

    /** `player.php` response → typed fields. `null` when the body is not JSON. */
    fun player(body: String): Player? {
        val root = parseObject(body) ?: return null
        val data = root["data"] as? JsonObject ?: root
        val link = data.str("video_link", "videoLink", "url").orEmpty()
        val referer = data.str("referer", "refer")
        return Player(
            status = data.str("status")?.lowercase() ?: root.str("status")?.lowercase(),
            videoLink = link,
            referer = referer,
        )
    }

    /**
     * `search.php` results. Accepts the measured `searchResult` array and the older `results` /
     * `rows` / raw-array shapes; anything that is not an object with an id is skipped.
     */
    fun searchHits(body: String): List<SearchHit> {
        val root = parseObject(body) ?: return emptyList()
        val array = firstArray(root) ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id", "seriesId", "movieId", "titleId") ?: return@mapNotNull null
            val title = obj.str("t", "title", "name", "movieTitle", "seriesName") ?: return@mapNotNull null
            val year = obj.int("year", "releaseYear", "release_year")
                ?: FallbackMatch.yearIn(obj.str("releaseDate", "release_date", "releaseTime"))
            SearchHit(
                id = id,
                title = title,
                year = year,
                ott = obj.str("ott", "platform"),
                type = obj.str("type", "mediaType", "contentType"),
            )
        }
    }

    /**
     * Best search hit for the requested title/year/kind. Uses the shared title scoring, with year
     * and media type as tie-breakers when the result publishes them.
     */
    fun match(
        hits: List<SearchHit>,
        title: String,
        year: Int?,
        isSeries: Boolean?,
    ): SearchHit? {
        var best: SearchHit? = null
        var bestScore = Int.MIN_VALUE
        for (hit in hits) {
            val score = FallbackMatch.score(
                candidateTitle = hit.title,
                wantedTitle = title,
                candidateYear = hit.year,
                wantedYear = year,
                candidateIsSeries = FallbackMatch.isSeriesType(hit.type),
                wantedIsSeries = isSeries,
            )
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
        }
        return best?.takeIf { FallbackMatch.isAcceptable(bestScore) }
    }

    /**
     * `post.php` detail: title/year, `main_id` (films), the season list (each with its id) and the
     * episode ids. Episodes may arrive flat under `episodes` (belonging to the selected season, as
     * the reference does) and/or nested inside season objects; both are parsed and deduplicated by
     * id in encounter order.
     */
    fun post(body: String): Post? {
        val root = parseObject(body) ?: return null
        val data = root["data"] as? JsonObject
        val hasShapeAtRoot = root.containsKey("title") || root.containsKey("episodes") ||
            root.containsKey("season") || root.containsKey("seasons")
        val source = if (hasShapeAtRoot) root else (data ?: root)

        val seasonsArray = (source["seasons"] as? JsonArray) ?: (source["season"] as? JsonArray)
        val seasons = ArrayList<Season>()
        val nestedEpisodes = ArrayList<Episode>()
        var selectedSeasonNumber: Int? = null
        seasonsArray?.forEachIndexed { index, element ->
            val obj = element as? JsonObject ?: return@forEachIndexed
            val label = obj.str("s", "name", "label", "title")
            val number = obj.int("number", "seasonNumber", "season", "sNum")
                ?: FallbackMatch.seasonFromTitle(label)
                ?: DIGITS.find(label.orEmpty())?.value?.toIntOrNull()
                ?: (index + 1)
            val id = obj.str("id", "seasonId", "season_id").orEmpty()
            val maxEpisode = obj.int("maxEp", "maxEpisode", "episodes", "epCount")
                ?: EP_COUNT.find(label.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            if (id.isNotEmpty()) seasons += Season(id, number, maxEpisode)
            if (obj.bool("selected") == true) selectedSeasonNumber = number
            nestedEpisodes += parseEpisodes(obj["episodes"] as? JsonArray, number)
        }
        if (selectedSeasonNumber == null) selectedSeasonNumber = seasons.firstOrNull()?.number

        val rootEpisodes = parseEpisodes(
            source["episodes"] as? JsonArray ?: source["ep"] as? JsonArray,
            selectedSeasonNumber,
        )
        val episodes = (nestedEpisodes + rootEpisodes).distinctBy { it.id }
        val title = source.str("title", "name")
        val year = source.int("year", "releaseYear", "release_year")
            ?: FallbackMatch.yearIn(source.str("releaseDate", "release_date", "aired", "first_air_date"))
        if (title == null && episodes.isEmpty() && seasons.isEmpty()) return Post(title = null)
        return Post(
            title = title,
            year = year,
            mainId = source.str("main_id", "mainId", "main"),
            type = source.str("type", "mediaType", "contentType"),
            seasons = seasons,
            episodes = episodes,
        )
    }

    /** `true` when [post] describes a show with episodes, or its declared type says series/TV. */
    fun isSeriesPost(post: Post): Boolean =
        post.seasons.isNotEmpty() ||
            post.episodes.isNotEmpty() ||
            FallbackMatch.isSeriesType(post.type) == true ||
            post.type?.trim()?.lowercase() in setOf("t", "tv", "series", "show")

    // ------------------------------------------------------------------ master playlist

    /** Parses `#EXT-X-MEDIA` AUDIO and SUBTITLES entries from a master m3u8. */
    fun master(playlist: String): Master {
        val audio = ArrayList<AudioTrack>()
        val subtitles = ArrayList<SubtitleTrack>()
        for (rawLine in playlist.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("#EXT-X-MEDIA:", ignoreCase = true)) continue
            val attrs = attributes(line.substringAfter(':'))
            when (attrs["TYPE"]?.uppercase(Locale.ROOT)) {
                "AUDIO" -> {
                    val language = attrs["LANGUAGE"]?.trim().orEmpty()
                    val name = attrs["NAME"]?.trim().orEmpty()
                    if (language.isBlank() && name.isBlank()) continue
                    audio += AudioTrack(
                        language = language.ifBlank { name },
                        name = name,
                        default = attrs["DEFAULT"].equals("YES", ignoreCase = true),
                    )
                }
                "SUBTITLES" -> {
                    val uri = attrs["URI"]?.trim().orEmpty()
                    if (uri.isBlank()) continue
                    subtitles += SubtitleTrack(
                        language = attrs["LANGUAGE"]?.trim().orEmpty(),
                        name = attrs["NAME"]?.trim().orEmpty(),
                        uri = uri,
                        default = attrs["DEFAULT"].equals("YES", ignoreCase = true),
                        forced = attrs["FORCED"].equals("YES", ignoreCase = true),
                    )
                }
            }
        }
        return Master(audio = audio, subtitles = subtitles)
    }

    /** Server menu languages from the master's AUDIO tracks, deduplicated by raw tag. */
    fun languages(master: Master): List<ServerLanguage> =
        master.audio.mapNotNull { track ->
            val rawTag = track.language.trim()
            val rawName = track.name.trim()
            val id = rawTag.ifEmpty {
                FallbackLanguages.normalize(rawName) ?: rawName
            }.lowercase(Locale.ROOT).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            FallbackLanguages.serverLanguage(id = id, rawCode = rawTag.ifBlank { rawName }, name = rawName)
        }.distinctBy { it.id }

    /** Maps master subtitle entries onto the app's side-car subtitle model. */
    fun subtitles(master: Master, masterUrl: String): List<StreamSubtitle> =
        master.subtitles.mapNotNull { track ->
            val url = absolutize(masterUrl, track.uri) ?: return@mapNotNull null
            val code = FallbackLanguages.normalize(track.language)
            StreamSubtitle(
                url = url,
                label = track.name.ifBlank {
                    FallbackLanguages.label(track.language, null)
                },
                language = code ?: track.language.lowercase(Locale.ROOT).takeIf { it.isNotEmpty() },
                isDefault = track.default,
                forced = track.forced,
            )
        }.distinctBy { it.url }

    private fun absolutize(masterUrl: String, uri: String): String? {
        val value = uri.trim().takeIf { it.isNotEmpty() } ?: return null
        if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
            return value
        }
        return masterUrl.toHttpUrlOrNull()?.resolve(value)?.toString() ?: value
    }

    // ------------------------------------------------------------------ helpers

    /** `episodes.php?id=<seasonId>` response → episodes. */
    fun episodes(body: String): List<Episode> {
        val root = parseObject(body) ?: return emptyList()
        val data = root["data"] as? JsonObject
        val array = (root["episodes"] as? JsonArray) ?: (data?.get("episodes") as? JsonArray)
        return parseEpisodes(array, null)
    }

    private fun parseEpisodes(array: JsonArray?, defaultSeason: Int?): List<Episode> =
        array?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id", "episodeId", "epId", "episode_id", "contentId")
                ?: return@mapNotNull null
            Episode(
                id = id,
                season = obj.int("sNum", "season", "seasonNum", "seasonNumber", "s")
                    ?: seasonFromInfo(obj["info"])
                    ?: defaultSeason,
                number = obj.int("ep", "epNum", "episode", "number", "episodeNumber", "e"),
            )
        }.orEmpty()

    /** The live `info` array carries `["E1","S5","71m"]`; pull the season from the `S<n>` token. */
    private fun seasonFromInfo(element: JsonElement?): Int? {
        val array = element as? JsonArray ?: return null
        for (item in array) {
            val value = (item as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
            INFO_SEASON.find(value)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private val EP_COUNT = Regex("""\(\s*(\d+)\s*(?:EP|Episodes?|EPISODES?)\s*\)""", RegexOption.IGNORE_CASE)
    private val INFO_SEASON = Regex("""^S(\d{1,2})$""", RegexOption.IGNORE_CASE)

    private fun firstArray(root: JsonObject): JsonArray? {
        val directKeys = listOf("searchResult", "results", "rows", "items", "searchResults")
        for (key in directKeys) {
            when (val value = root[key]) {
                is JsonArray -> return value
                is JsonObject -> firstArray(value)?.let { return it }
                else -> Unit
            }
        }
        when (val data = root["data"]) {
            is JsonArray -> return data
            is JsonObject -> firstArray(data)?.let { return it }
            else -> Unit
        }
        return root.values.firstOrNull { it is JsonArray } as? JsonArray
    }

    private val ATTRIBUTE = Regex("""([A-Za-z0-9-]+)=("[^"]*"|'[^']*'|[^,]*)""")

    internal fun attributes(text: String): Map<String, String> =
        ATTRIBUTE.findAll(text).associate { match ->
            val key = match.groupValues[1].uppercase(Locale.ROOT)
            var value = match.groupValues[2].trim()
            if (value.length >= 2 &&
                ((value.first() == '"' && value.last() == '"') ||
                    (value.first() == '\'' && value.last() == '\''))
            ) {
                value = value.substring(1, value.length - 1)
            }
            key to value
        }

    internal fun JsonObject.str(vararg keys: String): String? {
        for (key in keys) {
            val value = this[key] as? JsonPrimitive ?: continue
            val content = value.contentOrNull ?: continue
            if (content.isNotBlank()) return content.trim()
        }
        return null
    }

    internal fun JsonObject.int(vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
        val value = this[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        val content = value.contentOrNull ?: return@firstNotNullOfOrNull null
        value.intOrNull ?: content.trim().toIntOrNull() ?: DIGITS.find(content)?.value?.toIntOrNull()
    }

    internal fun JsonObject.bool(key: String): Boolean? {
        val value = this[key] as? JsonPrimitive ?: return null
        val content = value.contentOrNull?.trim()?.lowercase(Locale.ROOT) ?: return null
        return when (content) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }
}
