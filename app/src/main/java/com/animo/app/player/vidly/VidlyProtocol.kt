package com.animo.app.player.vidly

import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.player.fallback.FallbackLanguages
import java.util.Base64
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the Vidly player API (`vidly.pro`), live-verified 2026-12-26.
 *
 * ```
 * GET /{movie|tv|anime}/…?theme=aurora&preview=1   → HTML with a per-render token
 * GET /api/sources?kind=…&provider=…&t=<token>&tmdb=…[&s&e]  → text/plain "v1.<base64url>"
 * ```
 * The `v1.` body is a custom-encrypted JSON envelope: 12-byte nonce + FNV-like key schedule over
 * the hardcoded key (public in the player bundle) + an xorshift/LCG XOR keystream. Decryption is
 * fully offline; the key is a constant, not a per-user secret.
 *
 * No HTTP and no Android here. The host and player origin come from [VidlySource].
 */
object VidlyProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Public constant from the player bundle (`540-*.js`); not a secret. */
    private const val KEY = "vY7#qL2!mZ9@wK4$"

    /** Raw HTML carries the token JSON-escaped: `\"token\":\"<value>\"`. */
    private const val TOKEN_NEEDLE = "\\\"token\\\":\\\""
    private const val TOKEN_CLOSE = "\\\""
    private val TOKEN = Regex("""[A-Za-z0-9_-]{4,64}\.[A-Za-z0-9_-]{8,128}""")

    data class Provider(val id: String, val label: String, val tag: String? = null)

    data class Server(val id: String, val label: String, val tag: String? = null)

    data class Subtitle(val url: String, val lang: String?, val label: String?)

    data class Stream(
        val url: String,
        val type: String,
        val quality: String?,
        val label: String?,
        val language: String?,
        val subtitles: List<Subtitle>,
        val thumbnails: String?,
        val qualities: List<String>,
        val manualOnly: Boolean,
        val noReferrer: Boolean,
    ) {
        val isHls: Boolean
            get() = type.equals("hls", ignoreCase = true) ||
                url.substringBefore('?').lowercase(Locale.ROOT).contains(".m3u8")

        val container: StreamContainer
            get() = if (isHls) StreamContainer.HLS else StreamContainer.PROGRESSIVE
    }

    data class Sources(
        val provider: Provider,
        val servers: List<Server>,
        val streams: List<Stream>,
    )

    // ------------------------------------------------------------------ token

    /** The per-render token from a player page's raw HTML, or `null` when the page has none. */
    fun extractToken(html: String): String? {
        val start = html.indexOf(TOKEN_NEEDLE)
        if (start < 0) return null
        val from = start + TOKEN_NEEDLE.length
        val end = html.indexOf(TOKEN_CLOSE, from)
        if (end <= from) return null
        return html.substring(from, end).trim().takeIf { TOKEN.matches(it) }
    }

    // ------------------------------------------------------------------ decrypt

    /**
     * Decrypts a `v1.<base64url>` body into its JSON text, or `null` when the payload is not a
     * `v1.` envelope or is malformed. Never throws.
     */
    fun decrypt(payload: String): String? {
        if (!payload.startsWith("v1.")) return null
        val raw = runCatching { Base64.getUrlDecoder().decode(payload.substring(3)) }.getOrNull()
            ?: return null
        if (raw.size <= NONCE_BYTES) return null
        val nonce = raw.copyOfRange(0, NONCE_BYTES)
        val data = raw.copyOfRange(NONCE_BYTES, raw.size)

        val keys = IntArray(4) { k ->
            var x = 0x811c9dc5.toInt() xor (0x9e3779b9.toInt() * k)
            for (c in KEY) x = (x xor c.code) * 0x1000193
            for (b in nonce) x = (x xor (b.toInt() and 0xff)) * 0x1000193
            x
        }
        var k0 = keys[0]
        var k1 = keys[1]
        var k2 = keys[2]
        var k3 = keys[3]
        var r = 0
        for (i in data.indices) {
            if ((i and 3) == 0) {
                val e = k0 + k1
                k0 = k1 xor (k1 ushr 9)
                k1 = k2 + (k2 shl 3)
                k3 += 1
                k2 = Integer.rotateLeft(k2, 21) + (e + k3)
                r = e + k3
            }
            data[i] = (data[i].toInt() xor ((r ushr ((i and 3) * 8)) and 0xff)).toByte()
        }
        return runCatching { data.decodeToString() }.getOrNull()
    }

    // ------------------------------------------------------------------ parse

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.bool(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.equals("true", ignoreCase = true) == true

    private fun JsonObject.strings(key: String): List<String> {
        val element = this[key] ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
                .filter { it.isNotEmpty() }
            is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { listOf(it) }.orEmpty()
            else -> emptyList()
        }
    }

    private fun cleanUrl(raw: String): String = raw.filterNot { it.isWhitespace() }

    private fun parseProvider(obj: JsonObject?): Provider {
        val id = obj?.str("id") ?: "none"
        val label = obj?.str("label") ?: id
        return Provider(id = id, label = label, tag = obj?.str("tag"))
    }

    private fun parseServer(obj: JsonObject): Server? {
        val id = obj.str("id") ?: return null
        return Server(id = id, label = obj.str("label") ?: id, tag = obj.str("tag"))
    }

    private fun parseSubtitle(obj: JsonObject): Subtitle? {
        val url = obj.str("url")?.let { cleanUrl(it) }?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return null
        val rawLang = obj.str("lang") ?: obj.str("language")
        val code = FallbackLanguages.normalize(rawLang)
        val label = obj.str("label") ?: obj.str("name") ?: FallbackLanguages.label(rawLang, null)
        return Subtitle(url = url, lang = code ?: rawLang?.lowercase(Locale.ROOT), label = label)
    }

    private fun parseStream(obj: JsonObject): Stream? {
        val url = obj.str("url")?.let { cleanUrl(it) }?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: return null
        val subtitles = (obj["subtitles"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::parseSubtitle) }
            .orEmpty()
            .distinctBy { it.url }
        return Stream(
            url = url,
            type = obj.str("type") ?: if (url.contains(".m3u8", ignoreCase = true)) "hls" else "mp4",
            quality = obj.str("quality"),
            label = obj.str("label"),
            language = obj.str("language"),
            subtitles = subtitles,
            thumbnails = obj.str("thumbnails")?.let { cleanUrl(it) }?.takeIf { it.startsWith("http", true) },
            qualities = obj.strings("qualities"),
            manualOnly = obj.bool("manualOnly"),
            noReferrer = obj.bool("noReferrer"),
        )
    }

    /** Parses the decrypted `/api/sources` JSON; `null` when the shape is not a sources object. */
    fun parseSources(json: String): Sources? {
        val root = runCatching { JSON.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val servers = (root["servers"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::parseServer) }
            .orEmpty()
        val streams = (root["streams"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::parseStream) }
            .orEmpty()
        return Sources(
            provider = parseProvider(root["provider"] as? JsonObject),
            servers = servers,
            streams = streams,
        )
    }

    /** Full pipeline: decrypt a `v1.` body and parse it. `null` on any failure. */
    fun parseEncryptedSources(body: String): Sources? {
        val plain = decrypt(body.trim()) ?: return null
        return parseSources(plain)
    }

    // ------------------------------------------------------------------ selection

    /**
     * Picks the stream to play. HLS wins over progressive (the default `orbit` server is a
     * multi-audio HLS master); a requested language narrows the list first; `manualOnly` streams
     * (the 4K variant) are only used when nothing else exists.
     */
    fun pickStream(streams: List<Stream>, languageId: String?): Stream? {
        if (streams.isEmpty()) return null
        val wanted = languageId?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val wantedCode = when (wanted) {
            null, "auto", "sub", "dub" -> null
            else -> FallbackLanguages.normalize(wanted) ?: wanted
        }
        val matching = if (wantedCode == null) {
            streams
        } else {
            streams.filter { stream ->
                val code = FallbackLanguages.normalize(stream.language) ?: return@filter false
                code == wantedCode
            }.ifEmpty { streams }
        }
        return matching.firstOrNull { it.isHls && !it.manualOnly }
            ?: matching.firstOrNull { !it.manualOnly }
            ?: matching.firstOrNull { it.isHls }
            ?: matching.firstOrNull()
    }

    /** Languages a server list offers, for the player's server menu. */
    fun languages(streams: List<Stream>, anime: Boolean): List<ServerLanguage> {
        if (streams.isEmpty()) return emptyList()
        val codes = streams.mapNotNull { stream ->
            FallbackLanguages.normalize(stream.language)
        }.distinct()
        if (codes.isNotEmpty()) {
            return codes.mapNotNull { code ->
                FallbackLanguages.serverLanguage(id = code, rawCode = code, name = null)
            }
        }
        return if (anime) {
            listOf(
                ServerLanguage(
                    id = "sub",
                    label = "Original (SUB)",
                    audio = com.animo.app.domain.model.AudioTrack.SUB,
                    languageCode = "ja",
                ),
            )
        } else {
            listOf(
                ServerLanguage(
                    id = "auto",
                    label = "Auto",
                    audio = com.animo.app.domain.model.AudioTrack.SUB,
                    languageCode = null,
                ),
            )
        }
    }

    fun subtitles(stream: Stream): List<StreamSubtitle> = stream.subtitles.map { subtitle ->
        StreamSubtitle(
            url = subtitle.url,
            label = subtitle.label ?: FallbackLanguages.label(subtitle.lang, null),
            language = subtitle.lang,
            isDefault = false,
            forced = false,
        )
    }

    private const val NONCE_BYTES = 12
}
