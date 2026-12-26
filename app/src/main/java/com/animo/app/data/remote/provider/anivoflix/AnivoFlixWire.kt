package com.animo.app.data.remote.provider.anivoflix

import com.animo.app.data.remote.Normalize
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Pure wire format of the Firestore WebChannel `Listen` stream AnivoFlix is built on.
 *
 * ## Request
 * The first forward POST is a WebChannel handshake carrying the Firestore ListenRequest in a
 * url-encoded form field (`count=1&ofs=0&req0___data__=<json>`). The ListenRequest adds one target:
 * the `movies` collection, ordered by `__name__` ascending with a structured-query `limit` and
 * `offset` so the walk is paged. The response carries the session id in its first control frame:
 *
 * ```
 * [[0, ["c", "<SID>", "", 8, 12, 30000]]]
 * ```
 *
 * The back channel (`RID=rpc&SID=<SID>&AID=0&CI=0&TYPE=xmlhttp`) then streams ListenResponses.
 * WebChannel frames may be plain JSON arrays or decimal-byte-length-prefixed chunks
 * (`<bytes>\n<json>`); [ChannelStreamParser] accepts both.
 *
 * ## Response
 * Each envelope is `[AID, [ …ListenResponse… ]]`. A listener snapshot ends when a
 * `targetChange.targetChangeType` of `CURRENT` arrives; document payloads are
 * `documentChange.document`, where `fields` uses Firestore's typed JSON values
 * (`stringValue`, `integerValue`, `arrayValue`, …). Nothing here performs HTTP or touches Android.
 */
object AnivoFlixWire {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    private val YEAR = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")

    /**
     * Compact Firestore ListenRequest adding a paged `movies` target.
     *
     * `limit` is a `google.protobuf.Int32Value`, which proto3-JSON encodes as a plain integer.
     * `offset` is omitted at zero (the proto default).
     */
    fun listenRequest(database: String, offset: Int, limit: Int): String {
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 1_000)
        val request = buildJsonObject {
            put("database", database)
            putJsonObject("addTarget") {
                putJsonObject("query") {
                    put("parent", "$database/documents")
                    putJsonObject("structuredQuery") {
                        putJsonArray("from") {
                            add(
                                buildJsonObject {
                                    put("collectionId", AnivoFlixCatalogue.COLLECTION)
                                },
                            )
                        }
                        putJsonArray("orderBy") {
                            add(
                                buildJsonObject {
                                    putJsonObject("field") { put("fieldPath", "__name__") }
                                    put("direction", "ASCENDING")
                                },
                            )
                        }
                        put("limit", safeLimit)
                        if (safeOffset > 0) put("offset", safeOffset)
                    }
                }
                put("targetId", TARGET_ID)
            }
        }
        return request.toString()
    }

    /** WebChannel control frame that opens the channel. */
    fun sessionId(body: String): String? = parseChannelBody(body).sid

    /** Parses a complete response body into one merged batch. */
    fun parseChannelBody(body: String): ChannelBatch {
        val parser = ChannelStreamParser()
        parser.feed(body.toByteArray(Charsets.UTF_8))
        return parseFrames(parser.drainFrames())
    }

    /** Merges multiple frames (typically one back-channel response body) into a single batch. */
    fun parseFrames(frames: List<String>): ChannelBatch {
        val titles = ArrayList<AnivoFlixTitle>()
        var sid: String? = null
        var complete = false
        var error: String? = null

        for (frame in frames) {
            val batch = parseChannelFrame(frame)
            if (batch.sid != null) sid = batch.sid
            titles += batch.titles
            if (batch.complete) complete = true
            if (batch.error != null && error == null) error = batch.error
        }
        return ChannelBatch(sid = sid, titles = titles, complete = complete, error = error)
    }

    /** Parses one WebChannel envelope/control frame. */
    fun parseChannelFrame(frame: String): ChannelBatch {
        val root = runCatching { JSON.parseToJsonElement(frame) }.getOrNull()
            ?: return ChannelBatch()

        if (root is JsonObject) {
            val error = root["error"] as? JsonObject
            return if (error != null) ChannelBatch(error = describeError(error)) else ChannelBatch()
        }

        val outer = root as? JsonArray ?: return ChannelBatch()
        var sid: String? = null
        val titles = ArrayList<AnivoFlixTitle>()
        var complete = false
        var error: String? = null

        for (entry in outer) {
            val envelope = entry as? JsonArray ?: continue
            if (envelope.size < 2) continue
            val payload = envelope[1]

            if (payload is JsonArray) {
                // Handshake control frame: ["c", SID, "", 8, …].
                val first = (payload.firstOrNull() as? JsonPrimitive)?.contentOrNull
                if (first == "c") {
                    val value = (payload.getOrNull(1) as? JsonPrimitive)?.contentOrNull
                    if (!value.isNullOrBlank()) sid = value
                    continue
                }
                for (item in payload) {
                    val obj = item as? JsonObject ?: continue
                    handleResponse(obj, titles, onComplete = { complete = true }, onError = { error = error ?: it })
                }
            } else if (payload is JsonObject) {
                handleResponse(payload, titles, onComplete = { complete = true }, onError = { error = error ?: it })
            }
        }

        return ChannelBatch(sid = sid, titles = titles, complete = complete, error = error)
    }

    private fun handleResponse(
        obj: JsonObject,
        titles: MutableList<AnivoFlixTitle>,
        onComplete: () -> Unit,
        onError: (String) -> Unit,
    ) {
        (obj["documentChange"] as? JsonObject)?.let { change ->
            parseDocument(change["document"] as? JsonObject)?.let(titles::add)
            return
        }
        (obj["targetChange"] as? JsonObject)?.let { target ->
            val type = stringOf(target["targetChangeType"])?.uppercase()
            if (type == "CURRENT") onComplete()
            val cause = target["cause"] as? JsonObject
            if (cause != null) onError(describeError(cause))
            return
        }
        (obj["error"] as? JsonObject)?.let { onError(describeError(it)) }
    }

    /** Server status -> a message with no URL/host attached. */
    private fun describeError(obj: JsonObject): String {
        val status = stringOf(obj["status"])
        val code = stringOf(obj["code"])
        val label = listOfNotNull(status, code).distinct().joinToString(" ")
        return if (label.isEmpty()) "Firestore error" else "Firestore error ($label)"
    }

    // ------------------------------------------------------------------ documents

    /** One Firestore `Document` object -> [AnivoFlixTitle]; `null` when it has no usable id/fields. */
    fun parseDocument(doc: JsonObject?): AnivoFlixTitle? {
        if (doc == null) return null
        val id = stringOf(doc["name"])?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: stringOf(doc["id"])?.takeIf { it.isNotBlank() }
            ?: return null
        val fields = doc["fields"] as? JsonObject ?: return null

        val rawYear = typedString(fields, "year") ?: typedString(fields, "release_year")
        val year = parseYear(rawYear)
        val title = typedString(fields, "title") ?: typedString(fields, "name") ?: id

        val languages = typedStrings(fields, "languages")
            .ifEmpty { typedStrings(fields, "language") }
        val genres = typedStrings(fields, "genre")
            .ifEmpty { typedStrings(fields, "genres") }

        val videoUrl = typedString(fields, "video_url")
            ?: typedString(fields, "videoUrl")
            ?: typedString(fields, "link")
            ?: ""
        val downloadUrl = typedString(fields, "download_url")
            ?: typedString(fields, "downloadUrl")
            ?: ""

        return AnivoFlixTitle(
            id = id,
            title = Normalize.cleanText(title),
            type = typedString(fields, "type") ?: typedString(fields, "kind") ?: "",
            year = year,
            poster = typedString(fields, "poster_url") ?: typedString(fields, "poster") ?: "",
            backdrop = typedString(fields, "backdrop_url") ?: typedString(fields, "backdrop") ?: "",
            description = Normalize.cleanText(
                typedString(fields, "description")
                    ?: typedString(fields, "synopsis")
                    ?: typedString(fields, "storyline")
                    ?: typedString(fields, "plot")
                    ?: "",
            ),
            genres = genres,
            languages = languages,
            quality = typedString(fields, "quality") ?: "",
            videoUrl = videoUrl,
            downloadUrl = downloadUrl,
            telegramUrl = typedString(fields, "telegram_url") ?: "",
        )
    }

    private fun parseYear(raw: String?): Int? =
        raw?.trim()?.let { YEAR.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }

    // ------------------------------------------------------------------ Firestore typed values

    private fun stringOf(element: JsonElement?): String? {
        if (element == null || element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun typedString(fields: JsonObject, key: String): String? {
        val value = fields[key] ?: return null
        if (value is JsonPrimitive) return stringOf(value)
        val obj = value as? JsonObject ?: return null
        return stringOf(obj["stringValue"])
            ?: stringOf(obj["integerValue"])
            ?: stringOf(obj["doubleValue"])
            ?: stringOf(obj["timestampValue"])
    }

    private fun typedStrings(fields: JsonObject, key: String): List<String> {
        val value = fields[key] ?: return emptyList()
        if (value is JsonPrimitive) {
            return stringOf(value)?.let { splitMaybeList(it) }.orEmpty()
        }
        val obj = value as? JsonObject ?: return emptyList()
        val single = stringOf(obj["stringValue"])
        if (single != null) return splitMaybeList(single)

        val values = (obj["arrayValue"] as? JsonObject)?.get("values") as? JsonArray
            ?: return emptyList()
        return values.mapNotNull { entry ->
            when (entry) {
                is JsonObject -> stringOf(entry["stringValue"])
                is JsonPrimitive -> stringOf(entry)
                else -> null
            }
        }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    /** A scalar `genre: "Action, Drama"` value splits the same way a CSV column does. */
    private fun splitMaybeList(raw: String): List<String> =
        Normalize.splitCsv(raw).ifEmpty { listOf(raw.trim()) }.filter { it.isNotEmpty() }

    // ------------------------------------------------------------------ streaming frame parser

    /**
     * Incremental parser for WebChannel response bodies.
     *
     * Both shapes are accepted: a decimal byte-length header followed by a newline and exactly that
     * many bytes, or bare balanced JSON arrays/objects (the handshake response and test fixtures).
     * Bytes are kept until a frame is complete, so UTF-8 payloads split across network chunks stay
     * intact.
     */
    class ChannelStreamParser {

        private var buffered: ByteArray = ByteArray(0)

        fun feed(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            val merged = ByteArray(buffered.size + bytes.size)
            System.arraycopy(buffered, 0, merged, 0, buffered.size)
            System.arraycopy(bytes, 0, merged, buffered.size, bytes.size)
            buffered = merged
        }

        fun drainFrames(): List<String> {
            if (buffered.isEmpty()) return emptyList()
            val data = buffered
            val frames = ArrayList<String>()
            var pos = 0

            while (pos < data.size) {
                val byte = data[pos].toInt() and 0xFF
                if (byte == ' '.code || byte == '\n'.code || byte == '\r'.code || byte == '\t'.code) {
                    pos++
                    continue
                }

                if (byte in '0'.code..'9'.code) {
                    var newline = pos
                    while (newline < data.size && data[newline].toInt() != '\n'.code) newline++
                    if (newline >= data.size) break
                    val length = String(data, pos, newline - pos, Charsets.UTF_8).trim().toIntOrNull()
                    if (length == null || length < 0) {
                        pos = newline + 1
                        continue
                    }
                    val start = newline + 1
                    if (data.size < start + length) break
                    frames += String(data, start, length, Charsets.UTF_8)
                    pos = start + length
                    continue
                }

                if (byte == '['.code || byte == '{'.code) {
                    val end = balancedEnd(data, pos)
                    if (end < 0) break
                    frames += String(data, pos, end - pos + 1, Charsets.UTF_8)
                    pos = end + 1
                    continue
                }

                // Unknown control byte: skip it rather than wedging the stream.
                pos++
            }

            buffered = if (pos >= data.size) ByteArray(0) else data.copyOfRange(pos, data.size)
            return frames
        }

        /** index of the matching closing bracket for the opener at [start], or `-1` when incomplete. */
        private fun balancedEnd(data: ByteArray, start: Int): Int {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until data.size) {
                val ch = data[i].toInt().toChar()
                if (inString) {
                    when {
                        escaped -> escaped = false
                        ch == '\\' -> escaped = true
                        ch == '"' -> inString = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    '[', '{' -> depth++
                    ']', '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            return -1
        }
    }

    private const val TARGET_ID = 2
}

/** Decoded result of one or more WebChannel frames. */
data class ChannelBatch(
    val sid: String? = null,
    val titles: List<AnivoFlixTitle> = emptyList(),
    val complete: Boolean = false,
    val error: String? = null,
)
