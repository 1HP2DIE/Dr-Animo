package com.animo.app.youtube

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.animo.app.AppLog
import com.animo.app.ui.theme.animoUiPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicInteger

/**
 * Subscribed YouTube channels, persisted in the shared `animo_ui` DataStore as one JSON array.
 *
 * A channel list is tiny and only ever read whole (the YouTube tab header, the channel page's
 * Add/Added button), so a JSON string is a better fit than a Room table and needs no migration.
 */
class YoutubePreferences(context: Context) {

    private val store = context.applicationContext.animoUiPreferences
    private val json = Json { ignoreUnknownKeys = true }

    val channels: Flow<List<YoutubeChannel>> = store.data
        .map { prefs -> decode(prefs[ChannelsKey]) }
        .distinctUntilChanged()

    suspend fun addChannel(channel: YoutubeChannel) {
        store.edit { prefs ->
            val current = decode(prefs[ChannelsKey])
            val next = if (current.any { it.id == channel.id }) {
                current.map { if (it.id == channel.id) channel else it }
            } else {
                current + channel
            }
            prefs[ChannelsKey] = json.encodeToString(next)
        }
    }

    suspend fun removeChannel(channelId: String) {
        store.edit { prefs ->
            val next = decode(prefs[ChannelsKey]).filterNot { it.id == channelId }
            if (next.isEmpty()) {
                prefs.remove(ChannelsKey)
            } else {
                prefs[ChannelsKey] = json.encodeToString(next)
            }
        }
    }

    private fun decode(raw: String?): List<YoutubeChannel> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<YoutubeChannel>>(raw) }
            .getOrDefault(emptyList())
    }

    /**
     * The watch page visitor id used by the VISIONOS player client (`X-Goog-Visitor-Id`). Kept
     * across launches so the session cookies in the shared browser store and this id belong to
     * the same visitor, like a returning browser instead of a fresh one on every play.
     */
    suspend fun visitorData(): String? =
        store.data.first()[VisitorKey]?.takeIf { it.isNotBlank() }

    suspend fun saveVisitorData(value: String) {
        store.edit { it[VisitorKey] = value }
    }

    // ---------------------------------------------------------------- watch history

    val watchHistory: Flow<List<YoutubeWatchProgress>> = store.data
        .map { prefs -> decodeHistory(prefs[HistoryKey]) }
        .distinctUntilChanged()

    /**
     * Upserts one video's playback position. Called throttled from the player (every few seconds
     * and on stop), so the JSON list stays small (capped at [HistoryLimit]) and the write is cheap.
     * Blank metadata from a partially resolved entry never overwrites richer stored metadata.
     */
    suspend fun recordWatch(
        video: YoutubeVideo,
        positionMs: Long,
        durationMs: Long,
        updatedAt: Long = System.currentTimeMillis(),
    ) {
        if (video.id.isBlank()) return
        if (positionMs <= 0L && durationMs <= 0L) return
        store.edit { prefs ->
            // "Pause watch history": checked inside the edit so a toggle lands atomically.
            if (prefs[HistoryPausedKey] == true) return@edit
            val current = decodeHistory(prefs[HistoryKey])
            val existing = current.firstOrNull { it.video.id == video.id }
            val oldVideo = existing?.video
            val mergedVideo = video.copy(
                title = video.title.ifBlank { oldVideo?.title.orEmpty() },
                channelId = video.channelId ?: oldVideo?.channelId,
                channelName = video.channelName?.takeIf { it.isNotBlank() } ?: oldVideo?.channelName,
                thumbnailUrl = video.thumbnailUrl?.takeIf { it.isNotBlank() } ?: oldVideo?.thumbnailUrl,
                durationSeconds = video.durationSeconds ?: oldVideo?.durationSeconds,
                durationText = video.durationText?.takeIf { it.isNotBlank() } ?: oldVideo?.durationText,
                viewsText = video.viewsText ?: oldVideo?.viewsText,
                publishedText = video.publishedText ?: oldVideo?.publishedText,
            )
            val knownDuration = durationMs.takeIf { it > 0L } ?: existing?.durationMs ?: 0L
            val clampedPosition = if (knownDuration > 0L) {
                positionMs.coerceIn(0L, knownDuration)
            } else {
                positionMs.coerceAtLeast(0L)
            }
            val refreshed = YoutubeWatchProgress(
                video = mergedVideo,
                positionMs = clampedPosition,
                durationMs = knownDuration,
                updatedAt = updatedAt,
            )
            val next = buildList {
                add(refreshed)
                current.forEach { item -> if (item.video.id != video.id) add(item) }
            }.sortedByDescending { it.updatedAt }.take(HistoryLimit)
            prefs[HistoryKey] = json.encodeToString(next)
        }
    }

    suspend fun removeWatch(videoId: String) = removeWatchHistory(setOf(videoId))

    /** Drops every history entry whose video id is in [ids]; the rest keep their order. */
    suspend fun removeWatchHistory(ids: Set<String>) {
        if (ids.isEmpty()) return
        store.edit { prefs ->
            val next = decodeHistory(prefs[HistoryKey]).filterNot { it.video.id in ids }
            if (next.isEmpty()) prefs.remove(HistoryKey) else prefs[HistoryKey] = json.encodeToString(next)
        }
    }

    suspend fun clearWatchHistory() {
        store.edit { it.remove(HistoryKey) }
    }

    /**
     * Puts removed history rows back (Undo), keeping their original timestamps and positions so the
     * list order and progress bars return exactly as they were. A row that is already back stays.
     */
    suspend fun restoreWatchHistory(items: List<YoutubeWatchProgress>) {
        if (items.isEmpty()) return
        store.edit { prefs ->
            val current = decodeHistory(prefs[HistoryKey])
            val known = current.map { it.video.id }.toSet()
            val next = (current + items.filterNot { it.video.id in known })
                .sortedByDescending { it.updatedAt }
                .take(HistoryLimit)
            prefs[HistoryKey] = json.encodeToString(next)
        }
    }

    // ---------------------------------------------------------------- history pause

    /** True = the player stops writing watch history (the history page's pause switch). */
    val historyPaused: Flow<Boolean> = store.data
        .map { prefs -> prefs[HistoryPausedKey] ?: false }
        .distinctUntilChanged()

    suspend fun setHistoryPaused(paused: Boolean) {
        store.edit { prefs -> prefs[HistoryPausedKey] = paused }
    }

    // ---------------------------------------------------------------- love

    /**
     * Loved videos and songs, newest first. The raw key is compared before decoding, so the
     * throttled watch-progress writes during playback never re-parse the love list.
     */
    val loved: Flow<List<YoutubeLovedItem>> = store.data
        .map { prefs -> prefs[LovedKey] }
        .distinctUntilChanged()
        .map { raw -> YoutubeLoveList.decode(raw) }

    /** Adds [video] to the love list or removes it when it is already there. */
    suspend fun toggleLoved(video: YoutubeVideo, music: Boolean) {
        store.edit { prefs ->
            val read = YoutubeLoveList.read(prefs[LovedKey])
            if (read.unreadable) keepUnreadableLoved(prefs)
            val next = YoutubeLoveList.toggle(
                read.items,
                video,
                music,
                System.currentTimeMillis(),
            )
            when {
                next.isNotEmpty() -> prefs[LovedKey] = YoutubeLoveList.encode(next)
                !read.unreadable -> prefs.remove(LovedKey)
            }
        }
    }

    /**
     * Refreshes the stored metadata and the [music] bucket of an already-loved video, keeping its
     * place in the list. Called when a loved video starts playing. A video that is not loved, or a
     * stored list that cannot be read, is left alone.
     */
    suspend fun refreshLoved(video: YoutubeVideo, music: Boolean) {
        if (video.id.isBlank()) return
        store.edit { prefs ->
            val read = YoutubeLoveList.read(prefs[LovedKey])
            if (read.unreadable) return@edit
            val next = YoutubeLoveList.refresh(read.items, video, music)
            if (next != read.items) prefs[LovedKey] = YoutubeLoveList.encode(next)
        }
    }

    /** Keeps an unreadable love blob aside so the next successful write cannot lose it. */
    private fun keepUnreadableLoved(prefs: MutablePreferences) {
        val raw = prefs[LovedKey] ?: return
        prefs[LovedBackupKey] = raw
        AppLog.w("loved list unreadable, kept a copy in ${LovedBackupKey.name}")
    }

    // ---------------------------------------------------------------- watch later

    /**
     * Videos saved to Watch later, newest first. The raw key is compared before decoding, so the
     * throttled watch-progress writes during playback never re-parse this list.
     */
    val watchLater: Flow<List<YoutubeVideo>> = store.data
        .map { prefs -> prefs[WatchLaterKey] }
        .distinctUntilChanged()
        .map { raw -> YoutubeWatchLater.decode(raw) }

    /** Saves [video] to Watch later or removes it when it is already there. */
    suspend fun toggleWatchLater(video: YoutubeVideo) {
        if (video.id.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeWatchLater.toggle(
                YoutubeWatchLater.decode(prefs[WatchLaterKey]),
                video,
            )
            if (next.isEmpty()) {
                prefs.remove(WatchLaterKey)
            } else {
                prefs[WatchLaterKey] = YoutubeWatchLater.encode(next)
            }
        }
    }

    /** Drops every video whose id is in [ids] from Watch later; the rest keep their order. */
    suspend fun removeWatchLater(ids: Set<String>) {
        if (ids.isEmpty()) return
        store.edit { prefs ->
            val next = YoutubeWatchLater.remove(
                YoutubeWatchLater.decode(prefs[WatchLaterKey]),
                ids,
            )
            if (next.isEmpty()) {
                prefs.remove(WatchLaterKey)
            } else {
                prefs[WatchLaterKey] = YoutubeWatchLater.encode(next)
            }
        }
    }

    // ---------------------------------------------------------------- not interested

    /**
     * Ids hidden from feeds, suggestions and related lists by "Not interested". Compared as the
     * raw key before decoding so unrelated writes never re-parse the list.
     */
    val ignoredIds: Flow<Set<String>> = store.data
        .map { prefs -> prefs[IgnoredKey] }
        .distinctUntilChanged()
        .map { raw -> YoutubeIgnored.decode(raw).toSet() }

    suspend fun ignoreVideo(id: String) {
        if (id.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeIgnored.add(YoutubeIgnored.decode(prefs[IgnoredKey]), id)
            prefs[IgnoredKey] = YoutubeIgnored.encode(next)
        }
    }

    /** Takes [videoId] back off the "Not interested" list (undo). */
    suspend fun unignoreVideo(videoId: String) {
        val clean = videoId.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val next = YoutubeIgnored.removeVideo(
                YoutubeIgnored.decodeSet(prefs[IgnoredKey]),
                clean,
            )
            writeIgnoredIds(prefs, IgnoredKey, next)
        }
    }

    /** Channel ids hidden from feeds and suggestions, newest first. Raw-key compared first. */
    val ignoredChannelIds: Flow<Set<String>> = store.data
        .map { prefs -> prefs[IgnoredChannelsKey] }
        .distinctUntilChanged()
        .map { raw -> YoutubeIgnored.decodeSet(raw) }

    suspend fun ignoreChannel(channelId: String) {
        val clean = channelId.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val next = YoutubeIgnored.addChannel(
                YoutubeIgnored.decodeSet(prefs[IgnoredChannelsKey]),
                clean,
            )
            writeIgnoredIds(prefs, IgnoredChannelsKey, next)
        }
    }

    /** Takes [channelId] back off the ignored channel list (undo). */
    suspend fun unignoreChannel(channelId: String) {
        val clean = channelId.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val next = YoutubeIgnored.removeChannel(
                YoutubeIgnored.decodeSet(prefs[IgnoredChannelsKey]),
                clean,
            )
            writeIgnoredIds(prefs, IgnoredChannelsKey, next)
        }
    }

    /** Empties both "Not interested" lists: ignored videos and ignored channels. */
    suspend fun clearIgnored() {
        store.edit { prefs ->
            prefs.remove(IgnoredKey)
            prefs.remove(IgnoredChannelsKey)
        }
    }

    private fun writeIgnoredIds(
        prefs: MutablePreferences,
        key: Preferences.Key<String>,
        ids: Set<String>,
    ) {
        if (ids.isEmpty()) prefs.remove(key) else prefs[key] = YoutubeIgnored.encode(ids)
    }

    // ---------------------------------------------------------------- saved playlists

    /**
     * Hand-built playlists, newest first. The raw key is compared before decoding, so unrelated
     * writes (watch progress, searches) never re-parse the playlists.
     */
    val playlists: Flow<List<YoutubeSavedPlaylist>> = store.data
        .map { prefs -> prefs[PlaylistsKey] }
        .distinctUntilChanged()
        .map { raw -> YoutubeSavedPlaylists.decode(raw) }

    /**
     * Creates an empty playlist named [name] (trimmed, capped) and optionally saves [first] in
     * it. Returns the new playlist id, or `null` when the name was blank and nothing was created.
     */
    suspend fun createPlaylist(name: String, first: YoutubeVideo? = null): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return null
        val now = System.currentTimeMillis()
        val id = nextPlaylistId(now)
        store.edit { prefs ->
            val created = YoutubeSavedPlaylists.create(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                clean,
                now,
                id,
            )
            val next = if (first != null) {
                YoutubeSavedPlaylists.addVideo(created, id, first)
            } else {
                created
            }
            writePlaylists(prefs, next)
        }
        return id
    }

    /** Saves [video] at the front of [playlistId]; a video already there is left as it is. */
    suspend fun addToPlaylist(playlistId: String, video: YoutubeVideo) {
        if (playlistId.isBlank() || video.id.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeSavedPlaylists.addVideo(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                playlistId,
                video,
            )
            writePlaylists(prefs, next)
        }
    }

    /** Saves [video] in [playlistId], or drops it when it is already saved there. */
    suspend fun toggleInPlaylist(playlistId: String, video: YoutubeVideo) {
        if (playlistId.isBlank() || video.id.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeSavedPlaylists.toggleVideo(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                playlistId,
                video,
            )
            writePlaylists(prefs, next)
        }
    }

    /** Drops every video whose id is in [ids] from [playlistId]; the rest keep their order. */
    suspend fun removeFromPlaylist(playlistId: String, ids: Set<String>) {
        if (playlistId.isBlank() || ids.isEmpty()) return
        store.edit { prefs ->
            val next = YoutubeSavedPlaylists.removeVideos(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                playlistId,
                ids,
            )
            writePlaylists(prefs, next)
        }
    }

    suspend fun deletePlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeSavedPlaylists.delete(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                playlistId,
            )
            writePlaylists(prefs, next)
        }
    }

    /** Renames [playlistId]; a blank name leaves the stored name alone. */
    suspend fun renamePlaylist(playlistId: String, name: String) {
        if (playlistId.isBlank() || name.isBlank()) return
        store.edit { prefs ->
            val next = YoutubeSavedPlaylists.rename(
                YoutubeSavedPlaylists.decode(prefs[PlaylistsKey]),
                playlistId,
                name,
            )
            writePlaylists(prefs, next)
        }
    }

    private fun writePlaylists(
        prefs: MutablePreferences,
        playlists: List<YoutubeSavedPlaylist>,
    ) {
        if (playlists.isEmpty()) {
            prefs.remove(PlaylistsKey)
        } else {
            prefs[PlaylistsKey] = YoutubeSavedPlaylists.encode(playlists)
        }
    }

    // ---------------------------------------------------------------- player behaviour

    /** Continue to the next related video when one finishes. On unless turned off. */
    val autoplay: Flow<Boolean> = store.data
        .map { prefs -> prefs[AutoplayKey] ?: true }
        .distinctUntilChanged()

    suspend fun setAutoplay(enabled: Boolean) {
        store.edit { it[AutoplayKey] = enabled }
    }

    /** Replay the same video instead of moving on when it finishes. Off by default. */
    val repeatVideo: Flow<Boolean> = store.data
        .map { prefs -> prefs[RepeatVideoKey] ?: false }
        .distinctUntilChanged()

    suspend fun setRepeatVideo(enabled: Boolean) {
        store.edit { it[RepeatVideoKey] = enabled }
    }

    /** Pick the next video at random instead of the next related one. Off by default. */
    val shuffleNext: Flow<Boolean> = store.data
        .map { prefs -> prefs[ShuffleNextKey] ?: false }
        .distinctUntilChanged()

    suspend fun setShuffleNext(enabled: Boolean) {
        store.edit { it[ShuffleNextKey] = enabled }
    }

    /** Turn captions on automatically while the player is muted. Off by default. */
    val captionsWhenMuted: Flow<Boolean> = store.data
        .map { prefs -> prefs[CaptionsWhenMutedKey] ?: false }
        .distinctUntilChanged()

    suspend fun setCaptionsWhenMuted(enabled: Boolean) {
        store.edit { it[CaptionsWhenMutedKey] = enabled }
    }

    // ---------------------------------------------------------------- recent searches

    /** Past search queries, newest first; shown as "Recent searches" while the box is empty. */
    val recentSearches: Flow<List<String>> = store.data
        .map { prefs -> decodeSearches(prefs[RecentSearchesKey]) }
        .distinctUntilChanged()

    /** Remembers a submitted query at the front, dropping an older spelling of the same words. */
    suspend fun addRecentSearch(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        store.edit { prefs ->
            val current = decodeSearches(prefs[RecentSearchesKey])
            val next = (listOf(clean) + current.filterNot { it.equals(clean, ignoreCase = true) })
                .take(RecentSearchLimit)
            prefs[RecentSearchesKey] = json.encodeToString(next)
        }
    }

    suspend fun removeRecentSearch(query: String) {
        store.edit { prefs ->
            val next = decodeSearches(prefs[RecentSearchesKey])
                .filterNot { it.equals(query, ignoreCase = true) }
            if (next.isEmpty()) {
                prefs.remove(RecentSearchesKey)
            } else {
                prefs[RecentSearchesKey] = json.encodeToString(next)
            }
        }
    }

    suspend fun clearRecentSearches() {
        store.edit { it.remove(RecentSearchesKey) }
    }

    private fun decodeSearches(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }
            .getOrDefault(emptyList())
    }

    /** Keep YouTube audio playing when the app is backgrounded / the screen turns off. */
    val backgroundPlay: Flow<Boolean> = store.data
        .map { prefs -> prefs[BackgroundPlayKey] ?: true }
        .distinctUntilChanged()

    suspend fun setBackgroundPlay(enabled: Boolean) {
        store.edit { it[BackgroundPlayKey] = enabled }
    }

    private fun decodeHistory(raw: String?): List<YoutubeWatchProgress> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<YoutubeWatchProgress>>(raw) }
            .getOrDefault(emptyList())
    }

    companion object {
        val ChannelsKey = stringPreferencesKey("youtube_channels")
        val VisitorKey = stringPreferencesKey("youtube_visitor_data")
        val HistoryKey = stringPreferencesKey("youtube_watch_history")
        val RecentSearchesKey = stringPreferencesKey("youtube_recent_searches")
        val LovedKey = stringPreferencesKey("youtube_loved")
        val LovedBackupKey = stringPreferencesKey("youtube_loved_backup")
        val WatchLaterKey = stringPreferencesKey("youtube_watch_later")
        val IgnoredKey = stringPreferencesKey("youtube_ignored")
        val IgnoredChannelsKey = stringPreferencesKey("youtube_ignored_channels")
        val PlaylistsKey = stringPreferencesKey("youtube_playlists")
        val BackgroundPlayKey = booleanPreferencesKey("youtube_background_play")
        val AutoplayKey = booleanPreferencesKey("youtube_autoplay")
        val RepeatVideoKey = booleanPreferencesKey("youtube_repeat_video")
        val ShuffleNextKey = booleanPreferencesKey("youtube_shuffle_next")
        val CaptionsWhenMutedKey = booleanPreferencesKey("youtube_captions_when_muted")
        val HistoryPausedKey = booleanPreferencesKey("youtube_history_paused")
        const val HistoryLimit = 100
        const val RecentSearchLimit = 12
        const val LoveLimit = YoutubeLoveList.LoveLimit
        const val WatchLaterLimit = YoutubeWatchLater.WatchLaterLimit
        const val IgnoredLimit = YoutubeIgnored.IgnoredLimit
        const val PlaylistLimit = YoutubeSavedPlaylists.PlaylistLimit
        const val PlaylistVideoLimit = YoutubeSavedPlaylists.PlaylistVideoLimit

        private val PlaylistSeq = AtomicInteger(0)
    }

    /**
     * A new playlist id: `pl-<base36 ms>-<sequence>`. The sequence keeps ids apart when two
     * playlists are created inside the same millisecond.
     */
    private fun nextPlaylistId(now: Long): String =
        "pl-" + now.toString(36) + "-" + PlaylistSeq.incrementAndGet().toString(36)
}
