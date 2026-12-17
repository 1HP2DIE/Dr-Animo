package com.animo.app.player.vidnest

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.domain.repo.wantsDub
import com.animo.app.player.fallback.FallbackLanguages
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the VidNest backend (`https://promox.vidnest.fun`), live-verified 2026-12-17.
 *
 * Every request carries a random nonce (`?_n=<16 random bytes base64url>`), and every server route
 * answers with an AES-256-GCM envelope:
 *
 * ```
 * {"v":2,"n":"<nonce>","d":"<base64url(iv[12] || ciphertext || tag)>"}
 * key = SHA-256(nonce + "|" + staticKey)   (raw 32-byte digest, AES-256, no AAD)
 * ```
 *
 * A body without `v:2` (plain JSON or an error object) is returned untouched by [decryptBody].
 * Movie/TV routes share a per-server prefix (`/allmovies`, `/vidzee`, `/yflix`, `/ophim`,
 * `/flixhq`, …) followed by `/movie/{tmdb}` or `/tv/{tmdb}/{season}/{episode}`. Servers disagree on
 * the payload shape, so [parseStreams] reads `streams[]`, `sources[]` and single top-level
 * `url`/`file` objects into one common [Stream] list.
 *
 * No HTTP and no Android here; hosts and the static key come from [VidnestSource]'s vault slots.
 */
object VidnestProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private val RANDOM = SecureRandom()
    private val HEIGHT = Regex("""(\d{3,4})p?""", RegexOption.IGNORE_CASE)

    /** Movie/TV server prefixes in resolution order; the live-verified shapes come first. */
    val SERVER_PREFIXES: List<String> = listOf("/allmovies", "/vidzee", "/yflix", "/ophim", "/flixhq")

    private const val ANIME_PROXY_BASE = "https://upcloud.animanga.fun"
    private const val ANIME_REFERER = "https://megaplay.buzz/"

    data class Subtitle(
        val url: String,
        val label: String,
        val language: String?,
    )

    data class Stream(
        val language: String,
        val url: String,
        val type: String,
        val quality: String,
        val referer: String?,
        val userAgent: String?,
        val subtitles: List<Subtitle>,
    )

    data class Pick(
        val url: String,
        val container: StreamContainer,
        val audio: AudioTrack,
        val referer: String?,
        val userAgent: String?,
        val subtitles: List<StreamSubtitle>,
    )

    data class AnimePayload(
        val sources: List<Stream>,
        val tracks: List<Subtitle>,
    )

    /** 16 random bytes, base64url, no padding (22 chars). */
    fun nonce(): String {
        val bytes = ByteArray(16)
        RANDOM.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * Decrypts a `{"v":2,"n":...,"d":...}` envelope into its UTF-8 JSON payload.
     *
     * Anything that is not a `v:2` envelope (plain JSON, an error body, non-JSON text) is returned
     * unchanged. A malformed envelope with `v:2` throws, which callers map to a parse failure.
     */
    fun decryptBody(body: String, nonce: String, key: String): String {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return body
        val data = root.str("d")
        if (root.str("v") != "2" || data == null) return body
        val effectiveNonce = nonce.ifEmpty { root.str("n").orEmpty() }
        val decoded = Base64.getUrlDecoder().decode(data)
        require(decoded.size >= IV_LEN + TAG_LEN) { "VidNest encrypted body too short" }
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("$effectiveNonce|$key".toByteArray(Charsets.UTF_8))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(keyBytes, "AES"),
            GCMParameterSpec(128, decoded.copyOfRange(0, IV_LEN)),
        )
        val plain = cipher.doFinal(decoded, IV_LEN, decoded.size - IV_LEN)
        return String(plain, Charsets.UTF_8)
    }

    /** `prefix` + `/movie/{tmdb}` for films, `/tv/{tmdb}/{season}/{episode}` for series. */
    fun pathFor(prefix: String, tmdbId: Int, isSeries: Boolean, season: Int, episode: Int): String {
        val base = prefix.trim().trimEnd('/')
        return if (isSeries) {
            "$base/tv/$tmdbId/$season/$episode"
        } else {
            "$base/movie/$tmdbId"
        }
    }

    fun animePath(prefix: String, anilistId: String, episode: Int, variant: String): String {
        val base = prefix.trim().trimEnd('/')
        return "$base/anime/$anilistId/$episode/$variant/hd-2"
    }

    fun animeReferer(): String = ANIME_REFERER

    /** Wraps an anitaku source in the player's proxy with its required browser headers. */
    fun proxyAnimeSource(url: String, userAgent: String): String {
        val headers = JsonObject(
            mapOf(
                "user-agent" to JsonPrimitive(userAgent),
                "origin" to JsonPrimitive(ANIME_REFERER),
                "referer" to JsonPrimitive(ANIME_REFERER),
            ),
        ).toString()
        return "$ANIME_PROXY_BASE/proxy?url=${encode(url)}&headers=${encode(headers)}"
    }

    /** Wraps an anitaku subtitle track in the fetch proxy (`ref` stays readable, per research). */
    fun proxyAnimeTrack(url: String): String =
        "$ANIME_PROXY_BASE/fetch?url=${encode(url)}&ref=$ANIME_REFERER"

    /** Trims a provider `Referer`; scheme-less values observed live get an `https://` prefix. */
    fun normalizeReferer(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        ) {
            value
        } else {
            "https://$value"
        }
    }

    fun parseStreams(body: String): List<Stream> {
        val root = parseObject(body) ?: return emptyList()
        return parseStreams(root)
    }

    fun parseStreams(root: JsonObject): List<Stream> {
        val out = ArrayList<Stream>()
        val rootHeaders = root.obj("headers")
        val rootSubs = parseSubtitles(root.arr("subtitles"))
        for (key in ARRAY_KEYS) {
            val array = root.arr(key) ?: continue
            array.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                streamFromObject(obj, rootHeaders, rootSubs, topLevel = false)?.let { out += it }
            }
        }
        if (out.isEmpty()) {
            streamFromObject(root, rootHeaders, rootSubs, topLevel = true)?.let { out += it }
        }
        return out
    }

    fun parseAnime(body: String): AnimePayload? = parseObject(body)?.let { parseAnime(it) }

    fun parseAnime(root: JsonObject): AnimePayload? {
        val rootHeaders = root.obj("headers")
        val tracks = parseTracks(root.arr("tracks")).ifEmpty { parseSubtitles(root.arr("subtitles")) }
        val sources = ArrayList<Stream>()
        for (key in ARRAY_KEYS) {
            val array = root.arr(key) ?: continue
            array.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                streamFromObject(obj, rootHeaders, emptyList(), topLevel = false)?.let { sources += it }
            }
        }
        if (sources.isEmpty() && tracks.isEmpty()) return null
        return AnimePayload(sources = sources, tracks = tracks)
    }

    /** Selectable languages from the streams' `language` fields (blank counts as `Original`). */
    fun languages(streams: List<Stream>): List<ServerLanguage> =
        streams.mapNotNull { stream ->
            val raw = stream.language.trim().ifEmpty { "Original" }
            val id = raw.lowercase(Locale.ROOT)
            FallbackLanguages.serverLanguage(id = id, rawCode = raw, name = null)
        }.distinctBy { it.id }

    /**
     * Picks the best playable stream for [languageId]/[audio], mirroring
     * `VidsyncProtocol.chooseAudio` semantics: exact language, then normalised code, then the
     * dub/sub preference; an explicit non-generic language that is missing is a miss, not a silent
     * switch. Among matching streams HLS beats progressive, then the highest quality wins.
     */
    fun pick(streams: List<Stream>, languageId: String?, audio: AudioTrack): Pick? {
        val usable = streams.filter { isHttpUrl(it.url.trim()) }
        if (usable.isEmpty()) return null
        val wanted = chooseLanguage(usable, languageId, audio) ?: return null
        val matching = usable.filter { languageMatches(it, wanted) }
        if (matching.isEmpty()) return null
        val chosen = matching.maxWithOrNull(
            compareBy<Stream> { if (isHls(it)) 1 else 0 }
                .thenBy { heightOf(it.quality) },
        ) ?: return null
        val url = chosen.url.trim()
        val normalized = FallbackLanguages.normalize(wanted)
        return Pick(
            url = url,
            container = containerOf(chosen, url),
            audio = if (normalized != null) FallbackLanguages.audioFor(normalized) else audio,
            referer = normalizeReferer(chosen.referer),
            userAgent = chosen.userAgent?.trim()?.takeIf { it.isNotEmpty() },
            subtitles = mapSubtitles(chosen.subtitles),
        )
    }

    private const val IV_LEN = 12
    private const val TAG_LEN = 16
    private val ARRAY_KEYS = listOf("streams", "sources")

    private fun parseObject(body: String): JsonObject? =
        runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.header(vararg names: String): String? {
        for ((name, element) in this) {
            if (names.none { it.equals(name, ignoreCase = true) }) continue
            if (element is JsonNull) continue
            val value = (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            if (value != null) return value
        }
        return null
    }

    private fun isHttpUrl(value: String): Boolean =
        value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)

    private fun inferType(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return if (path.endsWith(".m3u8") || path.endsWith(".txt")) "hls" else ""
    }

    private fun parseSubtitles(array: JsonArray?): List<Subtitle> =
        array?.mapNotNull { element ->
            when (element) {
                is JsonPrimitive -> {
                    val url = element.contentOrNull?.trim()?.takeIf { isHttpUrl(it) }
                        ?: return@mapNotNull null
                    Subtitle(url = url, label = FallbackLanguages.label(null, null), language = null)
                }
                is JsonObject -> {
                    val url = (element.str("url") ?: element.str("file"))
                        ?.takeIf { isHttpUrl(it) } ?: return@mapNotNull null
                    val code = element.str("language") ?: element.str("lang")
                    val label = element.str("label") ?: element.str("name")
                        ?: FallbackLanguages.label(code, null)
                    Subtitle(url = url, label = label, language = code)
                }
                else -> null
            }
        }.orEmpty()

    private fun parseTracks(array: JsonArray?): List<Subtitle> =
        array?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = (obj.str("file") ?: obj.str("url"))?.takeIf { isHttpUrl(it) }
                ?: return@mapNotNull null
            val label = obj.str("label") ?: obj.str("lang") ?: obj.str("language") ?: "Unknown"
            val code = obj.str("language") ?: obj.str("lang") ?: label
            Subtitle(url = url, label = label, language = code)
        }.orEmpty()

    private fun streamFromObject(
        obj: JsonObject,
        inheritedHeaders: JsonObject?,
        inheritedSubtitles: List<Subtitle>,
        topLevel: Boolean,
    ): Stream? {
        val url = (obj.str("url") ?: obj.str("file") ?: obj.str("link") ?: if (topLevel) obj.str("src") else null)
            ?.takeIf { isHttpUrl(it) } ?: return null
        val headers = obj.obj("headers") ?: inheritedHeaders
        val referer = normalizeReferer(
            obj.str("referer") ?: obj.str("Referer") ?: headers?.header("Referer", "referrer"),
        )
        val agent = obj.str("userAgent") ?: obj.str("user-agent")
            ?: headers?.header("User-Agent", "userAgent", "ua")
        val rawLanguage = obj.str("language") ?: obj.str("lang") ?: obj.str("audio")
            ?: obj.str("audioLanguage")
        val language = rawLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: "Original"
        val typeRaw = obj.str("type")?.trim().orEmpty()
        val ownSubs = parseSubtitles(obj.arr("subtitles"))
        return Stream(
            language = language,
            url = url,
            type = typeRaw.ifEmpty { inferType(url) },
            quality = obj.str("quality") ?: "",
            referer = referer,
            userAgent = agent,
            subtitles = ownSubs.ifEmpty { inheritedSubtitles },
        )
    }

    private fun chooseLanguage(streams: List<Stream>, languageId: String?, audio: AudioTrack): String? {
        val available = streams.map { it.language.trim().ifEmpty { "Original" } }.distinct()
        if (available.isEmpty()) return null
        val raw = languageId?.trim()?.takeIf { it.isNotEmpty() }
        if (raw != null) {
            available.firstOrNull { it.equals(raw, ignoreCase = true) }?.let { return it }
            val normalized = FallbackLanguages.normalize(raw)
            if (normalized != null) {
                available.firstOrNull { FallbackLanguages.normalize(it) == normalized }?.let { return it }
            }
        }
        val dub = wantsDub(raw, audio)
        val preferred = when (dub) {
            false -> listOf("ja", "jpn")
            true -> listOf("en", "eng")
            null -> emptyList()
        }
        val preferredMatch = preferred.firstNotNullOfOrNull { tag ->
            val normalizedTag = FallbackLanguages.normalize(tag)
            available.firstOrNull { candidate ->
                candidate.equals(tag, ignoreCase = true) ||
                    (normalizedTag != null && FallbackLanguages.normalize(candidate) == normalizedTag)
            }
        }
        if (preferredMatch != null) return preferredMatch
        // An explicit non-generic language the streams do not carry is a miss, not a silent switch.
        if (raw != null && dub == null) return null
        return available.first()
    }

    private fun languageMatches(stream: Stream, wanted: String): Boolean {
        val language = stream.language.trim().ifEmpty { "Original" }
        if (language.equals(wanted, ignoreCase = true)) return true
        val a = FallbackLanguages.normalize(language)
        val b = FallbackLanguages.normalize(wanted)
        return a != null && a == b
    }

    private fun isHls(stream: Stream): Boolean {
        val type = stream.type.lowercase(Locale.ROOT)
        if (type.contains("hls")) return true
        val path = stream.url.trim().substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return path.endsWith(".m3u8") || path.endsWith(".txt")
    }

    private fun containerOf(stream: Stream, url: String): StreamContainer {
        val type = stream.type.lowercase(Locale.ROOT)
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        val progressive = type.contains("mp4") || type.contains("mkv") || type.contains("webm") ||
            path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm")
        return if (progressive) StreamContainer.PROGRESSIVE else StreamContainer.HLS
    }

    private fun mapSubtitles(subtitles: List<Subtitle>): List<StreamSubtitle> =
        subtitles.mapNotNull { subtitle ->
            val url = subtitle.url.trim().takeIf { isHttpUrl(it) } ?: return@mapNotNull null
            val code = FallbackLanguages.normalize(subtitle.language)
                ?: FallbackLanguages.normalize(subtitle.label)
            StreamSubtitle(
                url = url,
                label = subtitle.label.trim().ifEmpty { FallbackLanguages.label(code, null) },
                language = code,
                isDefault = false,
                forced = false,
            )
        }.distinctBy { it.url }

    private fun heightOf(quality: String): Int =
        HEIGHT.find(quality)?.groupValues?.get(1)?.toIntOrNull()
            ?: if (quality.contains("1080", ignoreCase = true)) 1080 else 0

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
