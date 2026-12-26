package com.animo.app.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A YouTube request or playback failure with a message that can be shown as-is. */
class YoutubeException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Minimal InnerTube client: search (videos, music, channels), channel lookup + uploads, and stream
 * resolution for the native Media3 player.
 *
 * No API key is configured: this posts to YouTube's public web InnerTube endpoint with the same
 * client context the web app uses. The `player` call uses the ANDROID_VR client because it answers
 * with plain `googlevideo` URLs (the WEB client now returns "reload page", and ciphered formats
 * would need a JS deobfuscator); when ANDROID_VR is bot-gated it retries as VISIONOS, which
 * answers with plain URLs too (no `n` deciphering, no API key) once the watch page's visitor id
 * is sent as `X-Goog-Visitor-Id`. Everything is suspend + [Dispatchers.IO]; callers own the OkHttp
 * client so the app shares one connection pool and TLS session cache.
 */
class YoutubeClient(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val log: (String) -> Unit = {},
    /** Watch-page visitor id persisted between launches (null = never stored). */
    private val loadVisitorData: suspend () -> String? = { null },
    private val saveVisitorData: suspend (String) -> Unit = {},
) {

    // ---------------------------------------------------------------- search

    suspend fun searchVideos(query: String): List<YoutubeVideo> = withContext(Dispatchers.IO) {
        val body = withClientContext(
            webContext(),
            buildJsonObject {
                put("query", query)
                put("params", VIDEO_FILTER)
            },
        )
        YoutubeParsers.parseSearchVideos(post(WEB_HOST, "search", body, WEB_UA))
    }

    /** Music search: asks YouTube Music (WEB_REMIX) and keeps the rows that carry a video id. */
    suspend fun searchMusic(query: String): List<YoutubeVideo> = withContext(Dispatchers.IO) {
        val body = withClientContext(musicContext(), buildJsonObject { put("query", query) })
        YoutubeParsers.parseMusicSearch(
            post(MUSIC_HOST, "search", body, WEB_UA, origin = "https://$MUSIC_HOST"),
        )
    }

    suspend fun searchChannels(query: String): List<YoutubeChannel> = withContext(Dispatchers.IO) {
        val body = withClientContext(
            webContext(),
            buildJsonObject {
                put("query", query)
                put("params", CHANNEL_FILTER)
            },
        )
        YoutubeParsers.parseSearchChannels(post(WEB_HOST, "search", body, WEB_UA))
    }

    // ---------------------------------------------------------------- channel

    /**
     * Resolves user input (channel URL, `@handle`, `UC…` id, or `youtube.com/…` without a scheme)
     * to a channel with metadata. Returns `null` when the input is not channel-shaped — the UI then
     * falls back to [searchChannels] with the same text.
     */
    suspend fun resolveChannel(input: String): YoutubeChannel? = withContext(Dispatchers.IO) {
        val url = channelUrlFrom(input) ?: return@withContext null
        directChannelId(url)?.let { id ->
            runCatching { channelInfoNow(id) }.getOrNull()?.let { return@withContext it }
        }
        val body = withClientContext(webContext(), buildJsonObject { put("url", url) })
        val id = YoutubeParsers.parseResolvedChannelId(post(WEB_HOST, "navigation/resolve_url", body, WEB_UA))
            ?: return@withContext null
        channelInfoNow(id)
    }

    suspend fun channelInfo(channelId: String): YoutubeChannel? = withContext(Dispatchers.IO) {
        channelInfoNow(channelId)
    }

    /**
     * One page of channel uploads. Pass [continuation] from a previous page's `nextToken` to fetch
     * the next page; pass `null` (with a [channelId]) for the first page.
     */
    suspend fun channelVideos(channelId: String, continuation: String? = null): YoutubePage =
        withContext(Dispatchers.IO) {
            val body = if (continuation == null) {
                withClientContext(
                    webContext(),
                    buildJsonObject {
                        put("browseId", channelId)
                        put("params", VIDEOS_TAB)
                    },
                )
            } else {
                withClientContext(webContext(), buildJsonObject { put("continuation", continuation) })
            }
            YoutubeParsers.parseChannelVideos(post(WEB_HOST, "browse", body, WEB_UA))
        }

    private fun channelInfoNow(channelId: String): YoutubeChannel? {
        val body = withClientContext(webContext(), buildJsonObject { put("browseId", channelId) })
        return YoutubeParsers.parseChannel(post(WEB_HOST, "browse", body, WEB_UA))
    }

    // ---------------------------------------------------------------- related

    /**
     * Related videos / Up next for [videoId], from the watch page's WEB `next` response. The
     * current video is filtered out so callers can append the list directly.
     */
    suspend fun relatedVideos(videoId: String): List<YoutubeVideo> = withContext(Dispatchers.IO) {
        val body = withClientContext(webContext(), buildJsonObject { put("videoId", videoId) })
        YoutubeParsers.parseRelated(post(WEB_HOST, "next", body, WEB_UA))
            .filterNot { it.id == videoId }
            .distinctBy { it.id }
    }

    // ---------------------------------------------------------------- player

    /**
     * Stream info + formats for [videoId]. Throws [YoutubeException] when unplayable.
     *
     * @param freshSession true when the user just verified/signed in (or completed a check) in the
     *   browser page: the cached visitor id is skipped so a new one is fetched with the browser
     *   store's updated cookies instead of reusing the session that was refused.
     */
    suspend fun playerInfo(
        videoId: String,
        freshSession: Boolean = false,
    ): YoutubeStreamInfo = withContext(Dispatchers.IO) {
        val primary = runCatching { androidVrPlayerInfo(videoId) }
        primary.getOrNull()?.takeIf { it.isPlayable() }?.let { return@withContext it }
        log("youtube player vr failed: ${primary.exceptionOrNull()?.message ?: "no playable formats"}")
        val fallback = runCatching { visionosPlayerInfo(videoId, freshSession) }
        fallback.getOrNull()?.takeIf { it.isPlayable() }?.let { return@withContext it }
        log("youtube player visionos failed: ${fallback.exceptionOrNull()?.message ?: "no playable formats"}")
        // Both failed: prefer the primary (ANDROID_VR) error, which carries YouTube's own reason.
        primary.exceptionOrNull()?.let { throw it }
        fallback.exceptionOrNull()?.let { throw it }
        throw YoutubeException("No playable stream for this video")
    }

    private fun YoutubeStreamInfo.isPlayable(): Boolean =
        formats.isNotEmpty() && playback(null, audioOnly = false) != null

    private fun androidVrPlayerInfo(videoId: String): YoutubeStreamInfo {
        val body = withClientContext(
            vrContext(),
            buildJsonObject {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            },
        )
        val root = post(WEB_HOST, "player", body, VR_UA)
        return YoutubeParsers.parsePlayer(root, videoId)
    }

    /**
     * VISIONOS player client: no JS decryptor, no API key. It only answers when the watch page's
     * visitor id is sent as `X-Goog-Visitor-Id`; otherwise it is bot-gated like ANDROID_VR. The
     * visitor id is persisted (see [loadVisitorData]/[saveVisitorData]) so it keeps matching the
     * shared browser cookie store across launches; a bot-gated answer is retried once with a
     * freshly fetched visitor id (the gate is per-request/IP and can be transient).
     */
    private suspend fun visionosPlayerInfo(
        videoId: String,
        freshSession: Boolean,
    ): YoutubeStreamInfo {
        var lastError: Throwable? = null
        repeat(2) { attempt ->
            val visitor = if (attempt == 0 && !freshSession) {
                loadVisitorData()?.takeIf { it.isNotBlank() }
                    ?: fetchVisitorData(videoId)?.also { saveVisitorData(it) }
            } else {
                fetchVisitorData(videoId)?.also { saveVisitorData(it) }
            } ?: throw YoutubeException("YouTube did not provide a visitor id")
            val result = runCatching { visionosPlayer(videoId, visitor) }
            result.getOrNull()?.let { return it }
            lastError = result.exceptionOrNull()
        }
        throw lastError ?: YoutubeException("YouTube player request failed")
    }

    private fun visionosPlayer(videoId: String, visitor: String): YoutubeStreamInfo {
        val body = buildJsonObject {
            put("context", visionosContext())
            put("videoId", videoId)
            put(
                "playbackContext",
                buildJsonObject {
                    put(
                        "contentPlaybackContext",
                        buildJsonObject { put("html5Preference", "HTML5_PREF_WANTS") },
                    )
                },
            )
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val root = post(
            host = WEB_HOST,
            endpoint = "player",
            body = body,
            userAgent = VISIONOS_UA,
            origin = "https://$WEB_HOST",
            apiKey = null,
            extraHeaders = mapOf(
                "X-YouTube-Client-Name" to "101",
                "X-YouTube-Client-Version" to VISIONOS_VERSION,
                "X-Goog-Visitor-Id" to visitor,
            ),
        )
        return YoutubeParsers.parsePlayer(root, videoId)
    }

    private fun fetchVisitorData(videoId: String): String? = runCatching {
        val request = Request.Builder()
            .url("https://$WEB_HOST/watch?v=$videoId&hl=en")
            .header("User-Agent", VISIONOS_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use null
            YoutubeParsers.extractVisitorData(response.body?.string().orEmpty())
        }
    }.onFailure { log("youtube visitor id failed: ${it.message}") }.getOrNull()

    // ---------------------------------------------------------------- transport

    private fun post(
        host: String,
        endpoint: String,
        body: JsonObject,
        userAgent: String,
        origin: String? = null,
        apiKey: String? = INNERTUBE_KEY,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JsonObject {
        val keyQuery = if (apiKey != null) "key=$apiKey&" else ""
        val url = "https://$host/youtubei/v1/$endpoint?${keyQuery}prettyPrint=false"
        val request = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .apply { if (origin != null) header("Origin", origin) }
            .apply { extraHeaders.forEach { (name, value) -> header(name, value) } }
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val payload = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    log("youtube $endpoint failed: HTTP ${response.code}")
                    throw YoutubeException("YouTube request failed (HTTP ${response.code})")
                }
                return json.parseToJsonElement(payload) as? JsonObject
                    ?: throw YoutubeException("Unexpected YouTube response")
            }
        } catch (e: YoutubeException) {
            throw e
        } catch (e: Exception) {
            log("youtube $endpoint failed: ${e.message}")
            throw YoutubeException(e.message ?: "YouTube request failed", e)
        }
    }

    private fun withClientContext(context: JsonObject, body: JsonObject): JsonObject = buildJsonObject {
        put("context", context)
        body.forEach { (key, value) -> put(key, value) }
    }

    private fun webContext(): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", "WEB")
                put("clientVersion", "2.20241202.07.00")
                put("hl", "en")
                put("gl", "US")
            },
        )
    }

    private fun musicContext(): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20241202.01.00")
                put("hl", "en")
                put("gl", "US")
            },
        )
    }

    private fun vrContext(): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", "ANDROID_VR")
                put("clientVersion", "1.60.19")
                put("deviceMake", "Oculus")
                put("deviceModel", "Quest 3")
                put("androidSdkVersion", 32)
                put("osName", "Android")
                put("osVersion", "12L")
                put("hl", "en")
                put("gl", "US")
            },
        )
    }

    private fun visionosContext(): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", "VISIONOS")
                put("clientVersion", VISIONOS_VERSION)
                put("deviceMake", "Apple")
                put("deviceModel", "RealityDevice17,1")
                put("userAgent", VISIONOS_UA)
                put("osName", "visionOS")
                put("osVersion", "26.5.23O471")
                put("hl", "en")
                put("timeZone", "UTC")
                put("utcOffsetMinutes", 0)
            },
        )
    }

    internal companion object {
        const val WEB_HOST = "www.youtube.com"
        const val MUSIC_HOST = "music.youtube.com"
        const val INNERTUBE_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
        const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.60.19 " +
                "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val VISIONOS_VERSION = "1.02"
        const val VISIONOS_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
                "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"

        /** Search-filter params: videos only / channels only. */
        const val VIDEO_FILTER = "EgIQAQ%3D%3D"
        const val CHANNEL_FILTER = "EgIQAg%3D%3D"

        /** Channel browse params selecting the Videos tab. */
        const val VIDEOS_TAB = "EgZ2aWRlb3PyBgQKAjoA"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val UC_CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")

        /**
         * Turns channel-shaped input into a URL `navigation/resolve_url` accepts. Returns `null`
         * for plain search text ("lofi girl"), which is meant for channel search instead.
         */
        internal fun channelUrlFrom(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return null
            if (UC_CHANNEL_ID.matches(trimmed)) return "https://www.youtube.com/channel/$trimmed"
            if (trimmed.startsWith("@")) return "https://www.youtube.com/$trimmed"
            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return trimmed
            }
            val lower = trimmed.lowercase()
            if (lower.startsWith("youtube.com") ||
                lower.startsWith("www.youtube.com") ||
                lower.startsWith("m.youtube.com") ||
                lower.startsWith("music.youtube.com")
            ) {
                return "https://$trimmed"
            }
            if (lower.startsWith("youtu.be/")) return "https://$trimmed"
            return null
        }

        private fun directChannelId(url: String): String? {
            val marker = "/channel/"
            if (!url.contains(marker)) return null
            val id = url.substringAfter(marker).substringBefore("/").substringBefore("?").trim()
            return id.takeIf { UC_CHANNEL_ID.matches(it) }
        }
    }
}
