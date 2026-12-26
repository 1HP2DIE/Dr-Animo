package com.animo.app.youtube

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.animo.app.ui.theme.animoUiPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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

    companion object {
        val ChannelsKey = stringPreferencesKey("youtube_channels")
        val VisitorKey = stringPreferencesKey("youtube_visitor_data")
    }
}
