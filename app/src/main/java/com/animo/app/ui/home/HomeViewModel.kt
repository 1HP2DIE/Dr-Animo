package com.animo.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
    /** Series rows plus their resume point, so the rail can draw progress without a lookup per card. */
    val continueWatching: List<ContinueWatchingItem> = emptyList(),
    val sync: SyncProgress = SyncProgress(done = 0, total = 0, state = SyncState.IDLE),
    val isRefreshing: Boolean = false,
) {
    /** Banner shows for the two "work in flight" states; IDLE/ERROR are silent here. */
    val showSyncBanner: Boolean
        get() = sync.state == SyncState.RUNNING || sync.state == SyncState.THROTTLED

    val isEmpty: Boolean
        get() = recent.isEmpty() && hindi.isEmpty() && topRated.isEmpty() && continueWatching.isEmpty()
}

fun homeViewModelFactory(
    repository: AnimeRepository,
    syncMode: suspend (String) -> SyncMode = ::defaultSyncMode,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { HomeViewModel(repository, syncMode) }
}

/** Intermediate holder: `combine` takes at most five flows, so the four lists fold first. */
private data class Shelves(
    val recent: List<Anime>,
    val hindi: List<Anime>,
    val topRated: List<Anime>,
    val continueWatching: List<ContinueWatchingItem>,
)

class HomeViewModel(
    private val repository: AnimeRepository,
    /** Resolves the provider's [SyncMode]; `OFF` refuses even an explicit pull-to-refresh. */
    private val syncMode: suspend (String) -> SyncMode = { SyncMode.AUTO },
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
        repository.observeContinueWatchingItems(20),
    ) { recent, hindi, topRated, continueWatching ->
        Shelves(recent, hindi, topRated, continueWatching)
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
}
