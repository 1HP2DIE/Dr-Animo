package com.animo.app.player.moviebox

import com.animo.app.domain.model.StreamContainer
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/** One stream from the mobile BFF `play-info/v2` answer (`data.streams[]`). */
data class MovieBoxNativeStream(
    val id: String,
    /** `DASH`, `HLS` or `MP4`. */
    val format: String,
    /** The response's `url`. May be the placeholder trap — prefer [MovieBoxNativeProtocol.manifestUrl]. */
    val url: String,
    /** Comma list of available ladder heights, e.g. `"1080,720,480"`. */
    val resolutions: String,
    val size: Long?,
    val duration: Long?,
    val codec: String?,
    /** Signed cookie (`Edge-Cache-Cookie=urlprefix=…:sign=…:t=…`) the CDN gate requires. */
    val signCookie: String,
    val signHeaderKey: String = "",
    val vipLocked: Boolean = false,
) {
    /** Highest height named in [resolutions], or 0 when the response names none. */
    val maxResolution: Int
        get() = resolutions.split(',').mapNotNull { it.trim().toIntOrNull() }.maxOrNull() ?: 0

    /** True when this row is the placeholder clip rather than the episode. */
    val placeholder: Boolean
        get() = MovieBoxPromo.isPlaceholder(
            url = url,
            duration = duration,
            size = size,
            id = id,
            signCookie = signCookie,
            resolutions = resolutions,
        )
}

/** Parsed `play-info/v2` answer. */
data class MovieBoxNativePlay(
    val streams: List<MovieBoxNativeStream>,
    val title: String? = null,
    val displayResolutions: String? = null,
    val cdnThrottleLevel: Int? = null,
)

/** One row from `resource/v2` (`data.list[]`) — a progressive MP4 mirror when a link is present. */
data class MovieBoxNativeResource(
    val id: String,
    val title: String,
    val link: String,
    val resolution: Int,
    val codec: String?,
    val size: Long?,
    val duration: Long?,
    val season: Int,
    val episode: Int,
    val linkType: Int?,
    val requiresMember: Boolean,
) {
    /** True when this row is the placeholder clip rather than the episode. */
    val placeholder: Boolean
        get() = MovieBoxPromo.isPlaceholder(url = link, duration = duration, size = size)
}

/** One row from the mobile BFF `POST /subject-api/search`. */
data class MovieBoxNativeItem(
    val subjectId: String,
    val subjectType: Int?,
    val title: String,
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

/** Parsed `GET /subject-api/get`. */
data class MovieBoxNativeSubject(
    val subjectId: String,
    val subjectType: Int?,
    val title: String,
    val releaseDate: String?,
    val runtimeSeconds: Long?,
)

/**
 * Wire + crypto for the MovieBox **native Android BFF** (`api6.aoneroom.com/wefeed-mobile-bff`).
 *
 * The native endpoints sign every request:
 * ```
 * canonical = METHOD\nACCEPT\nCONTENT_TYPE\nBODY_LEN\nTS_MS\nBODY_MD5\nPATH?SORTED_QUERY
 * x-tr-signature = "<ts_ms>|2|<base64(hmac_md5(base64_decode(secret), canonical))>"
 * X-Client-Token = "<ts_ms>,<md5(reverse(ts_ms))>"
 * ```
 * `ACCEPT` is `application/json`, `CONTENT_TYPE` is `application/json;charset=UTF-8`; the query is
 * sorted by key and joined as `k=v` without percent-encoding; `BODY_MD5`/`BODY_LEN` are empty for a
 * bodyless GET. The server also decides whether the caller is the real app by the `X-Client-Info`
 * JSON (its `device_id` is mandatory) — without that header `play-info/v2` answers the placeholder.
 *
 * The gateway secret is a public API configuration constant of the service (its replacement lives
 * in the service config, not in user-facing text); [MovieBoxNativeClient] takes it as a constructor
 * parameter so a rotated value is a config change rather than a code change.
 *
 * Pure JVM (`javax.crypto`, `java.security`, kotlinx.serialization): unit-testable without Android.
 */
object MovieBoxNativeProtocol {

    const val BASE_URL: String = "https://api6.aoneroom.com"
    const val MOBILE_PREFIX: String = "/wefeed-mobile-bff"

    /** Request identity the mobile BFF expects; also the UA for the native streams. */
    const val USER_AGENT: String = "MovieBoxPro/16.2.1 (Android 12; Pixel 6)"
    const val MOVIE_VERSION: String = "16.2.1"

    const val ACCEPT: String = "application/json"
    const val CONTENT_TYPE: String = "application/json;charset=UTF-8"

    /** Public API configuration constant of the service (rotated by the backend, not a secret slot). */
    const val DEFAULT_SECRET: String = "76iRl07s0xSN9jqmEWAt79EBJZulIQIsV64FZr2O"

    private const val BD_HASH_LIMIT = 100 * 1024
    private const val B64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ------------------------------------------------------------------ hashing / encoding

    /** Lower-case hex MD5 of [value]'s UTF-8 bytes. */
    fun md5Hex(value: String): String = md5Hex(value.toByteArray(Charsets.UTF_8))

    /** Lower-case hex MD5 of [bytes]. */
    fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /** Standard base64 decode without `java.util.Base64` (that API is 26+, minSdk is 24). */
    fun base64Decode(raw: String): ByteArray {
        val cleaned = raw.trim().replace('-', '+').replace('_', '/')
        val out = ByteArray(cleaned.length * 3 / 4 + 3)
        var accumulator = 0
        var bits = 0
        var written = 0
        for (ch in cleaned) {
            if (ch.isWhitespace() || ch == '=') continue
            val value = B64_ALPHABET.indexOf(ch)
            require(value >= 0) { "invalid base64 character" }
            accumulator = (accumulator shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[written++] = ((accumulator ushr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(written)
    }

    /** Standard base64 encode without `java.util.Base64` (minSdk 24). */
    fun base64Encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val b0 = bytes[index].toInt() and 0xFF
            val b1 = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else -1
            val b2 = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else -1
            out.append(B64_ALPHABET[b0 ushr 2])
            out.append(B64_ALPHABET[((b0 and 0x03) shl 4) or (if (b1 >= 0) b1 ushr 4 else 0)])
            out.append(if (b1 >= 0) B64_ALPHABET[((b1 and 0x0F) shl 2) or (if (b2 >= 0) b2 ushr 6 else 0)] else '=')
            out.append(if (b2 >= 0) B64_ALPHABET[b2 and 0x3F] else '=')
            index += 3
        }
        return out.toString()
    }

    // ------------------------------------------------------------------ request signing

    /** `X-Client-Token`: `<ts_ms>,<md5(reverse(ts_ms))>`. */
    fun clientToken(timestampMs: String): String =
        timestampMs + "," + md5Hex(timestampMs.reversed())

    /**
     * `PATH?SORTED_QUERY` — the one form used both for the request URL and for the signature, so
     * the two can never disagree. Values are not percent-encoded (ids, season and episode numbers).
     */
    fun pathAndQuery(path: String, query: List<Pair<String, String>>): String {
        if (query.isEmpty()) return path
        val sorted = query.sortedBy { it.first }
        return path + "?" + sorted.joinToString("&") { (key, value) -> "$key=$value" }
    }

    /** The canonical string the gateway signs. */
    fun canonical(
        method: String,
        pathAndQuery: String,
        body: String?,
        timestampMs: String,
        accept: String = ACCEPT,
        contentType: String = CONTENT_TYPE,
    ): String {
        val bytes = body?.toByteArray(Charsets.UTF_8)
        val hasBody = bytes != null && bytes.isNotEmpty()
        val bodyLength = if (hasBody) bytes!!.size.toString() else ""
        val bodyMd5 = if (hasBody) md5Hex(bytes!!.copyOf(minOf(bytes.size, BD_HASH_LIMIT))) else ""
        return listOf(
            method.uppercase(),
            accept,
            contentType,
            bodyLength,
            timestampMs,
            bodyMd5,
            pathAndQuery,
        ).joinToString("\n")
    }

    /** `base64(hmac_md5(base64_decode(secret), canonical))`. */
    fun signature(secret: String, canonical: String): String {
        val key = base64Decode(secret)
        val mac = Mac.getInstance("HmacMD5")
        mac.init(SecretKeySpec(key, "HmacMD5"))
        return base64Encode(mac.doFinal(canonical.toByteArray(Charsets.UTF_8)))
    }

    /** Full `x-tr-signature` header value: `<ts_ms>|2|<signature>`. */
    fun signatureHeader(
        secret: String,
        method: String,
        pathAndQuery: String,
        body: String?,
        timestampMs: String,
    ): String {
        val canonical = canonical(method, pathAndQuery, body, timestampMs)
        return "$timestampMs|2|${signature(secret, canonical)}"
    }

    /** A fresh 32-hex device id for a process. */
    fun newDeviceId(): String = UUID.randomUUID().toString().replace("-", "")

    /**
     * `X-Client-Info`: the device/app identity JSON. Its `device_id` is what the server checks as
     * "DeviceId" on visitor-login, and the header as a whole is what separates the real
     * `play-info/v2` answer from the placeholder clip.
     */
    fun clientInfo(deviceId: String): String = buildJsonObject {
        put("package_name", JsonPrimitive("com.community.oneroom"))
        put("version_name", JsonPrimitive("3.0.03.0529.03"))
        put("version_code", JsonPrimitive(50020042))
        put("os", JsonPrimitive("android"))
        put("os_version", JsonPrimitive("12"))
        put("install_ch", JsonPrimitive("ps"))
        put("device_id", JsonPrimitive(deviceId))
        put("install_store", JsonPrimitive("ps"))
        put("gaid", JsonPrimitive(UUID.nameUUIDFromBytes("gaid:$deviceId".toByteArray()).toString()))
        put("brand", JsonPrimitive("Redmi"))
        put("model", JsonPrimitive("2201117TG"))
        put("system_language", JsonPrimitive("en"))
        put("net", JsonPrimitive("NETWORK_WIFI"))
        put("region", JsonPrimitive("US"))
        put("timezone", JsonPrimitive("America/New_York"))
        put("sp_code", JsonPrimitive("40401"))
        put("X-Play-Mode", JsonPrimitive("2"))
    }.toString()

    // ------------------------------------------------------------------ signCookie decoding

    /**
     * Decodes the base directory out of a `signCookie`
     * (`Edge-Cache-Cookie=urlprefix=<base64>:sign=…:t=…` → `https://…/path/`).
     *
     * The response's `url` field is not trustworthy on its own: the real path is this prefix plus
     * the manifest name. `null` when the cookie carries no `urlprefix`.
     */
    fun urlPrefix(signCookie: String): String? {
        val marker = signCookie.indexOf("urlprefix=")
        if (marker < 0) return null
        val encoded = signCookie.substring(marker + "urlprefix=".length).substringBefore(':')
            .trim()
        if (encoded.isEmpty()) return null
        val decoded = runCatching { String(base64Decode(encoded), Charsets.UTF_8) }.getOrNull()
            ?: return null
        return decoded.trim().takeIf { it.startsWith("http") }
    }

    /**
     * The playable manifest URL for a native stream: decoded `urlprefix` + `index.mpd` (DASH) or
     * `index.m3u8` (HLS). Falls back to the response's `url` only when no prefix is present and
     * the URL is not the placeholder host.
     */
    fun manifestUrl(stream: MovieBoxNativeStream): String? {
        val prefix = urlPrefix(stream.signCookie)
        val format = stream.format.trim().uppercase()
        if (prefix != null) {
            val dir = if (prefix.endsWith("/")) prefix else "$prefix/"
            return when (format) {
                "DASH" -> dir + "index.mpd"
                "HLS" -> dir + "index.m3u8"
                else -> stream.url.trim().takeIf { it.isNotEmpty() } ?: (dir + "index.mpd")
            }
        }
        val url = stream.url.trim()
        if (url.isEmpty() || MovieBoxPromo.isPlaceholderUrl(url)) return null
        return url
    }

    /** `DASH`, `HLS` or a progressive file, from the stream's `format` (and its URL as a hint). */
    fun containerOf(format: String, url: String = ""): StreamContainer = when {
        format.trim().equals("DASH", ignoreCase = true) -> StreamContainer.DASH
        format.trim().equals("HLS", ignoreCase = true) -> StreamContainer.HLS
        url.substringBefore('?').endsWith(".mpd", ignoreCase = true) -> StreamContainer.DASH
        url.substringBefore('?').endsWith(".m3u8", ignoreCase = true) -> StreamContainer.HLS
        else -> StreamContainer.PROGRESSIVE
    }

    // ------------------------------------------------------------------ wire parsing

    private fun parse(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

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

    /** `data.token` from `POST /user-api/visitor-login`. */
    fun parseLoginToken(body: String): String? =
        parse(body)?.obj("data")?.str("token")?.trim()?.takeIf { it.isNotEmpty() }

    /** Envelope `code` for error reporting (`0` = ok). */
    fun errorCode(body: String): Int? = parse(body)?.int("code")

    fun errorMessage(body: String): String? =
        parse(body)?.str("message")?.trim()?.takeIf { it.isNotEmpty() }

    /** `data.streams[]` of `play-info/v2`. */
    fun parsePlayInfoV2(body: String): MovieBoxNativePlay {
        val data = parse(body)?.obj("data")
            ?: return MovieBoxNativePlay(streams = emptyList())
        val streams = data.items("streams").mapNotNull { item ->
            val url = item.str("url")?.trim().orEmpty()
            val signCookie = item.str("signCookie")?.trim().orEmpty()
            if (url.isEmpty() && signCookie.isEmpty()) return@mapNotNull null
            MovieBoxNativeStream(
                id = item.str("id")?.trim().orEmpty(),
                format = item.str("format")?.trim().orEmpty(),
                url = url,
                resolutions = item.str("resolutions")?.trim().orEmpty(),
                size = item.long("size"),
                duration = item.long("duration"),
                codec = item.str("codecName") ?: item.str("codec"),
                signCookie = signCookie,
                signHeaderKey = item.str("signHeaderKey")?.trim().orEmpty(),
                vipLocked = item.bool("vipLocked") ?: false,
            )
        }
        return MovieBoxNativePlay(
            streams = streams,
            title = data.str("title"),
            displayResolutions = data.str("displayResolutions"),
            cdnThrottleLevel = data.int("cdnThrottleLevel"),
        )
    }

    /** `data.list[]` of `resource/v2` — only rows that carry a link are returned. */
    fun parseResourceV2(body: String): List<MovieBoxNativeResource> {
        val data = parse(body)?.obj("data") ?: return emptyList()
        return data.items("list").mapNotNull { item ->
            val link = item.str("resourceLink")?.trim().orEmpty()
            if (link.isEmpty()) return@mapNotNull null
            MovieBoxNativeResource(
                id = item.str("resourceId")?.trim().orEmpty(),
                title = item.str("title")?.trim().orEmpty(),
                link = link,
                resolution = item.int("resolution") ?: 0,
                codec = item.str("codecName"),
                size = item.long("size"),
                duration = item.long("duration"),
                season = item.int("se") ?: 0,
                episode = item.int("ep") ?: 0,
                linkType = item.int("linkType"),
                requiresMember = (item.int("requireMemberType") ?: 0) > 0,
            )
        }
    }

    /** `data.items[]` of `POST /subject-api/search`. */
    fun parseSearch(body: String): List<MovieBoxNativeItem> {
        val data = parse(body)?.obj("data") ?: return emptyList()
        return data.items("items").mapNotNull { item ->
            val subjectId = item.str("subjectId")?.trim().orEmpty()
            if (subjectId.isEmpty()) return@mapNotNull null
            MovieBoxNativeItem(
                subjectId = subjectId,
                subjectType = item.int("subjectType"),
                title = item.str("title")?.trim().orEmpty(),
                releaseDate = item.str("releaseDate"),
                hasResource = item.bool("hasResource"),
            )
        }
    }

    /** `GET /subject-api/get` — only the fields the native fallback needs. */
    fun parseSubject(body: String): MovieBoxNativeSubject? {
        val data = parse(body)?.obj("data") ?: return null
        val subjectId = data.str("subjectId")?.trim().orEmpty()
        if (subjectId.isEmpty()) return null
        return MovieBoxNativeSubject(
            subjectId = subjectId,
            subjectType = data.int("subjectType"),
            title = data.str("title")?.trim().orEmpty(),
            releaseDate = data.str("releaseDate"),
            runtimeSeconds = parseRuntimeSeconds(data.str("duration")),
        )
    }

    /**
     * Runtime as the APIs report it: plain seconds (`"8340"`) or the human form the mobile BFF
     * uses (`"2h 19m"`, `"23m"`). `null` for `0` and blanks.
     */
    fun parseRuntimeSeconds(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        text.toLongOrNull()?.let { return it.takeIf { seconds -> seconds > 0 } }
        val hours = HOURS.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val minutes = MINUTES.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val seconds = SECONDS.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val total = hours * 3600 + minutes * 60 + seconds
        return total.takeIf { it > 0 }
    }

    private val HOURS = Regex("""(\d+)\s*h""")
    private val MINUTES = Regex("""(\d+)\s*m""")
    private val SECONDS = Regex("""(\d+)\s*s""")
}

/**
 * Recognises the placeholder clip the MovieBox APIs hand out instead of the episode.
 *
 * Measured live on 2026-12-26:
 *  - the clip is `https://macdn.aoneroom.com/other/2026/10/10/80da…mp4`, 824,720 bytes, 23 s,
 *    `h264`, `resolutions: ""`, `id: "1"` on the H5 BFF;
 *  - the native BFF answers the same clip (3 rows, same URL, real ids) with empty `signCookie`
 *    whenever `X-Client-Info` is missing.
 *
 * A stream is a placeholder when its URL is on that host/path, when it is the fixed 23 s /
 * 824,720 B clip, or when it carries the H5 "id 1, no resolutions, no signCookie" shape. A real
 * older H5 rendition can also have an empty `signCookie`, so that signal is never used alone.
 */
object MovieBoxPromo {

    const val PLACEHOLDER_SECONDS: Long = 23L
    const val PLACEHOLDER_BYTES: Long = 824_720L

    private const val PLACEHOLDER_HOST = "macdn.aoneroom.com"
    private const val PLACEHOLDER_PATH = "other/"

    /** True when [url] is the placeholder host/path (`macdn.aoneroom.com/other/…`). */
    fun isPlaceholderUrl(url: String): Boolean {
        val rest = url.trim().substringAfter("://", "")
        if (rest.isEmpty()) return false
        val host = rest.substringBefore('/').substringBefore(':').lowercase()
        val path = rest.substringAfter('/', "")
        return host == PLACEHOLDER_HOST && path.startsWith(PLACEHOLDER_PATH)
    }

    /**
     * Whether one stream row is the placeholder clip. [signCookie] is only a corroborating signal:
     * a real older H5 stream can have an empty cookie too.
     */
    fun isPlaceholder(
        url: String,
        duration: Long?,
        size: Long?,
        id: String? = null,
        signCookie: String? = null,
        resolutions: String? = null,
    ): Boolean {
        if (isPlaceholderUrl(url)) return true
        val exactClip = duration == PLACEHOLDER_SECONDS && size == PLACEHOLDER_BYTES
        if (exactClip) return true
        val tinyClip = duration != null && duration in 1..PLACEHOLDER_SECONDS &&
            size != null && size in 1..PLACEHOLDER_BYTES
        if (tinyClip && signCookie.isNullOrBlank()) return true
        // H5 placeholder shape: a single row id "1" with no resolutions and no signed cookie.
        if (id == "1" && resolutions.isNullOrBlank() && signCookie.isNullOrBlank()) return true
        return false
    }

    /**
     * True when several "resolutions" collapse onto one URL — the placeholder fanned out as a
     * ladder rather than a real set of renditions.
     */
    fun collapseToSingleUrl(urls: List<String>): Boolean {
        val distinct = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return distinct.size == 1 && urls.size > 1
    }

    /**
     * True when a stream's duration cannot be the title: the placeholder is 23 s while the H5
     * detail reports the real runtime (e.g. 8,340 s). [runtimeSeconds] must be > 0 to judge.
     */
    fun conflictsWithRuntime(durationSeconds: Long?, runtimeSeconds: Long?): Boolean {
        if (durationSeconds == null || runtimeSeconds == null) return false
        if (durationSeconds <= 0 || runtimeSeconds <= 0) return false
        val tolerance = maxOf(90L, runtimeSeconds / 6)
        return kotlin.math.abs(durationSeconds - runtimeSeconds) > tolerance
    }
}
