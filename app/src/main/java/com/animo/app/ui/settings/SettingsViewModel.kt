package com.animo.app.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.data.sync.SYNC_OFF_MESSAGE
import com.animo.app.data.sync.defaultSyncMode
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SyncMode
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.HindiCatalog
import com.animo.app.net.SafeError
import com.animo.app.ui.changelog.Changelog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val catalogueSize: Int = 0,
    val catalogueBytes: Long = 0L,
    val lastSyncEpoch: Long? = null,
    val autoplayNext: Boolean = true,
    val autoFullscreen: Boolean = false,
    val downloadQuality: DownloadQuality = DownloadQuality.HD,
    /** True = downloads wait for Wi-Fi instead of spending mobile data. */
    val wifiOnlyDownloads: Boolean = false,
    /** Picked tree URI for downloads; `null` = shared Downloads folder. */
    val downloadFolderUri: String? = null,
    /** Display name of [downloadFolderUri]; empty when the default is used. */
    val downloadFolderName: String = "",
    val defaultAudio: AudioTrack = AudioTrack.SUB,
    /** Ordered language preference; empty = unset (legacy default pick). */
    val preferredAudioLanguages: List<String> = emptyList(),
    val sync: SyncProgress = SyncProgress(done = 0, total = 0, state = SyncState.IDLE),
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
    /** Highest app version whose release notes were opened; `null` = never opened. */
    val changelogSeenVersion: String? = null,
    /** False in builds/previews without a registered [HindiCatalog] — the block is then hidden. */
    val hindiAvailable: Boolean = false,
    val hindiCount: Int = 0,
    val hindiSyncing: Boolean = false,
    val hindiDone: Int = 0,
    val hindiTotal: Int = 0,
    /** Titles written by the last finished Hindi sync; `null` until one succeeds. */
    val hindiResultCount: Int? = null,
    /** Failure text from the last Hindi sync; `null` = clean. */
    val hindiMessage: String? = null,
    /** False when no MovieLink catalogue is wired into this build — the block is then hidden. */
    val movieLinkAvailable: Boolean = false,
    val movieLinkCount: Int = 0,
    val movieLinkSyncing: Boolean = false,
    val movieLinkDone: Int = 0,
    val movieLinkTotal: Int = 0,
    /** Failure text from the last MovieLink sync; `null` = clean. */
    val movieLinkMessage: String? = null,
) {
    val progressFraction: Float
        get() = if (sync.total > 0) {
            (sync.done.toFloat() / sync.total.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val hindiProgressFraction: Float
        get() = if (hindiTotal > 0) {
            (hindiDone.toFloat() / hindiTotal.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val movieLinkProgressFraction: Float
        get() = if (movieLinkTotal > 0) {
            (movieLinkDone.toFloat() / movieLinkTotal.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

/**
 * What Settings needs from the MovieLink catalogue: a third source that writes into the same `anime`
 * table, so the card only asks for a force-sync and the row count.
 *
 * Declared as a UI-facing port (like [HindiCatalog]) rather than taking the syncer type, so this
 * package compiles against the contract and previews/tests can hand in a fake.
 */
interface MovieLinkCatalog {
    suspend fun sync(
        force: Boolean,
        onProgress: suspend (done: Int, total: Int) -> Unit,
    ): Result<Int>

    suspend fun count(): Int
}

fun settingsViewModelFactory(
    repository: AnimeRepository,
    context: Context,
    hindiCatalog: HindiCatalog? = null,
    movieLinkCatalog: MovieLinkCatalog? = null,
    syncMode: suspend (String) -> SyncMode = ::defaultSyncMode,
): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        SettingsViewModel(
            repository = repository,
            preferences = SettingsPreferences(context.applicationContext),
            hindiCatalog = hindiCatalog,
            movieLinkCatalog = movieLinkCatalog,
            syncMode = syncMode,
        )
    }
}

/**
 * Settings owns no navigation: it reads repository stats + persisted preferences and writes the
 * playback defaults back. Theme lives in `ThemePreference` so the drawer and this screen stay in
 * sync.
 *
 * Hindi is a second, independent catalogue with its own providers and rate budget, so it gets its
 * own count/sync state instead of being folded into the main sync rows. A `null` [hindiCatalog]
 * means "this build has no Hindi source" — every Hindi field stays at its default and the screen
 * hides the block.
 *
 * MovieLink is a third catalogue in the same table. It rides its own [MovieLinkStats] for the same
 * reason Hindi does: one sync in flight must never disable another source's button.
 */
class SettingsViewModel(
    private val repository: AnimeRepository,
    private val preferences: SettingsPreferences,
    private val hindiCatalog: HindiCatalog? = null,
    private val movieLinkCatalog: MovieLinkCatalog? = null,
    /** Resolves the provider's [SyncMode]; `OFF` refuses the manual buttons on this screen. */
    private val syncMode: suspend (String) -> SyncMode = { SyncMode.AUTO },
) : ViewModel() {

    private val catalogueSize = MutableStateFlow(0)
    private val catalogueBytes = MutableStateFlow(0L)
    private val isSyncing = MutableStateFlow(false)
    private val syncMessage = MutableStateFlow<String?>(null)

    /** Everything the Hindi block needs, kept in one flow so the state combine stays at five inputs. */
    private data class HindiStats(
        val count: Int = 0,
        val syncing: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val resultCount: Int? = null,
        val message: String? = null,
    )

    private val hindi = MutableStateFlow(HindiStats())

    /** Everything the MovieLink block needs; same shape as [HindiStats] so the rows can look alike. */
    private data class MovieLinkStats(
        val count: Int = 0,
        val syncing: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val message: String? = null,
    )

    private val movieLink = MutableStateFlow(MovieLinkStats())

    /**
     * Both extra catalogues as one input, so the state combine stays at five flows. They are only
     * paired for that reason: their `syncing` flags stay independent of each other.
     */
    private val extraCatalogues = combine(hindi, movieLink) { hindiStats, movieLinkStats ->
        hindiStats to movieLinkStats
    }

    private data class Prefs(
        val autoplayNext: Boolean,
        val defaultAudio: AudioTrack,
        val preferredAudioLanguages: List<String>,
        val lastSyncEpoch: Long?,
        val changelogSeen: String?,
    )

    private val playback = combine(
        preferences.autoplayNext,
        preferences.defaultAudio,
        preferences.preferredAudioLanguages,
        preferences.lastSyncEpoch,
        preferences.changelogSeenVersion,
    ) { autoplay, audio, languages, lastSync, seen ->
        Prefs(autoplay, audio, languages, lastSync, seen)
    }

    private data class ViewPrefs(
        val autoFullscreen: Boolean,
        val downloadQuality: DownloadQuality,
        val wifiOnlyDownloads: Boolean,
        val downloadFolderUri: String?,
        val downloadFolderName: String,
    )

    private val viewing = combine(
        preferences.autoFullscreen,
        preferences.downloadQuality,
        preferences.wifiOnlyDownloads,
        preferences.downloadFolderUri,
        preferences.downloadFolderName,
    ) { full, quality, wifiOnly, folderUri, folderName ->
        ViewPrefs(full, quality, wifiOnly, folderUri, folderName)
    }

    private val catalogue = combine(catalogueSize, catalogueBytes) { size, bytes -> size to bytes }

    private val playbackAndCatalogue = combine(playback, catalogue, viewing) { prefs, stats, view ->
        Triple(prefs, stats, view)
    }

    val state: StateFlow<SettingsUiState> = combine(
        playbackAndCatalogue,
        repository.sync,
        isSyncing,
        syncMessage,
        extraCatalogues,
    ) { core, sync, syncing, message, catalogues ->
        val (playbackPrefs, catalogueStats, viewPrefs) = core
        val (hindiStats, movieLinkStats) = catalogues
        SettingsUiState(
            catalogueSize = catalogueStats.first,
            catalogueBytes = catalogueStats.second,
            lastSyncEpoch = playbackPrefs.lastSyncEpoch,
            autoplayNext = playbackPrefs.autoplayNext,
            autoFullscreen = viewPrefs.autoFullscreen,
            downloadQuality = viewPrefs.downloadQuality,
            wifiOnlyDownloads = viewPrefs.wifiOnlyDownloads,
            downloadFolderUri = viewPrefs.downloadFolderUri,
            downloadFolderName = viewPrefs.downloadFolderName,
            defaultAudio = playbackPrefs.defaultAudio,
            preferredAudioLanguages = playbackPrefs.preferredAudioLanguages,
            changelogSeenVersion = playbackPrefs.changelogSeen,
            sync = sync,
            isSyncing = syncing,
            syncMessage = message,
            hindiAvailable = hindiCatalog != null,
            hindiCount = hindiStats.count,
            hindiSyncing = hindiStats.syncing,
            hindiDone = hindiStats.done,
            hindiTotal = hindiStats.total,
            hindiResultCount = hindiStats.resultCount,
            hindiMessage = hindiStats.message,
            movieLinkAvailable = movieLinkCatalog != null,
            movieLinkCount = movieLinkStats.count,
            movieLinkSyncing = movieLinkStats.syncing,
            movieLinkDone = movieLinkStats.done,
            movieLinkTotal = movieLinkStats.total,
            movieLinkMessage = movieLinkStats.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(
            hindiAvailable = hindiCatalog != null,
            movieLinkAvailable = movieLinkCatalog != null,
        ),
    )

    init {
        viewModelScope.launch {
            refreshCatalogueStats()
            refreshHindiCount()
            refreshMovieLinkCount()
            observeSyncCompletion()
        }
    }

    /**
     * Persists "Last sync" from [AnimeRepository.sync] transitions instead of from the button below
     * it: a catalogue refresh can be started from Home or by the WorkManager job, and this screen
     * still has to show when it last finished.
     *
     * Only RUNNING/THROTTLED -> IDLE is a finished sync. The repository flow starts at IDLE, so a
     * straight IDLE -> IDLE collect means nothing ran; RUNNING -> ERROR means the job died and the
     * previous timestamp stays; and the syncer emits IDLE only after rows were upserted.
     */
    private suspend fun observeSyncCompletion() {
        var wasSyncing = false
        repository.sync.collect { progress ->
            val syncing = progress.state == SyncState.RUNNING || progress.state == SyncState.THROTTLED
            if (wasSyncing && !syncing) {
                refreshCatalogueStats()
                if (progress.state == SyncState.IDLE) recordSyncFinished()
            }
            wasSyncing = syncing
        }
    }

    fun syncNow() {
        if (isSyncing.value) return
        viewModelScope.launch {
            isSyncing.value = true
            syncMessage.value = null
            val skipped = try {
                if (readMode(Providers.ORIGINAL) == SyncMode.OFF) {
                    syncMessage.value = SYNC_OFF_MESSAGE
                    true
                } else {
                    // A manual sync is the same cheap delta walk as the worker: it stops as soon as
                    // the catalogue tail is unchanged. Nothing in the UI needs a 95-page walk any more.
                    val result = repository.refreshCatalog(force = false)
                    val failure = result.exceptionOrNull()
                    if (failure != null) {
                        syncMessage.value = SafeError.message(failure)
                    } else {
                        // The result here is authoritative for this run, so it does not depend on
                        // the StateFlow collector above seeing both transitions under conflation.
                        recordSyncFinished()
                    }
                    false
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                syncMessage.value = SafeError.message(error)
                false
            } finally {
                isSyncing.value = false
            }
            if (!skipped) refreshCatalogueStats()
        }
    }

    /**
     * Hindi sync. Runs on its own flag so a main-catalogue sync in flight never disables this button
     * and vice versa; the provider rate budget is the only shared resource.
     */
    fun syncHindiNow() {
        val catalog = hindiCatalog ?: return
        if (hindi.value.syncing) return
        viewModelScope.launch {
            if (readMode(Providers.HINDI) == SyncMode.OFF) {
                hindi.value = hindi.value.copy(message = SYNC_OFF_MESSAGE)
                return@launch
            }
            hindi.value = hindi.value.copy(
                syncing = true,
                done = 0,
                total = 0,
                resultCount = null,
                message = null,
            )
            val result = try {
                catalog.sync(force = true) { done, total ->
                    hindi.value = hindi.value.copy(done = done, total = total)
                }
            } catch (cancellation: CancellationException) {
                hindi.value = hindi.value.copy(syncing = false)
                throw cancellation
            } catch (error: Throwable) {
                Result.failure(error)
            }
            val failure = result.exceptionOrNull()
            val written = result.getOrNull() ?: 0
            val count = runCatching { catalog.catalogCount() }.getOrDefault(hindi.value.count)
            hindi.value = if (failure != null) {
                hindi.value.copy(
                    syncing = false,
                    count = count,
                    message = SafeError.message(failure),
                )
            } else {
                hindi.value.copy(
                    syncing = false,
                    count = count,
                    resultCount = written,
                    message = null,
                )
            }
            // Hindi rows are ordinary catalogue rows, so the main "Total titles" moved too.
            if (failure == null) {
                refreshCatalogueStats()
                // Hindi has its own providers and never touches `repository.sync`, so it dates the
                // row itself. A zero-row success means both providers were already in Room.
                recordSyncFinished()
            }
        }
    }

    /**
     * MovieLink sync. Same contract as Hindi: its own `syncing` flag, its own progress, and its own
     * failure line. MovieLink writes into the shared `anime` table, so a success re-reads both the
     * count under its own row and the card's "Total titles".
     */
    fun syncMovieLinkNow() {
        val catalog = movieLinkCatalog ?: return
        if (movieLink.value.syncing) return
        viewModelScope.launch {
            if (readMode(Providers.MOVIE_LINK) == SyncMode.OFF) {
                movieLink.value = movieLink.value.copy(message = SYNC_OFF_MESSAGE)
                return@launch
            }
            movieLink.value = movieLink.value.copy(
                syncing = true,
                done = 0,
                total = 0,
                message = null,
            )
            val result = try {
                catalog.sync(force = true) { done, total ->
                    movieLink.value = movieLink.value.copy(done = done, total = total)
                }
            } catch (cancellation: CancellationException) {
                movieLink.value = movieLink.value.copy(syncing = false)
                throw cancellation
            } catch (error: Throwable) {
                Result.failure(error)
            }
            val count = runCatching { catalog.count() }.getOrDefault(movieLink.value.count)
            val failure = result.exceptionOrNull()
            movieLink.value = movieLink.value.copy(
                syncing = false,
                count = count,
                message = failure?.let { SafeError.message(it) },
            )
            if (failure == null) {
                refreshCatalogueStats()
                recordSyncFinished()
            }
        }
    }

    /** Reads the sync mode through the injected gate; a failing read falls back to MANUAL (tap ok). */
    private suspend fun readMode(providerId: String): SyncMode =
        try {
            syncMode(providerId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Throwable) {
            SyncMode.MANUAL
        }

    fun setAutoFullscreen(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoFullscreen(enabled) }
    }

    fun setDownloadQuality(quality: DownloadQuality) {
        viewModelScope.launch { preferences.setDownloadQuality(quality) }
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        viewModelScope.launch { preferences.setWifiOnlyDownloads(enabled) }
    }

    fun setDownloadFolder(uri: String, name: String) {
        viewModelScope.launch { preferences.setDownloadFolder(uri, name) }
    }

    fun clearDownloadFolder() {
        viewModelScope.launch { preferences.clearDownloadFolder() }
    }

    fun setAutoplayNext(enabled: Boolean) {
        viewModelScope.launch { preferences.setAutoplayNext(enabled) }
    }

    fun setDefaultAudio(audio: AudioTrack) {
        viewModelScope.launch { preferences.setDefaultAudio(audio) }
    }

    fun setPreferredAudioLanguages(codes: List<String>) {
        viewModelScope.launch { preferences.setPreferredAudioLanguages(codes) }
    }

    /** Clears the "New" tag on the About row once the release notes have actually been opened. */
    fun markChangelogSeen() {
        val marker = Changelog.seenMarker
        viewModelScope.launch { preferences.markChangelogSeen(marker) }
    }

    private suspend fun refreshCatalogueStats() {
        catalogueSize.value = runCatching { repository.catalogSize() }.getOrDefault(catalogueSize.value)
        catalogueBytes.value = runCatching { preferences.catalogueBytes() }.getOrDefault(catalogueBytes.value)
    }

    /**
     * Single write point for "Last sync", so every completed sync path dates the row the same way.
     * A DataStore failure must not kill the collector that watches the next sync, hence `runCatching`.
     */
    private suspend fun recordSyncFinished() {
        runCatching { preferences.recordSync(System.currentTimeMillis()) }
    }

    private suspend fun refreshHindiCount() {
        val catalog = hindiCatalog ?: return
        val count = runCatching { catalog.catalogCount() }.getOrNull() ?: return
        hindi.value = hindi.value.copy(count = count)
    }

    private suspend fun refreshMovieLinkCount() {
        val catalog = movieLinkCatalog ?: return
        val count = runCatching { catalog.count() }.getOrNull() ?: return
        movieLink.value = movieLink.value.copy(count = count)
    }
}
