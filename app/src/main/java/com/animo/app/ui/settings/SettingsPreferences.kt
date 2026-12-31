package com.animo.app.ui.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.AudioLanguageChain
import com.animo.app.ui.theme.animoUiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Playback + catalogue preferences, persisted in the shared `animo_ui` DataStore.
 *
 * The player is owned by another agent, so these keys are written here and are ready to be read
 * wherever playback starts (they are not consumed by the player screen yet).
 */
class SettingsPreferences(private val context: Context) {

    private val store = context.animoUiPreferences
    private val json = Json { ignoreUnknownKeys = true }

    val autoplayNext: Flow<Boolean> = store.data
        .map { prefs -> prefs[AutoplayNextKey] ?: true }
        .distinctUntilChanged()

    val defaultAudio: Flow<AudioTrack> = store.data
        .map { prefs ->
            prefs[DefaultAudioKey]?.let { name -> AudioTrack.entries.firstOrNull { it.name == name } }
                ?: AudioTrack.SUB
        }
        .distinctUntilChanged()

    /**
     * True = playback opens straight into full screen (the old behaviour). False = the video plays
     * at the top of the title page and full screen is one tap away.
     */
    val autoFullscreen: Flow<Boolean> = store.data
        .map { prefs -> prefs[AutoFullscreenKey] ?: false }
        .distinctUntilChanged()

    /** Ordered audio-language preference chain; empty = unset (legacy default pick). */
    val preferredAudioLanguages: Flow<List<String>> = store.data
        .map { prefs -> AudioLanguageChain.parse(prefs[PreferredAudioLanguagesKey]) }
        .distinctUntilChanged()

    /** Quality a download starts at when the viewer does not pick one from the list. */
    val downloadQuality: Flow<DownloadQuality> = store.data
        .map { prefs ->
            prefs[DownloadQualityKey]?.let { name -> DownloadQuality.entries.firstOrNull { it.name == name } }
                ?: DownloadQuality.HD
        }
        .distinctUntilChanged()

    /** Persisted tree URI of the folder the viewer chose for downloads; `null` = Downloads folder. */
    val downloadFolderUri: Flow<String?> = store.data
        .map { prefs -> prefs[DownloadFolderUriKey] }
        .distinctUntilChanged()

    /** Display name of [downloadFolderUri] (for Settings); empty when the default is used. */
    val downloadFolderName: Flow<String> = store.data
        .map { prefs -> prefs[DownloadFolderNameKey].orEmpty() }
        .distinctUntilChanged()

    /** Download only while on an unmetered Wi-Fi connection (off by default). */
    val wifiOnlyDownloads: Flow<Boolean> = store.data
        .map { prefs -> prefs[WifiOnlyDownloadsKey] ?: false }
        .distinctUntilChanged()

    /** Wall-clock time of the last *finished* sync; `null` = this install has never completed one. */
    val lastSyncEpoch: Flow<Long?> = store.data
        .map { prefs -> prefs[LastSyncEpochKey] }
        .distinctUntilChanged()

    /**
     * The app version whose release notes the user has already opened. `null` on a first install,
     * which is deliberately treated as "unseen" — those notes really are new to them.
     */
    val changelogSeenVersion: Flow<String?> = store.data
        .map { prefs -> prefs[ChangelogSeenKey] }
        .distinctUntilChanged()

    suspend fun setAutoplayNext(enabled: Boolean) {
        store.edit { prefs -> prefs[AutoplayNextKey] = enabled }
    }

    suspend fun setAutoFullscreen(enabled: Boolean) {
        store.edit { prefs -> prefs[AutoFullscreenKey] = enabled }
    }

    suspend fun setDownloadQuality(quality: DownloadQuality) {
        store.edit { prefs -> prefs[DownloadQualityKey] = quality.name }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        store.edit { prefs -> prefs[WifiOnlyDownloadsKey] = enabled }
    }

    /** Saves the tree URI picked in the system folder picker and the name shown in Settings. */
    suspend fun setDownloadFolder(uri: String, name: String) {
        store.edit { prefs ->
            prefs[DownloadFolderUriKey] = uri
            prefs[DownloadFolderNameKey] = name
        }
    }

    /** Back to the shared Downloads folder (`Download/Animo`). */
    suspend fun clearDownloadFolder() {
        store.edit { prefs ->
            prefs.remove(DownloadFolderUriKey)
            prefs.remove(DownloadFolderNameKey)
        }
    }

    suspend fun setDefaultAudio(audio: AudioTrack) {
        store.edit { prefs -> prefs[DefaultAudioKey] = audio.name }
    }

    suspend fun setPreferredAudioLanguages(codes: List<String>) {
        val normalized = AudioLanguageChain.format(codes)
        store.edit { prefs ->
            if (normalized.isEmpty()) {
                prefs.remove(PreferredAudioLanguagesKey)
            } else {
                prefs[PreferredAudioLanguagesKey] = normalized
            }
        }
    }

    /**
     * Stamps "Last sync". Called from every completed sync path (catalogue, Home-triggered, Hindi),
     * so callers must only pass a time for a run that actually finished — not for a no-op or error.
     */
    suspend fun recordSync(epochMs: Long) {
        store.edit { prefs -> prefs[LastSyncEpochKey] = epochMs }
    }

    suspend fun markChangelogSeen(version: String) {
        store.edit { prefs -> prefs[ChangelogSeenKey] = version }
    }

    /** Past Browse/search queries, newest first — the "Recent searches" chips under the box. */
    val recentSearches: Flow<List<String>> = store.data
        .map { prefs -> decodeSearches(prefs[RecentSearchesKey]) }
        .distinctUntilChanged()

    /** Remembers [query] as a recent search, moving an earlier copy to the front. */
    suspend fun recordSearch(query: String) {
        val clean = query.trim().replace(Regex("\\s+"), " ").take(SearchLimit)
        if (clean.length < 2) return
        store.edit { prefs ->
            val current = decodeSearches(prefs[RecentSearchesKey])
            val next = (listOf(clean) + current.filterNot { it.equals(clean, ignoreCase = true) })
                .take(RecentSearchLimit)
            prefs[RecentSearchesKey] = json.encodeToString(next)
        }
    }

    suspend fun removeSearch(query: String) {
        store.edit { prefs ->
            val next = decodeSearches(prefs[RecentSearchesKey]).filterNot { it == query }
            if (next.isEmpty()) prefs.remove(RecentSearchesKey) else prefs[RecentSearchesKey] = json.encodeToString(next)
        }
    }

    suspend fun clearSearches() {
        store.edit { prefs -> prefs.remove(RecentSearchesKey) }
    }

    private fun decodeSearches(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    /**
     * Size of the Room database files on disk. Cheap enough to call when Settings opens: it is a
     * handful of `stat` calls, no full scan, and it needs no knowledge of the schema.
     */
    suspend fun catalogueBytes(): Long = withContext(Dispatchers.IO) {
        context.databaseList().sumOf { name ->
            runCatching { context.getDatabasePath(name).length() }.getOrDefault(0L)
        }
    }

    companion object {
        val AutoplayNextKey = booleanPreferencesKey("ui_autoplay_next")
        val DefaultAudioKey = stringPreferencesKey("ui_default_audio")
        val PreferredAudioLanguagesKey = stringPreferencesKey("ui_preferred_audio_languages")
        val LastSyncEpochKey = longPreferencesKey("ui_last_sync_epoch")
        val ChangelogSeenKey = stringPreferencesKey("ui_changelog_seen_version")
        val AutoFullscreenKey = booleanPreferencesKey("ui_auto_fullscreen")
        val DownloadQualityKey = stringPreferencesKey("ui_download_quality")
        val WifiOnlyDownloadsKey = booleanPreferencesKey("ui_wifi_only_downloads")
        val DownloadFolderUriKey = stringPreferencesKey("ui_download_folder_uri")
        val DownloadFolderNameKey = stringPreferencesKey("ui_download_folder_name")
        val RecentSearchesKey = stringPreferencesKey("ui_recent_searches")
        const val RecentSearchLimit = 10
        const val SearchLimit = 80
    }
}

/** Default quality for downloads: HD (720p, or the closest below it) or the highest on offer. */
enum class DownloadQuality(val targetHeight: Int) {
    HD(720),
    HIGHEST(Int.MAX_VALUE),
}
