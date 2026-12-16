package com.animo.app.player.castle

import com.animo.app.domain.model.ServerLanguage
import com.animo.app.player.fallback.FallbackLanguages
import com.animo.app.player.fallback.FallbackMatch
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Pure wire format of the Castle (hlowb) API, verified live on 2026-12-16.
 *
 * ```
 * GET  /v0.1/system/getSecurityKey/1?channel=IndiaA&clientType=1&lang=en-US   → {"data":"<base64>"}
 * key  = base64decode(data) + "T!BgJB", first 16 bytes = AES-128-CBC key AND IV (PKCS7)
 * GET  /film-api/v1.1.0/movie/searchByKeyword?…keyword=<title year>…          → encrypted JSON
 * GET  /film-api/v1.9.9/movie?…movieId=<id>…                                  → encrypted detail
 * POST /film-api/v2.0.1/movie/getVideo2?…  body {movieId, episodeId, languageId…} → encrypted video
 * ```
 *
 * Everything here is a parser or crypto helper: no HTTP, no Android, no host literals. The host is
 * passed in by [CastleSource] from the encrypted vault.
 */
object CastleProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Encrypted responses carry plain standard base64; URL-safe characters are tolerated too. */
    private const val BASE64_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val BASE64_LOOKUP = IntArray(128) { -1 }.also { table ->
        BASE64_ALPHABET.forEachIndexed { index, ch -> table[ch.code] = index }
        table['-'.code] = 62
        table['_'.code] = 63
    }

    private const val KEY_SUFFIX = "T!BgJB"
    private val HUGE_NUMBER = Regex("""([:{,\[]\s*)(\d{16,})""")
    private val DIGITS = Regex("""\d+""")

    // ------------------------------------------------------------------ crypto

    /**
     * Derives the 16-byte AES key (and IV, they are the same bytes) from the security-key payload.
     *
     * `base64decode(data) + "T!BgJB"`, first 16 bytes; short input is zero-padded like the reference
     * implementation, malformed base64 throws [IllegalArgumentException].
     */
    fun deriveKey(securityKeyData: String): ByteArray {
        val decoded = base64Decode(securityKeyData)
        val suffix = KEY_SUFFIX.toByteArray(Charsets.UTF_8)
        val combined = ByteArray(decoded.size + suffix.size)
        decoded.copyInto(combined, 0)
        suffix.copyInto(combined, decoded.size)
        if (combined.size >= KEY_LENGTH) return combined.copyOfRange(0, KEY_LENGTH)
        return combined.copyOf(KEY_LENGTH)
    }

    /**
     * Decrypts one encrypted payload. [cipherText] may be the raw base64 body or the JSON envelope
     * `{"data":"<base64>"}`. Padding failures surface as exceptions so [CastleSource] can re-fetch
     * the security key once.
     */
    fun decrypt(cipherText: String, key: ByteArray): String {
        require(key.size == KEY_LENGTH) { "castle key must be $KEY_LENGTH bytes" }
        val decoded = base64Decode(extractCipher(cipherText))
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            IvParameterSpec(key),
        )
        return String(cipher.doFinal(decoded), Charsets.UTF_8)
    }

    /** `{"code":200,"data":"<base64>"}` → `<base64>`; raw cipher text is returned trimmed. */
    fun extractCipher(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("{")) {
            val obj = parseObject(trimmed) ?: return trimmed
            val data = obj["data"]
            if (data is JsonPrimitive) {
                val value = data.contentOrNull?.trim()
                if (!value.isNullOrEmpty()) return value
            }
        }
        return trimmed
    }

    /** Standard base64 decode without `java.util.Base64` (API 26+, minSdk is 24). */
    internal fun base64Decode(raw: String): ByteArray {
        val cleaned = raw.trim()
        val out = ByteArray(cleaned.length * 3 / 4 + 3)
        var accumulator = 0
        var bits = 0
        var written = 0
        for (ch in cleaned) {
            if (ch.isWhitespace() || ch == '=') continue
            val code = ch.code
            val value = if (code in BASE64_LOOKUP.indices) BASE64_LOOKUP[code] else -1
            require(value >= 0) { "invalid base64 character in castle payload" }
            accumulator = (accumulator shl 6) or value
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out[written++] = ((accumulator ushr bits) and 0xFF).toByte()
            }
        }
        return out.copyOf(written)
    }

    // ------------------------------------------------------------------ security key

    /** Parses `{"code":200,"msg":"OK","data":"ZkpBVG0qa2dmSg=="}`. `null` on a non-200 / no key. */
    fun securityKey(body: String): String? {
        val obj = parseObject(body) ?: return null
        val code = obj.int("code")
        if (code != null && code != 200) return null
        val data = obj["data"]
        return (data as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    // ------------------------------------------------------------------ data models

    data class SearchRow(
        val id: String,
        val title: String,
        val movieType: String = "",
        val year: Int? = null,
    )

    data class Track(
        val languageId: String,
        val languageName: String = "",
        val abbreviate: String = "",
        val existIndividualVideo: Boolean? = null,
    ) {
        val languageCode: String?
            get() = FallbackLanguages.normalize(abbreviate) ?: FallbackLanguages.normalize(languageName)
    }

    data class Episode(
        val id: String,
        val number: Int? = null,
        val tracks: List<Track> = emptyList(),
    )

    data class Season(val movieId: String, val number: Int)

    data class Detail(
        val title: String = "",
        val movieType: String = "",
        val episodes: List<Episode> = emptyList(),
        val seasons: List<Season> = emptyList(),
        val tracks: List<Track> = emptyList(),
    )

    data class Video(val videoUrl: String, val expireTime: Long? = null)

    // ------------------------------------------------------------------ parsers

    /** `data.rows[]` of the decrypted search response. Broken rows are skipped, never fatal. */
    fun searchRows(json: String): List<SearchRow> {
        val root = parseObject(json) ?: return emptyList()
        val data = root["data"] as? JsonObject ?: root
        val rows = (data["rows"] as? JsonArray)
            ?: (root["rows"] as? JsonArray)
            ?: return emptyList()
        return rows.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id", "movieId", "redirectId", "redirectIdStr") ?: return@mapNotNull null
            val title = obj.str("title", "name", "movieName") ?: return@mapNotNull null
            val type = obj.str("movieType", "type", "contentType").orEmpty()
            val year = obj.int("year", "releaseYear", "release_year")
                ?: FallbackMatch.yearIn(obj.str("releaseDate", "releaseTime", "publishDate", "release_date"))
            SearchRow(id = id, title = title, movieType = type, year = year)
        }
    }

    /**
     * Best row for [title]/[year]/[isSeries], or `null` when nothing matches.
     *
     * Scoring: normalised title (exact 100, strict prefix 60, majority token overlap 20..59), a
     * year match adds 30 (off-by-more deducts 25), and a movieType consistent with the MovieLink
     * row's shape adds 15 (a mismatch deducts 15). A row whose title does not match at all is never
     * returned, so a search returning only partial matches plays nothing rather than the wrong film.
     */
    fun match(
        rows: List<SearchRow>,
        title: String,
        year: Int?,
        isSeries: Boolean?,
    ): SearchRow? {
        var best: SearchRow? = null
        var bestScore = Int.MIN_VALUE
        for (row in rows) {
            val score = FallbackMatch.score(
                candidateTitle = row.title,
                wantedTitle = title,
                candidateYear = row.year,
                wantedYear = year,
                candidateIsSeries = FallbackMatch.isSeriesType(row.movieType),
                wantedIsSeries = isSeries,
            )
            if (score > bestScore) {
                bestScore = score
                best = row
            }
        }
        return best?.takeIf { FallbackMatch.isAcceptable(bestScore) }
    }

    /** Parses the decrypted detail payload: title, episodes (with their tracks) and seasons. */
    fun detail(json: String): Detail? {
        val root = parseObject(json) ?: return null
        val data = root["data"] as? JsonObject ?: root
        val episodesArray = data["episodes"] as? JsonArray
        val seasonsArray = data["seasons"] as? JsonArray
        val episodes = episodesArray?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id", "episodeId", "videoId") ?: return@mapNotNull null
            Episode(
                id = id,
                number = obj.int("number", "episodeNumber", "episode", "epNum", "sort"),
                tracks = tracksOf(obj["tracks"]),
            )
        }.orEmpty()
        val seasons = seasonsArray?.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val movieId = obj.str("movieId", "id") ?: return@mapIndexedNotNull null
            val number = obj.int("number", "seasonNumber", "season", "sNum") ?: (index + 1)
            Season(movieId = movieId, number = number)
        }.orEmpty()
        val title = data.str("title", "name").orEmpty()
        val movieType = data.str("movieType", "type").orEmpty()
        if (title.isEmpty() && episodes.isEmpty() && seasons.isEmpty()) return null
        return Detail(
            title = title,
            movieType = movieType,
            episodes = episodes,
            seasons = seasons,
            tracks = tracksOf(data["tracks"]),
        )
    }

    /** Parses the decrypted `getVideo2` payload. Blank [Video.videoUrl] when none was returned. */
    fun video(json: String): Video? {
        val root = parseObject(json) ?: return null
        val data = root["data"] as? JsonObject ?: root
        var url = data.str("videoUrl", "video_url", "url").orEmpty()
        if (url.isEmpty()) {
            val videos = data["videos"] as? JsonArray
            val best = videos?.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val candidate = obj.str("videoUrl", "url", "video_url") ?: return@mapNotNull null
                val resolution = obj.int("resolution") ?: 0
                resolution to candidate
            }?.maxByOrNull { it.first }?.second
            url = best.orEmpty()
        }
        val expire = data.long("expireTime", "expire_time")
        return Video(url, expire)
    }

    /**
     * Reference `pickPreferredTracks`: when any track publishes its own video, use only those;
     * otherwise the shared-language tracks are all that exist.
     */
    fun preferredTracks(tracks: List<Track>): List<Track> =
        tracks.filter { it.existIndividualVideo == true }.ifEmpty { tracks }

    /** Language menu entries, in the provider's order, deduplicated by Castle `languageId`. */
    fun languages(tracks: List<Track>): List<ServerLanguage> =
        preferredTracks(tracks).mapNotNull { track ->
            FallbackLanguages.serverLanguage(
                id = track.languageId,
                rawCode = track.abbreviate.ifBlank { track.languageName },
                name = track.languageName,
            )
        }.distinctBy { it.id }

    /** True when the detail describes an episodic title (used when MovieLink gives no shape). */
    fun isSeriesDetail(detail: Detail): Boolean =
        FallbackMatch.isSeriesType(detail.movieType) == true ||
            detail.seasons.isNotEmpty() ||
            detail.episodes.size > 1

    // ------------------------------------------------------------------ JSON helpers

    /**
     * Castle IDs are 16-digit numbers that exceed JS safe integers, and the API sometimes returns
     * them unquoted. Quote any 16+ digit bare number before parsing so the id survives verbatim.
     */
    fun parseObject(text: String): JsonObject? {
        val safe = HUGE_NUMBER.replace(text.trim()) { match ->
            val prefix = match.groupValues[1]
            val digits = match.groupValues[2]
            "$prefix\"$digits\""
        }
        return runCatching { JSON.parseToJsonElement(safe) as? JsonObject }.getOrNull()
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

    internal fun JsonObject.long(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
        val value = this[key] as? JsonPrimitive ?: return@firstNotNullOfOrNull null
        val content = value.contentOrNull ?: return@firstNotNullOfOrNull null
        value.contentOrNull?.trim()?.toLongOrNull() ?: DIGITS.find(content)?.value?.toLongOrNull()
    }

    internal fun JsonObject.bool(key: String): Boolean? {
        val value = this[key] as? JsonPrimitive ?: return null
        val content = value.contentOrNull?.trim()?.lowercase() ?: return null
        return when (content) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    private fun tracksOf(element: JsonElement?): List<Track> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj.str("languageId", "id", "langId") ?: return@mapNotNull null
            Track(
                languageId = id,
                languageName = obj.str("languageName", "name", "langName").orEmpty(),
                abbreviate = obj.str("abbreviate", "abbr", "languageCode", "code").orEmpty(),
                existIndividualVideo = obj.bool("existIndividualVideo"),
            )
        }
    }

    private const val KEY_LENGTH = 16
}
