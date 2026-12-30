package com.animo.app.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    /** LRU cache of search suggestions keyed by the lowercased query; guarded by its own lock. */
    private val suggestCache = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<String>>?,
        ): Boolean = size > SUGGEST_CACHE_SIZE
    }

    /**
     * Tab browse params read from each channel's home response (`Videos`, `Live`, `Playlists`),
     * keyed by channel id; guarded by its own lock. Bounded so channel hopping does not grow it.
     */
    private val channelTabParams =
        object : LinkedHashMap<String, Map<YoutubeChannelTab, String>>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Map<YoutubeChannelTab, String>>?,
            ): Boolean = size > CHANNEL_TAB_CACHE_SIZE
        }

    // ---------------------------------------------------------------- search

    /**
     * Video search. [filters] narrows and orders the results via the search `params` protobuf
     * (sort, upload date, duration, features); the default filters are videos-only, exactly the
     * request earlier versions sent ([YoutubeClient.VIDEO_FILTER]).
     */
    suspend fun searchVideos(
        query: String,
        filters: YoutubeSearchFilters = YoutubeSearchFilters(),
    ): List<YoutubeVideo> = withContext(Dispatchers.IO) {
        val body = withClientContext(
            webContext(),
            buildJsonObject {
                put("query", query)
                filters.params()?.let { put("params", it) }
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

    /**
     * Remote search suggestions (the search box autocomplete) from YouTube's suggest endpoint.
     * Blank input answers an empty list without touching the network; results are cached per
     * client (LRU, [SUGGEST_CACHE_SIZE] queries). Any failure or timeout is logged and answers an
     * empty list — callers never need to catch.
     */
    suspend fun suggestQueries(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val key = trimmed.lowercase()
        synchronized(suggestCache) { suggestCache[key] }?.let { return@withContext it }
        val url = SUGGEST_URL.toHttpUrl().newBuilder()
            .addQueryParameter("client", "firefox")
            .addQueryParameter("ds", "yt")
            .addQueryParameter("hl", "en")
            .addQueryParameter("q", trimmed)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("User-Agent", WEB_UA)
            .build()
        val suggestions = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    log("youtube suggest failed: HTTP ${response.code}")
                    null
                } else {
                    YoutubeParsers.parseSuggestions(response.body?.string().orEmpty())
                }
            }
        } catch (e: Exception) {
            log("youtube suggest failed: ${e.message}")
            null
        } ?: return@withContext emptyList()
        synchronized(suggestCache) { suggestCache[key] = suggestions }
        suggestions
    }

    /** Drops the per-client search suggestion cache. */
    fun clearSuggestCache() {
        synchronized(suggestCache) { suggestCache.clear() }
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

    /**
     * One page of a channel tab. Pass [continuation] from a previous page's `nextToken` to fetch
     * the next page of the same tab.
     *
     * - [YoutubeChannelTab.HOME]: the channel's first browse page (no tab params), first
     *   [HOME_PAGE_LIMIT] video cards, no continuation (the home feed is not paged here).
     * - [YoutubeChannelTab.VIDEOS]: the uploads tab ([VIDEOS_TAB] on the first page).
     * - [YoutubeChannelTab.LIVE]: the channel's Live tab. Its browse params are read from the
     *   channel's home response (cached per channel) rather than hardcoded; when the response
     *   does not expose them the page is empty.
     * - [YoutubeChannelTab.PLAYLISTS]: the channel's Playlists tab, same param lookup, parsed as
     *   [YoutubePlaylist] cards with their continuation token.
     */
    suspend fun channelTab(
        channelId: String,
        tab: YoutubeChannelTab,
        continuation: String? = null,
    ): YoutubeChannelTabPage = withContext(Dispatchers.IO) {
        if (continuation != null) {
            val root = browseChannelPage(
                withClientContext(webContext(), buildJsonObject { put("continuation", continuation) }),
            )
            return@withContext if (tab == YoutubeChannelTab.PLAYLISTS) {
                YoutubeChannelTabPage(
                    playlists = YoutubeParsers.parsePlaylistLockups(root),
                    nextToken = YoutubeParsers.continuationToken(root),
                )
            } else {
                val page = YoutubeParsers.parseChannelVideos(root)
                YoutubeChannelTabPage(videos = page.items, nextToken = page.nextToken)
            }
        }
        when (tab) {
            YoutubeChannelTab.HOME -> {
                val root = browseChannelPage(channelBrowseBody(channelId, params = null))
                rememberChannelTabParams(channelId, root)
                YoutubeChannelTabPage(
                    videos = YoutubeParsers.parseLockupVideos(root)
                        .distinctBy { it.id }
                        .take(HOME_PAGE_LIMIT),
                )
            }
            YoutubeChannelTab.VIDEOS -> {
                val page = YoutubeParsers.parseChannelVideos(
                    browseChannelPage(channelBrowseBody(channelId, VIDEOS_TAB)),
                )
                YoutubeChannelTabPage(videos = page.items, nextToken = page.nextToken)
            }
            YoutubeChannelTab.LIVE, YoutubeChannelTab.PLAYLISTS -> {
                val params = resolveChannelTabParams(channelId, tab)
                    ?: return@withContext YoutubeChannelTabPage()
                val root = browseChannelPage(channelBrowseBody(channelId, params))
                if (tab == YoutubeChannelTab.PLAYLISTS) {
                    YoutubeChannelTabPage(
                        playlists = YoutubeParsers.parsePlaylistLockups(root),
                        nextToken = YoutubeParsers.continuationToken(root),
                    )
                } else {
                    val page = YoutubeParsers.parseChannelVideos(root)
                    YoutubeChannelTabPage(videos = page.items, nextToken = page.nextToken)
                }
            }
        }
    }

    private fun channelBrowseBody(channelId: String, params: String?): JsonObject =
        withClientContext(
            webContext(),
            buildJsonObject {
                put("browseId", channelId)
                if (params != null) put("params", params)
            },
        )

    private fun browseChannelPage(body: JsonObject): JsonObject = post(WEB_HOST, "browse", body, WEB_UA)

    private fun rememberChannelTabParams(channelId: String, root: JsonObject) {
        val params = YoutubeParsers.parseChannelTabParams(root)
        if (params.isNotEmpty()) {
            synchronized(channelTabParams) { channelTabParams[channelId] = params }
        }
    }

    /**
     * Browse params for [tab] of [channelId]. Cached from an earlier home response when there was
     * one; otherwise the channel home page is fetched once and parsed for its tab params.
     */
    private fun resolveChannelTabParams(channelId: String, tab: YoutubeChannelTab): String? {
        synchronized(channelTabParams) { channelTabParams[channelId] }?.let { cached ->
            return cached[tab]
        }
        val root = browseChannelPage(channelBrowseBody(channelId, params = null))
        val params = YoutubeParsers.parseChannelTabParams(root)
        if (params.isNotEmpty()) {
            synchronized(channelTabParams) { channelTabParams[channelId] = params }
        }
        return params[tab]
    }

    /**
     * One page of a playlist's videos, newest listed first by YouTube. [playlistId] may be given
     * with or without the `VL` browse prefix (`PL…`, `UU…`, `LL…`, …); the browse id is always
     * sent as `VL` + id. Pass [continuation] from a previous page's `nextToken` for older pages.
     */
    suspend fun playlistVideos(playlistId: String, continuation: String? = null): YoutubePage =
        withContext(Dispatchers.IO) {
            val body = if (continuation == null) {
                val id = YoutubeParsers.normalizePlaylistId(playlistId)
                if (id.isBlank()) return@withContext YoutubePage(emptyList())
                withClientContext(webContext(), buildJsonObject { put("browseId", "VL$id") })
            } else {
                withClientContext(webContext(), buildJsonObject { put("continuation", continuation) })
            }
            YoutubeParsers.parsePlaylistVideos(post(WEB_HOST, "browse", body, WEB_UA))
        }

    // ---------------------------------------------------------------- captions

    /**
     * Downloads and parses the timed caption cues for [track], requesting the track URL with
     * `fmt=json3` (replacing any `fmt` the player response put there). Any failure — bad URL,
     * HTTP error, non-JSON body — is logged and answers an empty list.
     */
    suspend fun fetchCaptionCues(track: YoutubeCaptionTrack): List<YoutubeCaptionCue> =
        withContext(Dispatchers.IO) {
            val url = track.url.trim().takeIf { it.isNotEmpty() }
                ?.toHttpUrlOrNull()
                ?.newBuilder()
                ?.setQueryParameter("fmt", "json3")
                ?.build()
                ?: return@withContext emptyList()
            val request = Request.Builder()
                .url(url)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("User-Agent", WEB_UA)
                .build()
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        log("youtube captions failed: HTTP ${response.code}")
                        emptyList<YoutubeCaptionCue>()
                    } else {
                        YoutubeParsers.parseCaptionJson3(response.body?.string().orEmpty())
                    }
                }
            }.onFailure { log("youtube captions failed: ${it.message}") }
                .getOrDefault(emptyList())
        }

    // ---------------------------------------------------------------- related

    /**
     * Related videos / Up next for [videoId], from the watch page's WEB `next` response. The
     * current video is filtered out so callers can append the list directly.
     */
    suspend fun relatedVideos(videoId: String): List<YoutubeVideo> = watchPage(videoId).related

    /**
     * One watch-page `next` call: the related rail and the video's chapters. Chapters live in the
     * description panel's `macroMarkersListRenderer` (`macroMarkersListItemRenderer`), which only
     * the watch response carries — the player response rarely has any.
     */
    suspend fun watchPage(videoId: String): YoutubeWatchPage = withContext(Dispatchers.IO) {
        val body = withClientContext(webContext(), buildJsonObject { put("videoId", videoId) })
        val root = post(WEB_HOST, "next", body, WEB_UA)
        YoutubeWatchPage(
            related = YoutubeParsers.parseRelated(root)
                .filterNot { it.id == videoId }
                .distinctBy { it.id },
            chapters = YoutubeParsers.parseChapters(root),
        )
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

        /** Google's search-suggest endpoint (`client=firefox` answers a plain JSON array). */
        const val SUGGEST_URL = "https://suggestqueries.google.com/complete/search"

        const val SUGGEST_CACHE_SIZE = 32
        const val CHANNEL_TAB_CACHE_SIZE = 32
        const val HOME_PAGE_LIMIT = 20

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
