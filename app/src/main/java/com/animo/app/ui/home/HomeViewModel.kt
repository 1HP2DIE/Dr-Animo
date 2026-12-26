package com.animo.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.data.sync.ProviderSync
import com.animo.app.data.sync.SYNC_OFF_MESSAGE
import com.animo.app.data.sync.defaultSyncMode
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SyncMode
import com.animo.app.domain.model.SyncProgress
import com.animo.app.domain.model.SyncState
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.ContinueWatchingItem
import com.animo.app.net.SafeError
import com.animo.app.ui.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Home is a set of independent shelves, not one list. The split matters: Hindi rows are stamped
 * with their sync clock, which is always newer than any original `updatedAt`, so a single
 * "recent" stream degenerated into 60 Pokémon seasons and hid the whole English catalogue.
 */
data class HomeUiModel(
    val recent: List<Anime> = emptyList(),
    val hindi: List<Anime> = emptyList(),
    val topRated: List<Anime> = emptyList(),
    /** Cinemeta movie/TV rows, best-rated first. */
    val movies: List<Anime> = emptyList(),
    /** Series rows plus their resume point, so the rail can draw progress without a lookup per card. */
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val sync: SyncProgress = SyncProgress(done = 0, total = 0, state = SyncState.IDLE),
    val isRefreshing: Boolean = false,
) {
    /** Banner shows for the two "work in flight" states; IDLE/ERROR are silent here. */
    val showSyncBanner: Boolean
        get() = sync.state == SyncState.RUNNING || sync.state == SyncState.THROTTLED

    val isEmpty: Boolean
        get() = recent.isEmpty() && hindi.isEmpty() && topRated.isEmpty() &&
            movies.isEmpty() && continueWatching.isEmpty()
}

fun homeViewModelFactory(
    repository: AnimeRepository,
    syncMode: suspend (String) -> SyncMode = ::defaultSyncMode,
    providerSync: ProviderSync? = null,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { HomeViewModel(repository, syncMode, providerSync) }
}

/** Intermediate holder: `combine` takes at most five flows, so the four lists fold first. */
private data class Shelves(
    val recent: List<Anime>,
    val hindi: List<Anime>,
    val topRated: List<Anime>,
    val movies: List<Anime>,
    val continueWatching: List<ContinueWatchingItem>,
)

class HomeViewModel(
    private val repository: AnimeRepository,
    /** Resolves the provider's [SyncMode]; `OFF` refuses even an explicit pull-to-refresh. */
    private val syncMode: suspend (String) -> SyncMode = { SyncMode.AUTO },
    /**
     * Multi-catalogue sync facade. When present a pull-to-refresh (or the empty-state Sync now)
     * walks every catalogue the viewer has not switched off — anime, Hindi and movies — instead of
     * refreshing only the original catalogue. `null` in tests/previews keeps the single-catalogue
     * path.
     */
    private val providerSync: ProviderSync? = null,
) : ViewModel() {

    private val refreshing = MutableStateFlow(false)

    /**
     * Technical causes only — the screen owns the user-facing copy. A channel rather than a
     * `SharedFlow(extraBufferCapacity=…)` so a failure raised while Home is not collecting is
     * delivered on the next collection instead of silently dropped.
     */
    private val _syncFailures = Channel<String>(Channel.BUFFERED)
    val syncFailures: Flow<String> = _syncFailures.receiveAsFlow()

    private val shelves: Flow<Shelves> = combine(
        repository.observeRecentOriginal(24),
        repository.observeRecentHindi(20),
        repository.observeTopRated(20),
        repository.observeRecentCinemeta(20),
        repository.observeContinueWatchingItems(20),
    ) { recent, hindi, topRated, movies, continueWatching ->
        Shelves(recent, hindi, topRated, movies, continueWatching)
    }

    private val stream: Flow<UiState<HomeUiModel>> = combine(
        shelves,
        repository.sync,
        refreshing,
    ) { current, sync, isRefreshing ->
        val model = HomeUiModel(
            recent = current.recent,
            hindi = current.hindi,
            topRated = current.topRated,
            movies = current.movies,
            continueWatching = current.continueWatching,
            sync = sync,
            isRefreshing = isRefreshing,
        )
        // Keep Content while a sync is running: the banner is meaningful with an empty list.
        if (model.isEmpty && !model.showSyncBanner && !isRefreshing) {
            UiState.Empty
        } else {
            UiState.Content(model)
        }
    }

    val state: StateFlow<UiState<HomeUiModel>> = stream.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UiState.Loading,
    )

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            val sync = providerSync
            if (sync != null) {
                refreshAll(sync)
                return@launch
            }
            val mode = try {
                syncMode(Providers.ORIGINAL)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                SyncMode.MANUAL
            }
            if (mode == SyncMode.OFF) {
                _syncFailures.trySend(SYNC_OFF_MESSAGE)
                return@launch
            }
            refreshing.value = true
            try {
                // Pull-to-refresh is a delta walk, not a re-download of 95 pages.
                val result = repository.refreshCatalog(force = false)
                result.exceptionOrNull()?.let { error ->
                    _syncFailures.trySend(SafeError.message(error))
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                _syncFailures.trySend(SafeError.message(error))
            } finally {
                refreshing.value = false
            }
        }
    }

    /**
     * One pull refreshes every catalogue the viewer left enabled (Auto or Manual; Off is refused).
     *
     * Providers run sequentially so their own pacing/rate limits are respected; one provider failing
     * does not stop the next, and the first failure message is surfaced once the pass finishes so a
     * partial refresh still lands its data.
     */
    private suspend fun refreshAll(sync: ProviderSync) {
        val ids = try {
            sync.manualProviderIds()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            _syncFailures.trySend(SafeError.message(error))
            return
        }
        if (ids.isEmpty()) {
            _syncFailures.trySend(SYNC_OFF_MESSAGE)
            return
        }
        refreshing.value = true
        var failure: Throwable? = null
        try {
            for (providerId in ids) {
                val result = try {
                    sync.sync(providerId, force = false) { _, _ -> }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Throwable) {
                    Result.failure(error)
                }
                result.exceptionOrNull()?.let { error ->
                    if (failure == null) failure = error
                }
            }
        } finally {
            refreshing.value = false
        }
        failure?.let { _syncFailures.trySend(SafeError.message(it)) }
    }
}
