package com.animo.app.player.moviebox

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** One row returned by MovieBox `POST /subject/search`. */
data class MovieBoxItem(
    val subjectId: String,
    /** MovieBox: 1 = movie, 2 = series, other = unknown. */
    val subjectType: Int?,
    val title: String,
    val detailPath: String,
    val releaseDate: String?,
    val hasResource: Boolean?,
) {
    val isSeries: Boolean?
        get() = when (subjectType) {
            1 -> false
            2 -> true
            else -> null
        }
}

/**
 * One language entry from `GET /detail` (`subject.dubs[]`).
 *
 * MovieBox carries a dub as a **separate subject**: [subjectId] + [detailPath] for the language are
 * sent to `/subject/play`, while the parent subject only lists them here. `type` 0 = dub, 1 = sub.
 */
data class MovieBoxDub(
    val subjectId: String,
    val detailPath: String,
    val lanCode: String?,
    val lanName: String?,
    val original: Boolean,
    val type: Int?,
)

data class MovieBoxSeason(
    val number: Int,
    val maxEpisode: Int?,
)

/** Parsed `GET /detail`. */
data class MovieBoxDetail(
    val subjectId: String,
    val subjectType: Int?,
    val title: String,
    val releaseDate: String?,
    val dubs: List<MovieBoxDub>,
    val seasons: List<MovieBoxSeason>,
    /** `subject.duration` in seconds; `null` when the API reports 0/unknown (common for series). */
    val runtimeSeconds: Long? = null,
)

/** One playable MP4 rendition from `GET /subject/play` `data.streams[]`. */
data class MovieBoxStream(
    val id: String,
    val format: String,
    val url: String,
    val resolution: Int,
    val size: Long?,
    val duration: Long?,
    val codec: String?,
    val vipLocked: Boolean,
    /** Signed CDN cookie; empty on the placeholder clip. */
    val signCookie: String = "",
)

/** One subtitle entry from `GET /subject/caption`. */
data class MovieBoxCaption(
    val id: String,
    val lan: String?,
    val lanName: String?,
    val url: String,
)

/** One parsed `GET /subject/play` answer. */
data class MovieBoxPlay(
    val streams: List<MovieBoxStream>,
    val hasResource: Boolean?,
)

/**
 * Wire parsing for the MovieBox H5 BFF (`wefeed-h5api-bff`).
 *
 * Pure JVM: no Android imports, no network. The field names below were captured live on
 * 2026-12-16 (see `research/movie-sources/01-moviebox.md`). Every parser is lenient: a missing
 * branch yields an empty list/null instead of throwing, so a schema tweak degrades to "no match"
 * rather than crashing the server menu.
 */
object MovieBoxProtocol {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parse(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonObject.obj(key: String): JsonObject? =
        (this[key] as? JsonObject)

    private fun JsonObject.arr(key: String): JsonArray? =
        (this[key] as? JsonArray)

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.int(key: String): Int? = str(key)?.trim()?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? = str(key)?.trim()?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? = when (str(key)?.trim()?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    private fun JsonObject.items(key: String): List<JsonObject> =
        arr(key)?.mapNotNull { it as? JsonObject }.orEmpty()

    /** `x-user` response header (`{"token":"…","userId":…}`) → bearer JWT. */
    fun parseBearer(xUserHeader: String?): String? {
        val raw = xUserHeader?.trim().orEmpty()
        if (raw.isEmpty()) return null
        parse(raw)?.str("token")?.takeIf { it.isNotBlank() }?.let { return it }
        // Some deployments hand back the bare JWT.
        if (raw.startsWith("eyJ") && raw.count { it == '.' } >= 2) return raw
        return null
    }

    fun parseSearch(body: String): List<MovieBoxItem> {
        val data = parse(body)?.obj("data") ?: return emptyList()
        return data.items("items").mapNotNull { item ->
            val subjectId = item.str("subjectId")?.trim().orEmpty()
            val detailPath = item.str("detailPath")?.trim().orEmpty()
            if (subjectId.isEmpty() || detailPath.isEmpty()) return@mapNotNull null
            MovieBoxItem(
                subjectId = subjectId,
                subjectType = item.int("subjectType"),
                title = item.str("title")?.trim().orEmpty(),
                detailPath = detailPath,
                releaseDate = item.str("releaseDate"),
                hasResource = item.bool("hasResource"),
            )
        }
    }

    fun parseDetail(body: String): MovieBoxDetail? {
        val data = parse(body)?.obj("data") ?: return null
        val subject = data.obj("subject") ?: return null
        val dubs = subject.items("dubs").mapNotNull { dub ->
            val subjectId = dub.str("subjectId")?.trim().orEmpty()
            val detailPath = dub.str("detailPath")?.trim().orEmpty()
            if (subjectId.isEmpty() || detailPath.isEmpty()) return@mapNotNull null
            MovieBoxDub(
                subjectId = subjectId,
                detailPath = detailPath,
                lanCode = dub.str("lanCode"),
                lanName = dub.str("lanName"),
                original = dub.bool("original") ?: false,
                type = dub.int("type"),
            )
        }
        val seasons = data.obj("resource")?.items("seasons").orEmpty().mapNotNull { season ->
            val number = season.int("se")
                ?: season.int("season")
                ?: season.int("number")
                ?: return@mapNotNull null
            MovieBoxSeason(
                number = number,
                maxEpisode = season.int("maxEp")
                    ?: season.int("maxEpisode")
                    ?: season.int("episodes")
                    ?: season.int("epCount"),
            )
        }
        return MovieBoxDetail(
            subjectId = subject.str("subjectId")?.trim().orEmpty(),
            subjectType = subject.int("subjectType"),
            title = subject.str("title")?.trim().orEmpty(),
            releaseDate = subject.str("releaseDate"),
            dubs = dubs,
            seasons = seasons,
            runtimeSeconds = MovieBoxNativeProtocol.parseRuntimeSeconds(subject.str("duration")),
        )
    }

    /** `GET /media-player/get-domain` → the player origin (e.g. `https://mzfi.me/`). */
    fun parseDomain(body: String): String? =
        parse(body)?.str("data")?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") }

    fun parsePlay(body: String): MovieBoxPlay {
        val data = parse(body)?.obj("data")
            ?: return MovieBoxPlay(streams = emptyList(), hasResource = null)
        val streams = buildList {
            addAll(parseStreams(data, "streams"))
            addAll(parseStreams(data, "hls"))
            addAll(parseStreams(data, "dash"))
        }.distinctBy { it.id.ifEmpty { it.url } }
        return MovieBoxPlay(streams = streams, hasResource = data.bool("hasResource"))
    }

    private fun parseStreams(data: JsonObject, key: String): List<MovieBoxStream> =
        data.items(key).mapNotNull { stream ->
            val url = stream.str("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            MovieBoxStream(
                id = stream.str("id")?.trim().orEmpty(),
                format = stream.str("format")?.trim().orEmpty().ifEmpty { "MP4" },
                url = url,
                resolution = parseResolution(stream.str("resolutions")
                    ?: stream.str("resolution")
                    ?: stream.str("quality")),
                size = stream.long("size"),
                duration = stream.long("duration"),
                codec = stream.str("codecName") ?: stream.str("codec"),
                vipLocked = stream.bool("vipLocked") ?: false,
                signCookie = stream.str("signCookie")?.trim().orEmpty(),
            )
        }

    private fun parseResolution(raw: String?): Int {
        val text = raw?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return 0
        return text.filter { it.isDigit() }.toIntOrNull() ?: 0
    }

    fun parseCaptions(body: String): List<MovieBoxCaption> {
        val data = parse(body)?.obj("data") ?: return emptyList()
        return data.items("captions").mapNotNull { caption ->
            val url = caption.str("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            MovieBoxCaption(
                id = caption.str("id")?.trim().orEmpty(),
                lan = caption.str("lan"),
                lanName = caption.str("lanName"),
                url = url,
            )
        }
    }

    /**
     * Player-page Referer the CDN gate expects on `/subject/play` and every MP4 request.
     *
     * Measured shape (2026-12-16):
     * `<domain>/spa/videoPlayPage/movies/<slug>?id=<subjectId>&type=/movie/detail&detailSe=0&detailEp=0&lang=en`
     * for films, and `…/tv/<slug>?…&type=/tv/detail&detailSe=<se>&detailEp=<ep>…` for episodes.
     */
    fun playerReferer(
        domain: String,
        detailPath: String,
        subjectId: String,
        season: Int,
        episode: Int,
        isSeries: Boolean,
        lang: String = "en",
    ): String {
        val base = domain.trim().trimEnd('/')
        val section = if (isSeries) "tv" else "movies"
        val type = if (isSeries) "/tv/detail" else "/movie/detail"
        return "$base/spa/videoPlayPage/$section/$detailPath" +
            "?id=$subjectId&type=$type&detailSe=$season&detailEp=$episode&lang=$lang"
    }

    /**
     * SRT → WebVTT for Media3. The cues themselves are valid WebVTT once the comma decimal
     * separator is replaced and the header is present; numeric cue identifiers are allowed.
     */
    fun srtToVtt(srt: String): String {
        val body = srt.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val converted = TIMESTAMP.replace(body) { "${it.groupValues[1]}.${it.groupValues[2]}" }
        return if (converted.trimStart().startsWith("WEBVTT", ignoreCase = true)) {
            converted
        } else {
            "WEBVTT\n\n$converted"
        }
    }

    private val TIMESTAMP = Regex("""(\d{2}:\d{2}:\d{2}),(\d{3})""")

    /** Exposed for tests/diagnostics: whether the body looks like a MovieBox error envelope. */
    fun errorMessage(body: String): String? = parse(body)?.str("message")?.takeIf { it.isNotBlank() }
}
