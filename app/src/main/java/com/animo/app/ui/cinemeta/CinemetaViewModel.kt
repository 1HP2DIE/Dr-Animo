package com.animo.app.ui.cinemeta

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.data.local.FilterSql
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SortOrder
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.ui.UiState
import com.animo.app.ui.contentOrNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** One limit/offset slice of the Cinemeta window. */
internal data class CinemetaSlice(
    val limit: Int,
    val offset: Int,
)

/** One page window over the Cinemeta catalogue. [hasMore] is true when the probe row came back. */
data class CinemetaPage(
    val items: List<Anime>,
    val hasMore: Boolean,
)

/**
 * Paging rules for the Cinemeta browse page.
 *
 * Kept free of Android so the window arithmetic can be asserted in plain JVM tests. Same model as
 * Browse: the query always reads from offset 0 with a growing limit, so a catalogue update can
 * never strand a stale page, and the window is split into [FilterSql.MAX_LIMIT] chunks because one
 * statement is capped there.
 */
internal object CinemetaPaging {

    const val PAGE_SIZE = 60
    const val MAX_PAGES = 40

    /** Slices for [pages] pages: visible rows plus one probe row to detect a next page. */
    fun slicesFor(pages: Int): List<CinemetaSlice> {
        val safePages = pages.coerceIn(1, MAX_PAGES)
        val visible = safePages * PAGE_SIZE
        val wanted = visible + 1
        return (0 until wanted step FilterSql.MAX_LIMIT).map { offset ->
            CinemetaSlice(
                limit = minOf(FilterSql.MAX_LIMIT, wanted - offset),
                offset = offset,
            )
        }
    }

    /** Trims the probe row; [rows] are the concatenated slices in order. */
    fun pageOf(rows: List<Anime>, pages: Int): CinemetaPage {
        val visible = pages.coerceIn(1, MAX_PAGES) * PAGE_SIZE
        return CinemetaPage(
            items = rows.take(visible),
            hasMore = rows.size > visible,
        )
    }

    /** The next page is only requested while the probe said there is more and under the cap. */
    fun canLoadMore(hasMore: Boolean, pages: Int, loadInFlight: Boolean): Boolean =
        hasMore && pages < MAX_PAGES && !loadInFlight
}

/**
 * Filters for the Cinemeta browse page: only Cinemeta rows, optional kind, newest first.
 *
 * Reuses the generic [AnimeRepository.search] statement — it already binds `providerId`,
 * `contentKind` and sorts `updatedAtEpoch DESC, id DESC` for [SortOrder.RECENT].
 */
internal fun cinemetaFilters(kind: ContentKind?): Filters = Filters(
    providers = setOf(Providers.CINEMETA),
    kinds = kind?.let { setOf(it) }.orEmpty(),
    sort = SortOrder.RECENT,
)

fun cinemetaViewModelFactory(repository: AnimeRepository): ViewModelProvider.Factory = viewModelFactory {
    initializer { CinemetaViewModel(repository) }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CinemetaViewModel(
    private val repository: AnimeRepository,
) : ViewModel() {

    private data class Request(
        val kind: ContentKind?,
        val pages: Int,
        val retry: Int,
    )

    private val _kind = MutableStateFlow<ContentKind?>(null)
    val selectedKind: StateFlow<ContentKind?> = _kind.asStateFlow()

    private val pages = MutableStateFlow(1)
    private val retryToken = MutableStateFlow(0)
    private var loadInFlight = false

    private val requestStream: Flow<Request> = combine(
        _kind,
        pages,
        retryToken,
    ) { kind, pageCount, retry ->
        Request(kind, pageCount, retry)
    }.distinctUntilChanged()

    private val pageStream: Flow<UiState<CinemetaPage>> = requestStream
        .flatMapLatest { request ->
            val slices = CinemetaPaging.slicesFor(request.pages)
            val filters = cinemetaFilters(request.kind)
            val chunks = slices.map { slice ->
                repository.search(
                    query = "",
                    filters = filters,
                    limit = slice.limit,
                    offset = slice.offset,
                )
            }
            val rowsFlow: Flow<List<Anime>> = if (chunks.size == 1) {
                chunks[0]
            } else {
                combine(chunks) { parts -> parts.flatMap { it } }
            }
            rowsFlow.map { rows ->
                loadInFlight = false
                val page = CinemetaPaging.pageOf(rows, request.pages)
                if (page.items.isEmpty()) UiState.Empty else UiState.Content(page)
            }.catch { cause ->
                loadInFlight = false
                emit(
                    UiState.Error(
                        message = cause.message ?: cause::class.simpleName ?: "unknown",
                        cause = cause,
                    ),
                )
            }
        }

    private val pageState: StateFlow<UiState<CinemetaPage>> = pageStream.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UiState.Loading,
    )

    val results: StateFlow<UiState<List<Anime>>> = pageState
        .map { state ->
            when (state) {
                UiState.Loading -> UiState.Loading
                UiState.Empty -> UiState.Empty
                is UiState.Error -> state
                is UiState.Content -> UiState.Content(state.data.items)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState.Loading)

    val hasMore: StateFlow<Boolean> = pageState
        .map { state -> state.contentOrNull?.hasMore == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun setKind(kind: ContentKind?) {
        if (kind == _kind.value) return
        resetPaging()
        _kind.value = kind
    }

    fun loadMore() {
        val page = pageState.value.contentOrNull ?: return
        if (!CinemetaPaging.canLoadMore(page.hasMore, pages.value, loadInFlight)) return
        loadInFlight = true
        pages.value += 1
    }

    fun retry() {
        resetPaging()
        retryToken.value += 1
    }

    private fun resetPaging() {
        loadInFlight = false
        pages.value = 1
    }
}
