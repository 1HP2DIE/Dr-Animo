package com.animo.app.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Pure InnerTube response parsers (WEB search/browse, WEB_REMIX music search, ANDROID_VR player).
 *
 * No Android types, no OkHttp: every function takes a parsed [JsonObject] so the exact response
 * shapes are covered by JVM unit tests (see `YoutubeParsingTest`). Shapes shift over time, so the
 * lookups walk the tree for the renderer names they know instead of indexing fixed paths.
 */
internal object YoutubeParsers {

    private val DurationRegex = Regex("^\\d{1,3}(:\\d{2}){1,2}$")
    private val NonArtistLabels = setOf(
        "song", "video", "album", "single", "ep", "playlist", "music video", "live", "podcast",
    )

    // --------------------------------------------------------------- search

    fun parseSearchVideos(root: JsonObject): List<YoutubeVideo> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeVideo>()
        for (renderer in renderers(root, "videoRenderer")) {
            val id = renderer.textOf("videoId") ?: continue
            if (!seen.add(id)) continue
            val title = renderer.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: continue
            val owner = renderer.obj("ownerText")
                ?: renderer.obj("longBylineText")
                ?: renderer.obj("shortBylineText")
            val ownerRun = owner?.arr("runs")?.firstOrNull() as? JsonObject
            val channelName = ownerRun?.textOf("text") ?: owner?.text()
            val channelId = ownerRun?.obj("navigationEndpoint")
                ?.obj("browseEndpoint")
                ?.textOf("browseId")
            val durationText = renderer.obj("lengthText")?.text()
            out += YoutubeVideo(
                id = id,
                title = title,
                channelId = channelId,
                channelName = channelName,
                thumbnailUrl = thumbUrl(renderer.obj("thumbnail")),
                durationSeconds = parseDurationSeconds(durationText),
                durationText = durationText,
                viewsText = renderer.obj("viewCountText")?.text(),
                publishedText = renderer.obj("publishedTimeText")?.text(),
            )
        }
        return out
    }

    /**
     * YouTube Music search (`music.youtube.com`). Each row is a `musicResponsiveListItemRenderer`
     * with one flex column for the title and one or more for artist / views / duration. Rows
     * without a video id are albums, artists or playlists and are skipped.
     */
    fun parseMusicSearch(root: JsonObject): List<YoutubeVideo> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeVideo>()
        for (renderer in renderers(root, "musicResponsiveListItemRenderer")) {
            val id = musicVideoId(renderer) ?: continue
            if (!seen.add(id)) continue
            val columns = renderer.arr("flexColumns")
                ?.mapNotNull { col ->
                    (col as? JsonObject)
                        ?.obj("musicResponsiveListItemFlexColumnRenderer")
                        ?.obj("text")
                        ?.text()
                }
                .orEmpty()
            val title = columns.firstOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val parts = columns.drop(1)
                .flatMap { it.split("•") }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val durationText = parts.lastOrNull { parseDurationSeconds(it) != null }
            val viewsText = parts.firstOrNull { part ->
                Regex("\\b(views?|plays?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(part)
            }
            val artist = parts.firstOrNull { part ->
                part != durationText &&
                    part != viewsText &&
                    part.lowercase() !in NonArtistLabels &&
                    !part.endsWith(" ago", ignoreCase = true)
            }
            val thumbnail = renderer.obj("thumbnail")
                ?.obj("musicThumbnailRenderer")
                ?.obj("thumbnail")
                ?.let(::thumbUrl)
                ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
            out += YoutubeVideo(
                id = id,
                title = title,
                channelName = artist,
                thumbnailUrl = thumbnail,
                durationSeconds = parseDurationSeconds(durationText),
                durationText = durationText,
                viewsText = viewsText,
            )
        }
        return out
    }

    private fun musicVideoId(renderer: JsonObject): String? {
        renderer.obj("playlistItemData")?.textOf("videoId")?.let { return it }
        // Flex columns / thumbnails carry the watch endpoint on song rows.
        for (element in renderer.walk()) {
            val obj = element as? JsonObject ?: continue
            obj.obj("watchEndpoint")?.textOf("videoId")?.let { return it }
        }
        return null
    }

    fun parseSearchChannels(root: JsonObject): List<YoutubeChannel> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeChannel>()
        for (renderer in renderers(root, "channelRenderer")) {
            val id = renderer.textOf("channelId") ?: continue
            if (!seen.add(id)) continue
            val title = renderer.obj("title")?.text()
                ?: renderer.obj("longBylineText")?.text()
                ?: continue
            val canonical = renderer.obj("navigationEndpoint")
                ?.obj("browseEndpoint")
                ?.textOf("canonicalBaseUrl")
            val handle = canonical
                ?.takeIf { it.startsWith("/@") || it.startsWith("@") }
                ?.removePrefix("/")
            out += YoutubeChannel(
                id = id,
                title = title,
                handle = handle,
                thumbnailUrl = thumbUrl(renderer.obj("thumbnail")),
                subscribersText = renderer.obj("subscriberCountText")?.text(),
                videoCountText = renderer.obj("videoCountText")?.text(),
                description = renderer.obj("descriptionSnippet")?.text(),
            )
        }
        return out
    }

    // --------------------------------------------------------------- channel

    /** `navigation/resolve_url` answer → the UC… channel id, when the URL pointed at a channel. */
    fun parseResolvedChannelId(root: JsonObject): String? {
        root.obj("endpoint")?.obj("browseEndpoint")?.textOf("browseId")?.let { return it }
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            val id = obj.obj("browseEndpoint")?.textOf("browseId") ?: continue
            if (id.startsWith("UC")) return id
        }
        return null
    }

    fun parseChannel(root: JsonObject): YoutubeChannel? {
        val meta = findValue(root, "channelMetadataRenderer") ?: return null
        val id = meta.textOf("externalId")
            ?: meta.textOf("channelUrl")?.substringAfter("/channel/", "")?.takeIf { it.isNotBlank() }
            ?: return null
        val header = findValue(root, "pageHeaderViewModel")
        val parts = header?.obj("metadata")
            ?.obj("contentMetadataViewModel")
            ?.arr("metadataRows")
            ?.flatMap { row ->
                (row as? JsonObject)?.arr("metadataParts")
                    ?.mapNotNull { part -> (part as? JsonObject)?.obj("text")?.text() }
                    .orEmpty()
            }
            .orEmpty()
        val vanity = meta.textOf("vanityChannelUrl")
        val handle = vanity?.substringAfter("@", "")?.takeIf { it.isNotBlank() }?.let { "@$it" }
            ?: parts.firstOrNull { it.startsWith("@") }
        val avatar = thumbUrl(meta.obj("avatar"))
            ?: header?.obj("image")
                ?.obj("decoratedAvatarViewModel")
                ?.obj("avatar")
                ?.obj("avatarViewModel")
                ?.obj("image")
                ?.arr("sources")
                ?.let(::bestSourceUrl)
        return YoutubeChannel(
            id = id,
            title = meta.textOf("title")?.takeIf { it.isNotBlank() } ?: return null,
            handle = handle,
            thumbnailUrl = avatar,
            subscribersText = parts.firstOrNull { it.contains("subscriber", ignoreCase = true) },
            videoCountText = parts.firstOrNull { it.contains("video", ignoreCase = true) },
            description = meta.textOf("description")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Any response built from `lockupViewModel` video cards: channel uploads (first page or
     * continuation), the watch page's `next` related list, and modern search shelves. Metadata is
     * laid out differently per surface, so parts are read via their `text` or `accessibilityLabel`
     * and the channel comes from the first metadata row / first UC… browse endpoint.
     */
    fun parseLockupVideos(root: JsonObject): List<YoutubeVideo> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeVideo>()
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            val lockup = obj.obj("lockupViewModel") ?: continue
            if (lockup.textOf("contentType") != "LOCKUP_CONTENT_TYPE_VIDEO") continue
            val id = lockup.textOf("contentId") ?: continue
            if (!seen.add(id)) continue
            lockupVideo(lockup)?.let { out += it }
        }
        return out
    }

    private fun lockupVideo(lockup: JsonObject): YoutubeVideo? {
        val id = lockup.textOf("contentId") ?: return null
        val meta = lockup.obj("metadata")?.obj("lockupMetadataViewModel")
        val title = meta?.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: return null
        val rows = meta.obj("metadata")
            ?.obj("contentMetadataViewModel")
            ?.arr("metadataRows")
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        val parts = rows.flatMap { row ->
            row.arr("metadataParts").orEmpty().mapNotNull { element ->
                val part = element as? JsonObject ?: return@mapNotNull null
                val text = part.obj("text")?.text()
                val a11y = part.textOf("accessibilityLabel")
                when {
                    text == null -> a11y
                    a11y != null && (a11y.contains("view", true) || a11y.contains("watching", true)) -> a11y
                    else -> text
                }
            }
        }
        val viewsText = parts.firstOrNull {
            it.contains("view", ignoreCase = true) ||
                it.contains("watching", ignoreCase = true) ||
                it.contains("streamed", ignoreCase = true)
        }
        val channelName = rows.firstOrNull()
            ?.arr("metadataParts")
            ?.singleOrNull()
            ?.let { (it as? JsonObject)?.obj("text")?.text() }
            ?.takeIf { candidate ->
                candidate.isNotBlank() &&
                    candidate != viewsText &&
                    !candidate.contains("view", true) &&
                    !candidate.contains("ago", true) &&
                    parseDurationSeconds(candidate) == null
            }
        val publishedText = parts.lastOrNull { part ->
            part != viewsText && part != channelName &&
                (part.contains("ago", true) || part.contains("stream", true) ||
                    part.contains("premier", true) || parseDurationSeconds(part) == null && !part.all { it.isDigit() })
        }
        val channelId = lockup.walk().filterIsInstance<JsonObject>()
            .mapNotNull { it.obj("browseEndpoint")?.textOf("browseId") }
            .firstOrNull { it.startsWith("UC") }
        val thumbnail = lockup.obj("contentImage")
            ?.obj("thumbnailViewModel")
            ?.obj("image")
            ?.arr("sources")
            ?.let(::bestSourceUrl)
        val badges = lockup.walk().filterIsInstance<JsonObject>()
            .mapNotNull { it.obj("thumbnailBadgeViewModel")?.textOf("text") }
        val durationText = badges.firstOrNull { parseDurationSeconds(it) != null }
        return YoutubeVideo(
            id = id,
            title = title,
            channelId = channelId,
            channelName = channelName,
            thumbnailUrl = thumbnail,
            durationSeconds = parseDurationSeconds(durationText),
            durationText = durationText,
            viewsText = viewsText,
            publishedText = publishedText,
        )
    }

    /**
     * Channel `browse` response (either the first page of the Videos tab or a continuation
     * response). Newer responses ship uploads as `lockupViewModel` entries.
     */
    fun parseChannelVideos(root: JsonObject): YoutubePage =
        YoutubePage(items = parseLockupVideos(root), nextToken = continuationToken(root))

    /**
     * Channel `browse` response → the `params` value of each tab that carries one. Reads both
     * shapes the web client ships: classic `tabRenderer` entries (title + `endpoint.browseEndpoint`)
     * and the newer `chipCloudChipRenderer` feed chips ("Latest", "Popular", "Live", …). Labels
     * that do not name a tab (sort chips, Shorts) are skipped; missing tabs stay absent so the
     * caller can answer an empty page instead of guessing a param.
     */
    fun parseChannelTabParams(root: JsonObject): Map<YoutubeChannelTab, String> {
        val out = LinkedHashMap<YoutubeChannelTab, String>()
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            val tab = obj.obj("tabRenderer") ?: obj.obj("chipCloudChipRenderer") ?: continue
            val label = tab.obj("title")?.text() ?: tab.obj("text")?.text() ?: continue
            val target = channelTabForLabel(label) ?: continue
            val params = tab.obj("endpoint")?.obj("browseEndpoint")?.textOf("params")
                ?: tab.obj("navigationEndpoint")?.obj("browseEndpoint")?.textOf("params")
                ?: continue
            out.putIfAbsent(target, params)
        }
        return out
    }

    private fun channelTabForLabel(label: String): YoutubeChannelTab? {
        val lower = label.trim().lowercase()
        return when {
            lower == "home" || lower == "featured" -> YoutubeChannelTab.HOME
            lower.contains("playlist") -> YoutubeChannelTab.PLAYLISTS
            lower.contains("live") -> YoutubeChannelTab.LIVE
            lower.contains("video") -> YoutubeChannelTab.VIDEOS
            else -> null
        }
    }

    /**
     * Channel Playlists tab cards: `lockupViewModel` entries with
     * `contentType == "LOCKUP_CONTENT_TYPE_PLAYLIST"`. Titles come from the lockup metadata title;
     * the thumbnail from its image sources. The playlist's own channel is the first `UC…`
     * browse endpoint inside the card, and the count is the metadata part mentioning
     * video/episode. The raw `contentId` is normalized with [normalizePlaylistId] so the id has no
     * `VL` browse prefix.
     */
    fun parsePlaylistLockups(root: JsonObject): List<YoutubePlaylist> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubePlaylist>()
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            val lockup = obj.obj("lockupViewModel") ?: continue
            if (lockup.textOf("contentType") != "LOCKUP_CONTENT_TYPE_PLAYLIST") continue
            val id = normalizePlaylistId(lockup.textOf("contentId") ?: continue)
            if (id.isBlank() || !seen.add(id)) continue
            lockupPlaylist(lockup, id)?.let { out += it }
        }
        return out
    }

    private fun lockupPlaylist(lockup: JsonObject, id: String): YoutubePlaylist? {
        val meta = lockup.obj("metadata")?.obj("lockupMetadataViewModel") ?: return null
        val title = meta.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: return null
        val parts = meta.obj("metadata")
            ?.obj("contentMetadataViewModel")
            ?.arr("metadataRows")
            ?.flatMap { row ->
                (row as? JsonObject)?.arr("metadataParts").orEmpty().mapNotNull { element ->
                    (element as? JsonObject)?.obj("text")?.text()
                }
            }
            .orEmpty()
        val videoCountText = parts.firstOrNull {
            it.contains("video", ignoreCase = true) || it.contains("episode", ignoreCase = true)
        }
        val channelName = parts.firstOrNull { part ->
            part.isNotBlank() &&
                part != videoCountText &&
                !part.equals("playlist", ignoreCase = true)
        }
        val channelId = lockup.walk().filterIsInstance<JsonObject>()
            .mapNotNull { it.obj("browseEndpoint")?.textOf("browseId") }
            .firstOrNull { it.startsWith("UC") }
        val thumbnail = lockup.obj("contentImage")
            ?.obj("thumbnailViewModel")
            ?.obj("image")
            ?.arr("sources")
            ?.let(::bestSourceUrl)
        return YoutubePlaylist(
            id = id,
            title = title,
            thumbnailUrl = thumbnail,
            videoCountText = videoCountText,
            channelName = channelName,
            channelId = channelId,
        )
    }

    /**
     * Playlist `browse` response (first page or continuation). Modern pages ship
     * `lockupViewModel` video cards; older/clients still answer `playlistVideoRenderer` rows, so
     * both are collected in page order and de-duplicated by video id.
     */
    fun parsePlaylistVideos(root: JsonObject): YoutubePage {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeVideo>()
        for (video in parseLockupVideos(root)) {
            if (seen.add(video.id)) out += video
        }
        for (renderer in renderers(root, "playlistVideoRenderer")) {
            val id = renderer.textOf("videoId") ?: continue
            if (!seen.add(id)) continue
            val title = renderer.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: continue
            val owner = renderer.obj("shortBylineText") ?: renderer.obj("ownerText")
            val ownerRun = owner?.arr("runs")?.firstOrNull() as? JsonObject
            val durationText = renderer.obj("lengthText")?.text()
            out += YoutubeVideo(
                id = id,
                title = title,
                channelId = ownerRun?.obj("navigationEndpoint")
                    ?.obj("browseEndpoint")
                    ?.textOf("browseId"),
                channelName = ownerRun?.textOf("text") ?: owner?.text(),
                thumbnailUrl = thumbUrl(renderer.obj("thumbnail")),
                durationSeconds = parseDurationSeconds(durationText),
                durationText = durationText,
            )
        }
        return YoutubePage(items = out, nextToken = continuationToken(root))
    }

    /** `VLPL…` → `PL…`: the playlist id without the InnerTube browse prefix. */
    fun normalizePlaylistId(raw: String): String = raw.trim().removePrefix("VL")

    /**
     * Watch-page `next` response: related videos / Up next. Current responses ship them as
     * `lockupViewModel` cards; older or alternate surfaces still answer `compactVideoRenderer` /
     * `videoRenderer`, so all three are collected in page order.
     */
    fun parseRelated(root: JsonObject): List<YoutubeVideo> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<YoutubeVideo>()
        for (video in parseLockupVideos(root)) {
            if (seen.add(video.id)) out += video
        }
        for (key in listOf("compactVideoRenderer", "videoRenderer")) {
            for (renderer in renderers(root, key)) {
                val id = renderer.textOf("videoId") ?: continue
                if (!seen.add(id)) continue
                val title = renderer.obj("title")?.text()?.takeIf { it.isNotBlank() } ?: continue
                val owner = renderer.obj("shortBylineText")
                    ?: renderer.obj("ownerText")
                    ?: renderer.obj("longBylineText")
                val ownerRun = owner?.arr("runs")?.firstOrNull() as? JsonObject
                val channelName = ownerRun?.textOf("text") ?: owner?.text()
                val channelId = ownerRun?.obj("navigationEndpoint")
                    ?.obj("browseEndpoint")
                    ?.textOf("browseId")
                val durationText = renderer.obj("lengthText")?.text()
                out += YoutubeVideo(
                    id = id,
                    title = title,
                    channelId = channelId,
                    channelName = channelName,
                    thumbnailUrl = thumbUrl(renderer.obj("thumbnail")),
                    durationSeconds = parseDurationSeconds(durationText),
                    durationText = durationText,
                    viewsText = renderer.obj("shortViewCountText")?.text()
                        ?: renderer.obj("viewCountText")?.text(),
                    publishedText = renderer.obj("publishedTimeText")?.text(),
                )
            }
        }
        return out
    }

    fun continuationToken(root: JsonObject): String? {
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            obj.obj("continuationItemRenderer")
                ?.obj("continuationEndpoint")
                ?.obj("continuationCommand")
                ?.textOf("token")
                ?.let { return it }
        }
        for (element in root.walk()) {
            val obj = element as? JsonObject ?: continue
            obj.obj("continuationCommand")?.textOf("token")?.let { return it }
        }
        return null
    }

    // --------------------------------------------------------------- player

    private val VisitorDataRegex = Regex("\"VISITOR_DATA\":\"([^\"]+)\"")

    /**
     * The watch page's visitor identity (`"VISITOR_DATA":"…"`). The VISIONOS player client refuses
     * requests without it (`X-Goog-Visitor-Id`); the page carries the value more than once, and the
     * longest match is the session visitor id.
     */
    fun extractVisitorData(html: String): String? =
        VisitorDataRegex.findAll(html).map { it.groupValues[1] }.maxByOrNull { it.length }

    /**
     * @param allowCiphered when true, ranges from `signatureCipher` are kept with the cipher's base
     *   URL as a placeholder (they carry no signature and are not playable as-is). The web player
     *   HTML answers that way; the signed URLs come from the invisible-WebView fallback, which
     *   swaps them in via [mergeCapturedUrls].
     */
    fun parsePlayer(
        root: JsonObject,
        fallbackVideoId: String,
        allowCiphered: Boolean = false,
    ): YoutubeStreamInfo {
        val status = root.obj("playabilityStatus")
        val state = status?.textOf("status")
        if (state != null && state != "OK") {
            throw YoutubeException(status.textOf("reason") ?: "This video is unavailable")
        }
        val details = root.obj("videoDetails")
        val id = details?.textOf("videoId") ?: fallbackVideoId
        val streaming = root.obj("streamingData")
        val formats = buildList {
            streaming?.arr("formats")?.forEach { element ->
                parseFormat(element as? JsonObject, fromAdaptive = false, allowCiphered = allowCiphered)
                    ?.let(::add)
            }
            streaming?.arr("adaptiveFormats")?.forEach { element ->
                parseFormat(element as? JsonObject, fromAdaptive = true, allowCiphered = allowCiphered)
                    ?.let(::add)
            }
        }
        val isLive = details?.boolOf("isLive") == true ||
            status?.obj("liveStreamability") != null ||
            (details?.boolOf("isLiveContent") == true && streaming?.textOf("hlsManifestUrl") != null)
        val thumbnail = thumbUrl(details?.obj("thumbnail"))
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        return YoutubeStreamInfo(
            videoId = id,
            title = details?.textOf("title")?.takeIf { it.isNotBlank() } ?: "YouTube video",
            author = details?.textOf("author").orEmpty(),
            channelId = details?.textOf("channelId"),
            lengthSeconds = details?.textOf("lengthSeconds")?.toIntOrNull() ?: 0,
            thumbnailUrl = thumbnail,
            isLive = isLive,
            hlsUrl = streaming?.textOf("hlsManifestUrl"),
            formats = formats,
            captionTracks = parseCaptionTracks(root),
            chapters = parseChapters(root),
        )
    }

    /**
     * Chapter markers from the player response. Newer responses carry them in
     * `multiMarkersPlayerBarRenderer.markersMap[].value.chapters[].chapterRenderer` (the
     * Description / Chapters bar); older ones use `chapteredPlayerBarRenderer.chapters` and the
     * description panel's `macroMarkersListItemRenderer`. Every `chapterRenderer` carry a
     * `timeRangeStartMillis` and a title; entries without a title or start are ignored and
     * duplicates (same start) are collapsed.
     */
    fun parseChapters(root: JsonObject): List<YoutubeChapter> {
        val candidates = renderers(root, "chapterRenderer") +
            renderers(root, "macroMarkersListItemRenderer")
        val byStart = LinkedHashMap<Long, YoutubeChapter>()
        for (renderer in candidates) {
            // The player overlay's chapterRenderer carries `timeRangeStartMillis`; the watch page's
            // description chapter rows only carry the start as `onTap.watchEndpoint.startTimeSeconds`
            // or the "12:34" in `timeDescription`, so accept all three shapes.
            val startMs = renderer.longOf("timeRangeStartMillis")
                ?: renderer.obj("onTap")?.obj("watchEndpoint")?.longOf("startTimeSeconds")
                    ?.let { it * 1000L }
                ?: renderer.obj("timeDescription")?.text()
                    ?.let { parseDurationSeconds(it) }
                    ?.let { it * 1_000L }
                ?: continue
            if (startMs < 0L) continue
            val title = renderer.obj("title")?.text()?.trim().orEmpty()
            if (title.isEmpty()) continue
            byStart.putIfAbsent(startMs, YoutubeChapter(startMs = startMs, title = title))
        }
        return byStart.values.sortedBy { it.startMs }
    }

    /**
     * Caption tracks from `captions.playerCaptionsTracklistRenderer.captionTracks`. Each track's
     * name prefers `simpleText` and falls back to the joined `runs`; `kind == "asr"` marks the
     * auto-generated track. Entries without a `baseUrl` are skipped.
     */
    private fun parseCaptionTracks(root: JsonObject): List<YoutubeCaptionTrack> {
        val list = root.obj("captions")
            ?.obj("playerCaptionsTracklistRenderer")
            ?.arr("captionTracks")
            ?: return emptyList()
        return list.mapNotNull { element ->
            val track = element as? JsonObject ?: return@mapNotNull null
            val url = track.textOf("baseUrl") ?: return@mapNotNull null
            YoutubeCaptionTrack(
                url = url,
                languageCode = track.textOf("languageCode").orEmpty(),
                name = track.obj("name")?.text().orEmpty(),
                autoGenerated = track.textOf("kind") == "asr",
                vssId = track.textOf("vssId").orEmpty(),
            )
        }
    }

    /**
     * Parses a `fmt=json3` timedtext body into caption cues. Each `events[]` entry carries
     * `tStartMs`, an optional `dDurationMs`, and `segs[].utf8` pieces that are joined; events
     * without text (e.g. window/style markers) are skipped. When `dDurationMs` is missing or
     * non-positive the cue keeps `endMs == startMs` so [YoutubeCaptions.activeCue] can end it at
     * the next cue's start. Cues are returned sorted by start time.
     */
    fun parseCaptionJson3(body: String): List<YoutubeCaptionCue> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: return emptyList()
        val events = root.arr("events") ?: return emptyList()
        val cues = ArrayList<YoutubeCaptionCue>()
        for (element in events) {
            val event = element as? JsonObject ?: continue
            val start = event.longOf("tStartMs") ?: continue
            val duration = event.longOf("dDurationMs") ?: 0L
            val segs = event.arr("segs") ?: continue
            val text = segs.joinToString("") { seg ->
                ((seg as? JsonObject)?.textOf("utf8")).orEmpty()
            }.trim()
            if (text.isEmpty()) continue
            val end = if (duration > 0L) start + duration else start
            cues += YoutubeCaptionCue(startMs = start, endMs = end, text = text)
        }
        return cues.sortedBy { it.startMs }
    }

    // --------------------------------------------------------------- suggest

    /**
     * Suggestion list from the search-suggest endpoint's `client=firefox` response:
     * `["query", ["s1", "s2", …], {…}]`. Reads element 1, trims, drops blanks, de-duplicates and
     * caps at 10 entries. Anything else answers an empty list.
     */
    fun parseSuggestions(body: String): List<String> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonArray }.getOrNull()
            ?: return emptyList()
        val list = root.getOrNull(1) as? JsonArray ?: return emptyList()
        val seen = LinkedHashSet<String>()
        for (element in list) {
            val primitive = element as? JsonPrimitive ?: continue
            if (!primitive.isString) continue
            val text = primitive.content.trim()
            if (text.isEmpty()) continue
            seen += text
            if (seen.size >= MAX_SUGGESTIONS) break
        }
        return seen.toList()
    }

    private const val MAX_SUGGESTIONS = 10

    private fun parseFormat(
        raw: JsonObject?,
        fromAdaptive: Boolean,
        allowCiphered: Boolean = false,
    ): YoutubeFormat? {
        val o = raw ?: return null
        val itag = o.intOf("itag") ?: return null
        // Signature-ciphered formats have no direct `url`; ANDROID_VR answers with plain URLs. The
        // web player HTML answers with `signatureCipher` ("url=…&sp=sig&s=…"), whose url is the
        // unsigned base — usable as metadata only, replaced once the WebView fallback captures the
        // signed request.
        val url = o.textOf("url") ?: if (allowCiphered) {
            cipherBaseUrl(o.textOf("signatureCipher"))
        } else {
            null
        } ?: return null
        val mime = o.textOf("mimeType") ?: return null
        val isAudio = mime.startsWith("audio/")
        val isVideo = mime.startsWith("video/")
        if (!isAudio && !isVideo) return null
        return YoutubeFormat(
            itag = itag,
            url = url,
            mimeType = mime,
            height = o.intOf("height"),
            width = o.intOf("width"),
            qualityLabel = o.textOf("qualityLabel"),
            fps = o.intOf("fps"),
            bitrate = o.intOf("averageBitrate") ?: o.intOf("bitrate") ?: 0,
            audioOnly = isAudio && !isVideo,
            videoOnly = fromAdaptive && isVideo,
            contentLength = o.textOf("contentLength")?.toLongOrNull(),
        )
    }

    /** `url=aHR0c…&sp=sig&s=…` → the percent-decoded base `url` value. */
    private fun cipherBaseUrl(cipher: String?): String? {
        val raw = cipher?.substringAfter("url=", "")?.substringBefore("&")
        if (raw.isNullOrBlank()) return null
        return runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    /**
     * Pulls `ytInitialPlayerResponse` out of a watch page HTML. The assignment is followed by a
     * JSON object; string-aware brace matching finds its end without needing a DOM parser.
     */
    fun extractPlayerResponse(html: String): JsonObject? {
        val marker = "ytInitialPlayerResponse"
        var from = 0
        while (true) {
            val at = html.indexOf(marker, from)
            if (at < 0) return null
            from = at + marker.length
            val open = html.indexOf('{', from)
            if (open < 0) return null
            // Skip matches like `ytInitialPlayerResponse` used as a bare identifier/property.
            val between = html.substring(from, open).trim()
            if (between.length > 3 || between.any { it != '=' && !it.isWhitespace() }) continue
            val json = sliceObject(html, open) ?: continue
            val parsed = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
                ?: continue
            if (parsed.containsKey("playabilityStatus") || parsed.containsKey("streamingData")) return parsed
        }
    }

    /** JSON object starting at [open] (which must be `{`), honouring strings and escapes. */
    private fun sliceObject(html: String, open: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in open until html.length) {
            val ch = html[index]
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
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return html.substring(open, index + 1)
                }
            }
        }
        return null
    }

    /**
     * Swaps the signed googlevideo URLs the WebView fallback captured into a web-player
     * [YoutubeStreamInfo]: only formats whose itag was captured survive. When the page metadata
     * could not be read, [synthesizeCaptured] builds the formats from the URLs alone.
     */
    fun mergeCapturedUrls(
        info: YoutubeStreamInfo,
        captured: Map<Int, CapturedUrl>,
    ): YoutubeStreamInfo {
        val merged = info.formats.mapNotNull { format ->
            val hit = captured[format.itag] ?: return@mapNotNull null
            format.copy(url = hit.url, mimeType = format.mimeType.ifBlank { hit.mimeType })
        }
        if (merged.isNotEmpty()) return info.copy(formats = merged)
        return synthesizeCaptured(info.videoId, info.title, info.author, info.lengthSeconds, info.thumbnailUrl, captured)
            .copy(captionTracks = info.captionTracks, chapters = info.chapters)
    }

    /**
     * Builds formats from captured URLs alone. Heights/muxed flags come from the handful of itags
     * YouTube has shipped for years; the URL's `mime` parameter supplies the type.
     */
    fun synthesizeCaptured(
        videoId: String,
        title: String,
        author: String,
        lengthSeconds: Int,
        thumbnailUrl: String?,
        captured: Map<Int, CapturedUrl>,
    ): YoutubeStreamInfo {
        val formats = captured.map { (itag, hit) ->
            val spec = ItagSpecs[itag]
            val mime = hit.mimeType.ifBlank { spec?.mime.orEmpty() }
            val isAudio = mime.startsWith("audio/")
            val isMuxed = spec?.muxed == true
            YoutubeFormat(
                itag = itag,
                url = hit.url,
                mimeType = mime.ifBlank { "video/mp4" },
                height = spec?.height,
                qualityLabel = spec?.height?.let { "${it}p" },
                audioOnly = isAudio,
                videoOnly = !isAudio && !isMuxed,
            )
        }
        return YoutubeStreamInfo(
            videoId = videoId,
            title = title.ifBlank { "YouTube video" },
            author = author,
            lengthSeconds = lengthSeconds,
            thumbnailUrl = thumbnailUrl,
            formats = formats,
        )
    }

    private data class ItagSpec(val height: Int?, val muxed: Boolean, val mime: String)

    /** Long-lived YouTube itag meanings (muxed 18/22, AVC video, AAC/Opus audio). */
    private val ItagSpecs: Map<Int, ItagSpec> = mapOf(
        18 to ItagSpec(360, true, "video/mp4"),
        22 to ItagSpec(720, true, "video/mp4"),
        17 to ItagSpec(144, true, "video/mp4"),
        137 to ItagSpec(1080, false, "video/mp4"),
        136 to ItagSpec(720, false, "video/mp4"),
        135 to ItagSpec(480, false, "video/mp4"),
        134 to ItagSpec(360, false, "video/mp4"),
        133 to ItagSpec(240, false, "video/mp4"),
        160 to ItagSpec(144, false, "video/mp4"),
        140 to ItagSpec(null, false, "audio/mp4"),
        139 to ItagSpec(null, false, "audio/mp4"),
        251 to ItagSpec(null, false, "audio/webm"),
        250 to ItagSpec(null, false, "audio/webm"),
        249 to ItagSpec(null, false, "audio/webm"),
    )

    // --------------------------------------------------------------- helpers

    /** `12:34` / `1:02:03` → seconds; anything else is not a duration. */
    fun parseDurationSeconds(text: String?): Int? {
        val value = text?.trim() ?: return null
        if (!DurationRegex.matches(value)) return null
        var total = 0
        for (part in value.split(":")) {
            total = total * 60 + (part.toIntOrNull() ?: return null)
        }
        return total
    }

    /** Depth-first walk yielding the object values stored under [key], at any depth. */
    private fun renderers(root: JsonObject, key: String): Sequence<JsonObject> =
        root.walk().filterIsInstance<JsonObject>().mapNotNull { it.obj(key) }

    private fun findValue(root: JsonObject, key: String): JsonObject? =
        root.walk().filterIsInstance<JsonObject>().firstNotNullOfOrNull { it.obj(key) }

    private fun JsonObject.walk(): Sequence<JsonElement> = sequence {
        yield(this@walk)
        for (value in this@walk.values) yieldAll(value.walk())
    }

    private fun JsonElement.walk(): Sequence<JsonElement> = sequence {
        yield(this@walk)
        when (this@walk) {
            is JsonObject -> for (value in values) yieldAll(value.walk())
            is JsonArray -> for (value in this@walk) yieldAll(value.walk())
            else -> Unit
        }
    }

    /** `{"simpleText": …}` / `{"content": …}` / `{"runs": [{"text": …}]}` → one plain string. */
    private fun JsonObject.text(): String? {
        textOf("simpleText")?.let { return it }
        textOf("content")?.let { return it }
        arr("runs")?.let { runs ->
            val joined = runs.joinToString("") { run ->
                (run as? JsonObject)?.textOf("text").orEmpty()
            }
            if (joined.isNotBlank()) return joined
        }
        return null
    }

    private fun JsonObject.textOf(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.takeIf { it.isNotBlank() }

    private fun JsonObject.intOf(key: String): Int? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.toIntOrNull()

    private fun JsonObject.longOf(key: String): Long? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.content
            ?.toLongOrNull()

    private fun JsonObject.boolOf(key: String): Boolean? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it !is JsonNull }
            ?.booleanOrNull

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun thumbUrl(thumbnail: JsonObject?): String? =
        bestSourceUrl(thumbnail?.arr("thumbnails"))

    private fun bestSourceUrl(sources: JsonArray?): String? =
        sources?.mapNotNull { it as? JsonObject }
            ?.maxByOrNull { (it.intOf("width") ?: 0).toLong() * (it.intOf("height") ?: 1).toLong() }
            ?.textOf("url")
}
