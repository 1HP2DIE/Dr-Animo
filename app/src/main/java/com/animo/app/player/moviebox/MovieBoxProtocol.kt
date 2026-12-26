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
    /** Real runtime of the subject in seconds (e.g. 8340 for a 139-minute film), when published. */
    val runtimeSeconds: Long? = null,
) {
    /** Alias for callers that read the runtime as `duration`. */
    val duration: Long? get() = runtimeSeconds
}

/** One playable rendition from `GET /subject/play` `data.streams[]`. */
data class MovieBoxStream(
    val id: String,
    val format: String,
    val url: String,
    val resolution: Int,
    val size: Long?,
    val duration: Long?,
    val codec: String?,
    val vipLocked: Boolean,
    /** Signed CDN cookie; may carry a base64 `urlprefix=` for the real manifest. */
    val signCookie: String = "",
    val signHeaderKey: String = "",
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
    val freeNum: Int? = null,
    val limited: Boolean? = null,
    val limitedCode: String = "",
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
            addAll(parseStreams(data, "streams", defaultFormat = "MP4"))
            addAll(parseStreams(data, "hls", defaultFormat = "HLS"))
            addAll(parseStreams(data, "dash", defaultFormat = "DASH"))
        }.distinctBy { it.id.ifEmpty { it.url } }
        return MovieBoxPlay(
            streams = streams,
            hasResource = data.bool("hasResource"),
            freeNum = data.int("freeNum"),
            limited = data.bool("limited"),
            limitedCode = data.str("limitedCode")?.trim().orEmpty(),
        )
    }

    private fun parseStreams(
        data: JsonObject,
        key: String,
        defaultFormat: String = "MP4",
    ): List<MovieBoxStream> =
        data.items(key).mapNotNull { stream ->
            val url = stream.str("url")?.trim().orEmpty()
            if (url.isEmpty()) return@mapNotNull null
            MovieBoxStream(
                id = stream.str("id")?.trim().orEmpty(),
                format = stream.str("format")?.trim().orEmpty().ifEmpty { defaultFormat },
                url = url,
                resolution = parseResolution(stream.str("resolutions")
                    ?: stream.str("resolution")
                    ?: stream.str("quality")),
                size = stream.long("size"),
                duration = stream.long("duration"),
                codec = stream.str("codecName") ?: stream.str("codec"),
                vipLocked = stream.bool("vipLocked") ?: false,
                signCookie = stream.str("signCookie")?.trim().orEmpty(),
                signHeaderKey = stream.str("signHeaderKey")?.trim().orEmpty(),
            )
        }

    /** Host and path prefix of the 23-second promotional placeholder the H5 play endpoint serves. */
    private const val PROMO_HOST = "macdn.aoneroom.com"
    private const val PROMO_MAX_DURATION_SECONDS = 60L
    private const val PROMO_MAX_SIZE_BYTES = 5L * 1024 * 1024

    /**
     * True when [stream] looks like MovieBox's own promotional placeholder instead of the title:
     * stream id `"1"`, a `macdn.aoneroom.com/other/…` URL, an unresolutioned clip of ≤60 s while the
     * subject runs longer, or a sub-5 MB file. Verified live on 2026-12-26: `/subject/play`
     * answered every title with a single 23 s / 824,720 B `id:"1"` stream on that host.
     */
    fun isPromoStream(stream: MovieBoxStream, subjectDuration: Long? = null): Boolean {
        if (stream.id.trim() == "1") return true
        if (isPromoUrl(stream.url)) return true
        val duration = stream.duration
        if (stream.resolution <= 0 && duration != null && duration in 1..PROMO_MAX_DURATION_SECONDS &&
            (subjectDuration == null || subjectDuration > duration)
        ) {
            return true
        }
        val size = stream.size
        if (size != null && size in 1 until PROMO_MAX_SIZE_BYTES) return true
        return false
    }

    private fun isPromoUrl(raw: String): Boolean {
        val url = raw.trim()
        if (url.isEmpty()) return false
        val parsed = runCatching {
            val uri = java.net.URI(url)
            val host = uri.host?.lowercase().orEmpty()
            val path = uri.path.orEmpty().lowercase()
            host == PROMO_HOST && path.contains("/other/")
        }.getOrNull()
        return parsed ?: url.lowercase().contains("$PROMO_HOST/other/")
    }

    /**
     * Returns [stream] with the real media URL, or null when it is a promotional placeholder and no
     * real path is recoverable. When `signCookie` carries a base64 `urlprefix=` (CloudFront/signed
     * delivery), the constructed `index.mpd` / `index.m3u8` manifest replaces a dummy or absent URL.
     */
    fun resolveStream(stream: MovieBoxStream, subjectDuration: Long? = null): MovieBoxStream? {
        val prefix = decodeUrlPrefix(stream.signCookie)
        if (prefix != null && (stream.url.isBlank() || isPromoStream(stream, subjectDuration))) {
            return stream.copy(url = manifestUrl(prefix, stream.format))
        }
        if (stream.url.isBlank() || isPromoStream(stream, subjectDuration)) return null
        return stream
    }

    /**
     * Extracts the base64 `urlprefix=` hidden in a `signCookie` string and decodes it to the real
     * CDN base path. Defensive: accepts percent-encoded, padded/unpadded, standard or URL-safe
     * base64, and returns null unless the decoded value is an http(s) URL.
     */
    fun decodeUrlPrefix(signCookie: String?): String? {
        val raw = signCookie?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val marker = "urlprefix="
        val start = raw.indexOf(marker, ignoreCase = true)
        if (start < 0) return null
        val rest = raw.substring(start + marker.length)
        val stop = rest.indexOfFirst { it == ';' || it == '&' || it == ' ' || it == '"' || it == '\'' || it == ',' || it == '\n' || it == '\r' }
        var value = if (stop >= 0) rest.substring(0, stop) else rest
        value = value.trim().trim('"', '\'')
        if (value.isEmpty()) return null
        if (value.contains('%')) {
            value = runCatching { java.net.URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        }
        if (value.startsWith("http://") || value.startsWith("https://")) return value.trimEnd('/')
        val base64 = value.replace(' ', '+')
        val padded = base64 + "=".repeat((4 - base64.length % 4) % 4)
        val bytes = runCatching { java.util.Base64.getDecoder().decode(padded) }.getOrNull()
            ?: runCatching { java.util.Base64.getUrlDecoder().decode(padded) }.getOrNull()
            ?: return null
        val text = runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()?.trim()?.trimEnd('/') ?: return null
        return text.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    private fun manifestUrl(prefix: String, format: String): String {
        val base = prefix.trimEnd('/') + "/"
        val upper = format.uppercase()
        val manifest = if (upper.contains("HLS") || upper.contains("M3U8")) "index.m3u8" else "index.mpd"
        return base + manifest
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
