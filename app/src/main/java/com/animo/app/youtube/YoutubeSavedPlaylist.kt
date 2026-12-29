package com.animo.app.youtube

import com.animo.app.AppLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.longOrNull

/**
 * A named list of videos the viewer saved by hand. Playlists themselves are ordered newest first
 * and [videos] inside one playlist are ordered newest first too.
 */
@Serializable
data class YoutubeSavedPlaylist(
    val id: String,
    val name: String,
    val videos: List<YoutubeVideo> = emptyList(),
    val createdAt: Long = 0L,
) {
    /** True when [videoId] is already saved in this playlist. */
    fun contains(videoId: String): Boolean = videos.any { it.id == videoId }
}

/**
 * Pure rules of the saved playlists, newest playlist first. Order is insertion order: a new
 * playlist or a newly added video is prepended, so a wall clock that steps backwards cannot
 * shuffle the list. Playlists are capped at [PlaylistLimit] and each playlist at
 * [PlaylistVideoLimit] videos, dropping the oldest entries.
 */
object YoutubeSavedPlaylists {

    /** Most saved playlists kept; older ones fall off the end like the other saved lists. */
    const val PlaylistLimit = 50

    /** Most videos kept in one playlist. */
    const val PlaylistVideoLimit = 500

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Puts a new empty playlist named [name] at the front. The name is trimmed and a blank name
     * or a blank / already used [id] leaves the list unchanged. The oldest playlist falls off the
     * end once [PlaylistLimit] is reached.
     */
    fun create(
        playlists: List<YoutubeSavedPlaylist>,
        name: String,
        now: Long,
        id: String,
    ): List<YoutubeSavedPlaylist> {
        val cleanName = name.trim()
        val cleanId = id.trim()
        if (cleanName.isEmpty() || cleanId.isEmpty()) return playlists
        if (playlists.any { it.id == cleanId }) return playlists
        val fresh = YoutubeSavedPlaylist(id = cleanId, name = cleanName, createdAt = now)
        return (listOf(fresh) + playlists).take(PlaylistLimit)
    }

    /**
     * Adds [video] at the front of the [playlistId] playlist. A video already saved there keeps
     * its place untouched (it is never duplicated), and a blank video id changes nothing.
     */
    fun addVideo(
        playlists: List<YoutubeSavedPlaylist>,
        playlistId: String,
        video: YoutubeVideo,
    ): List<YoutubeSavedPlaylist> {
        if (video.id.isBlank()) return playlists
        return playlists.map { playlist ->
            when {
                playlist.id != playlistId -> playlist
                playlist.videos.any { it.id == video.id } -> playlist
                else -> playlist.copy(
                    videos = (listOf(video) + playlist.videos).take(PlaylistVideoLimit),
                )
            }
        }
    }

    /** Saves [video] in [playlistId], or removes it when it is already saved there. */
    fun toggleVideo(
        playlists: List<YoutubeSavedPlaylist>,
        playlistId: String,
        video: YoutubeVideo,
    ): List<YoutubeSavedPlaylist> {
        if (video.id.isBlank()) return playlists
        val target = playlists.firstOrNull { it.id == playlistId } ?: return playlists
        return if (target.videos.any { it.id == video.id }) {
            removeVideos(playlists, playlistId, setOf(video.id))
        } else {
            addVideo(playlists, playlistId, video)
        }
    }

    /** Drops every video whose id is in [ids] from [playlistId], keeping the order of the rest. */
    fun removeVideos(
        playlists: List<YoutubeSavedPlaylist>,
        playlistId: String,
        ids: Set<String>,
    ): List<YoutubeSavedPlaylist> {
        if (ids.isEmpty()) return playlists
        return playlists.map { playlist ->
            if (playlist.id != playlistId) {
                playlist
            } else {
                playlist.copy(videos = playlist.videos.filterNot { it.id in ids })
            }
        }
    }

    /** Drops the [playlistId] playlist; unknown ids leave the list unchanged. */
    fun delete(
        playlists: List<YoutubeSavedPlaylist>,
        playlistId: String,
    ): List<YoutubeSavedPlaylist> = playlists.filterNot { it.id == playlistId }

    /** Renames [playlistId] to the trimmed [name]; a blank name or unknown id changes nothing. */
    fun rename(
        playlists: List<YoutubeSavedPlaylist>,
        playlistId: String,
        name: String,
    ): List<YoutubeSavedPlaylist> {
        val clean = name.trim()
        if (clean.isEmpty()) return playlists
        return playlists.map { playlist ->
            if (playlist.id == playlistId) playlist.copy(name = clean) else playlist
        }
    }

    /** Drops [videoId] from every playlist that has it (used when a video is hidden for good). */
    fun removeVideoFromAll(
        playlists: List<YoutubeSavedPlaylist>,
        videoId: String,
    ): List<YoutubeSavedPlaylist> {
        val clean = videoId.trim()
        if (clean.isEmpty()) return playlists
        return playlists.map { playlist ->
            if (playlist.videos.none { it.id == clean }) {
                playlist
            } else {
                playlist.copy(videos = playlist.videos.filterNot { it.id == clean })
            }
        }
    }

    /** All saved videos across every playlist, counting a video twice when it sits in two lists. */
    fun totalVideos(playlists: List<YoutubeSavedPlaylist>): Int = playlists.sumOf { it.videos.size }

    fun encode(playlists: List<YoutubeSavedPlaylist>): String = json.encodeToString(playlists)

    /**
     * Reads [raw] playlist by playlist and video by video, so one damaged or changed entry only
     * costs that entry instead of the whole list. Unknown keys are ignored, blank ids and
     * duplicate playlist ids are dropped (the first copy wins), a playlist's videos are
     * de-duplicated by id, and both the playlists and their videos are capped.
     */
    fun decode(raw: String?): List<YoutubeSavedPlaylist> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
        if (array == null) {
            AppLog.w("saved playlists are not a JSON array")
            return emptyList()
        }
        val seen = HashSet<String>()
        val items = ArrayList<YoutubeSavedPlaylist>(minOf(array.size, PlaylistLimit))
        var dropped = 0
        var droppedVideos = 0
        array.forEach { element ->
            val playlist = readPlaylist(element, onDroppedVideo = { droppedVideos += it })
            if (playlist == null || !seen.add(playlist.id)) {
                dropped++
                return@forEach
            }
            if (items.size < PlaylistLimit) items.add(playlist)
        }
        if (dropped > 0) AppLog.w("dropped $dropped unreadable saved playlist entries")
        if (droppedVideos > 0) AppLog.w("dropped $droppedVideos unreadable saved playlist videos")
        return items
    }

    /**
     * Reads one playlist object field by field, so a wrong-typed or missing field only costs that
     * field. A missing / blank / non-string `id` makes the whole row unreadable (`null`).
     */
    private fun readPlaylist(
        element: JsonElement,
        onDroppedVideo: (Int) -> Unit,
    ): YoutubeSavedPlaylist? {
        val obj = element as? JsonObject ?: return null
        val id = obj.string("id").trim()
        if (id.isEmpty()) return null
        return YoutubeSavedPlaylist(
            id = id,
            name = obj.string("name").trim(),
            videos = readVideos(obj["videos"] as? JsonArray, onDroppedVideo),
            createdAt = (obj["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    /** Reads one playlist's videos element by element, skipping blank ids and duplicates. */
    private fun readVideos(array: JsonArray?, onDroppedVideo: (Int) -> Unit): List<YoutubeVideo> {
        if (array == null || array.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        val videos = ArrayList<YoutubeVideo>(minOf(array.size, PlaylistVideoLimit))
        var dropped = 0
        array.forEach { element ->
            val video = runCatching {
                json.decodeFromJsonElement<YoutubeVideo>(element)
            }.getOrNull()
            if (video == null || video.id.isBlank() || !seen.add(video.id)) {
                dropped++
            } else if (videos.size < PlaylistVideoLimit) {
                videos.add(video)
            }
        }
        if (dropped > 0) onDroppedVideo(dropped)
        return videos
    }

    /** The string value of [key], or `""` when it is missing or not a JSON string. */
    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
}
