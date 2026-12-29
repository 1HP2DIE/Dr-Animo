package com.animo.app.ui.youtube

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.player.YoutubePlaybackBridge
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubeClient
import com.animo.app.youtube.YoutubeException
import com.animo.app.youtube.YoutubeIgnored
import com.animo.app.youtube.YoutubeLovedItem
import com.animo.app.youtube.YoutubePlayback
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeQuality
import com.animo.app.youtube.YoutubeStreamInfo
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress
import com.animo.app.youtube.formatYoutubeDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The hub's bottom bar, in display order. */
enum class YoutubeTab { HOME, VIDEOS, MUSIC, SUBS, LOVE }

/** What the hub is showing: its home, or one of the sub-pages opened from the top bar. */
enum class YoutubeHubPage { HOME, SEARCH, CHANNELS, HISTORY, WATCH_LATER }

data class YoutubeUiState(
    val tab: YoutubeTab = YoutubeTab.HOME,
    val page: YoutubeHubPage = YoutubeHubPage.HOME,
    val category: YoutubeCategory = YoutubeCategory.GAMING,
    val mood: YoutubeMood = YoutubeMood.QUICK_PICKS,
    val videoShelves: Map<YoutubeCategory, YoutubeShelf> = emptyMap(),
    val musicShelves: Map<YoutubeMood, YoutubeShelf> = emptyMap(),
    /** Latest uploads of the subscribed channels. */
    val subsShelf: YoutubeShelf = YoutubeShelf(),
    val loved: List<YoutubeLovedItem> = emptyList(),
    /** Saved videos, newest first. */
    val watchLater: List<YoutubeVideo> = emptyList(),
    /** Ids hidden by "Not interested": filtered from feeds, results and suggestions. */
    val ignored: Set<String> = emptySet(),
    val query: String = "",
    val searching: Boolean = false,
    val searched: Boolean = false,
    val results: List<YoutubeVideo> = emptyList(),
    val channelHits: List<YoutubeChannel> = emptyList(),
    val error: String? = null,
    val channels: List<YoutubeChannel> = emptyList(),
    val addInput: String = "",
    val adding: Boolean = false,
    val addMessage: String? = null,
    val addError: String? = null,
    val history: List<YoutubeWatchProgress> = emptyList(),
    /** Past submitted queries, newest first; shown as "Recent searches" on a blank search box. */
    val recentSearches: List<String> = emptyList(),
    /** Local completions for the text in the search box while the viewer is still typing. */
    val suggestions: List<String> = emptyList(),
    /** True once the query was submitted (keyboard search / suggestion tap), false while typing. */
    val queryCommitted: Boolean = false,
) {
    /** The Home tab's mixed feed. */
    val homeShelf: YoutubeShelf
        get() = videoShelves[YoutubeCategory.ALL] ?: YoutubeShelf()

    val videoShelf: YoutubeShelf
        get() = videoShelves[category] ?: YoutubeShelf()

    val musicShelf: YoutubeShelf
        get() = musicShelves[mood] ?: YoutubeShelf()

    /** Started-but-unfinished entries, newest first, for the Continue Watching rail. */
    val continueWatching: List<YoutubeWatchProgress>
        get() = history.filter { it.resumable }.take(12)
}

/**
 * YouTube hub state: the chip shelves of the videos / music home, search per tab, the
 * subscribed-channel list and the add-channel flow (direct link/@handle resolution first, channel search as fallback).
 */
class YoutubeViewModel(
    private val client: YoutubeClient,
    private val prefs: YoutubePreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(YoutubeUiState())
    val state: StateFlow<YoutubeUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var searchSeq = 0
    private val shelfJobs = mutableMapOf<Any, Job>()

    init {
        viewModelScope.launch {
            combine(
                prefs.channels,
                prefs.watchHistory,
                prefs.recentSearches,
            ) { channels, history, searches -> Triple(channels, history, searches) }
                .collect { (channels, history, searches) ->
                    val channelIdsChanged = channels.map { it.id } != _state.value.channels.map { it.id }
                    _state.update { it.copy(channels = channels, history = history, recentSearches = searches) }
                    val all = _state.value.videoShelves[YoutubeCategory.ALL]
                    if (all == null) {
                        loadCategory(YoutubeCategory.ALL)
                    } else if (channelIdsChanged) {
                        loadCategory(YoutubeCategory.ALL, force = true)
                    }
                    if (channelIdsChanged) reloadSubs()
                }
        }
        viewModelScope.launch {
            prefs.loved.collect { loved -> _state.update { it.copy(loved = loved) } }
        }
        viewModelScope.launch {
            prefs.watchLater.collect { list -> _state.update { it.copy(watchLater = list) } }
        }
        viewModelScope.launch {
            prefs.ignoredIds.collect { ignored ->
                _state.update { current ->
                    current.copy(ignored = ignored).withoutIgnored(ignored).refreshedSuggestions()
                }
            }
        }
    }

    /** A bottom bar tap: also leaves whatever sub-page is open. */
    fun onTabChange(tab: YoutubeTab) {
        val current = _state.value
        if (current.tab == tab && current.page == YoutubeHubPage.HOME) return
        resetSearch()
        _state.update {
            it.copy(
                tab = tab,
                page = YoutubeHubPage.HOME,
                channelHits = emptyList(),
                addMessage = null,
                addError = null,
            )
        }
        loadCurrent()
    }

    fun openSearch() = openPage(YoutubeHubPage.SEARCH)

    fun openChannels() = openPage(YoutubeHubPage.CHANNELS)

    /** Opens the full-screen History page; the hub's own top bar and tabs step aside. */
    fun openHistory() = openPage(YoutubeHubPage.HISTORY)

    /** Opens the full-screen Watch later page. */
    fun openWatchLater() = openPage(YoutubeHubPage.WATCH_LATER)

    /** Back from Search / Channels / History / Watch later to the home of the selected tab. */
    fun closePage() = openPage(YoutubeHubPage.HOME)

    private fun openPage(page: YoutubeHubPage) {
        resetSearch()
        _state.update {
            it.copy(page = page, channelHits = emptyList(), addMessage = null, addError = null)
        }
    }

    private fun resetSearch() {
        searchJob?.cancel()
        searchSeq++
        _state.update {
            it.copy(
                query = "",
                queryCommitted = false,
                suggestions = emptyList(),
                results = emptyList(),
                searched = false,
                searching = false,
                error = null,
            )
        }
    }

    // ---------------------------------------------------------------- home

    fun onCategoryChange(category: YoutubeCategory) {
        _state.update { it.copy(category = category) }
        loadCategory(category)
    }

    fun onMoodChange(mood: YoutubeMood) {
        _state.update { it.copy(mood = mood) }
        loadMood(mood)
    }

    /** Pull-to-refresh and Retry: reloads the chip that is on screen. */
    fun refreshHome() = loadCurrent(force = true)

    private fun loadCurrent(force: Boolean = false) {
        when (_state.value.tab) {
            YoutubeTab.HOME -> loadCategory(YoutubeCategory.ALL, force)
            YoutubeTab.VIDEOS -> loadCategory(_state.value.category, force)
            YoutubeTab.MUSIC -> loadMood(_state.value.mood, force)
            YoutubeTab.SUBS -> loadSubs(force)
            YoutubeTab.LOVE -> Unit
        }
    }

    private fun loadSubs(force: Boolean = false) {
        if (_state.value.channels.isEmpty()) return
        loadShelf(
            key = YoutubeTab.SUBS,
            force = force,
            read = { it.subsShelf },
            write = { state, shelf -> state.copy(subsShelf = shelf) },
            fetch = { buildSubsFeed(_state.value.channels) },
        )
    }

    /** The subscriptions changed: the cached uploads no longer match them. */
    private fun reloadSubs() {
        shelfJobs.remove(YoutubeTab.SUBS)?.cancel()
        _state.update { it.copy(subsShelf = YoutubeShelf()) }
        if (_state.value.tab == YoutubeTab.SUBS) loadSubs()
    }

    private fun loadCategory(category: YoutubeCategory, force: Boolean = false) = loadShelf(
        key = category,
        force = force,
        read = { it.videoShelves[category] ?: YoutubeShelf() },
        write = { state, shelf -> state.copy(videoShelves = state.videoShelves + (category to shelf)) },
        fetch = {
            val query = category.query
            if (query == null) {
                buildHomeFeed(_state.value.channels, _state.value.history)
            } else {
                client.searchVideos(query).distinctBy { it.id }
            }
        },
    )

    private fun loadMood(mood: YoutubeMood, force: Boolean = false) = loadShelf(
        key = mood,
        force = force,
        read = { it.musicShelves[mood] ?: YoutubeShelf() },
        write = { state, shelf -> state.copy(musicShelves = state.musicShelves + (mood to shelf)) },
        fetch = { client.searchMusic(mood.query).distinctBy { it.id } },
    )

    private fun loadShelf(
        key: Any,
        force: Boolean,
        read: (YoutubeUiState) -> YoutubeShelf,
        write: (YoutubeUiState, YoutubeShelf) -> YoutubeUiState,
        fetch: suspend () -> List<YoutubeVideo>,
    ) {
        if (!read(_state.value).needsLoad(force)) return
        shelfJobs[key]?.cancel()
        _state.update { write(it, read(it).startLoading()) }
        shelfJobs[key] = viewModelScope.launch {
            try {
                val videos = YoutubeIgnored.filter(fetch(), _state.value.ignored)
                _state.update { write(it, read(it).succeeded(videos)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.update { write(it, read(it).failed(error.message)) }
            }
        }
    }

    /**
     * The "All" feed: subscribed-channel uploads interleaved with videos related to the most
     * recently watched one. With neither, a mix of a few category searches.
     */
    private suspend fun buildHomeFeed(
        channels: List<YoutubeChannel>,
        history: List<YoutubeWatchProgress>,
    ): List<YoutubeVideo> = coroutineScope {
        var lastError: Exception? = null
        suspend fun attempt(block: suspend () -> List<YoutubeVideo>): List<YoutubeVideo> = try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            lastError = error
            emptyList()
        }

        val uploads = channels.take(8).map { channel ->
            async { attempt { channelUploads(channel) } }
        }
        val seedId = history.firstOrNull()?.video?.id
        val related = async { seedId?.let { attempt { client.relatedVideos(it) } }.orEmpty() }
        val watched = setOfNotNull(seedId)
        val mixed = YoutubeFeedMixer.interleave(
            listOf(YoutubeFeedMixer.interleave(uploads.awaitAll()), related.await()),
            exclude = watched,
        )
        if (mixed.isNotEmpty()) return@coroutineScope mixed

        val searches = FALLBACK_CATEGORIES.mapNotNull { it.query }
            .map { query -> async { attempt { client.searchVideos(query) } } }
            .awaitAll()
        val fallback = YoutubeFeedMixer.interleave(searches, exclude = watched)
        if (fallback.isEmpty()) lastError?.let { throw it }
        fallback
    }

    private suspend fun channelUploads(channel: YoutubeChannel): List<YoutubeVideo> =
        client.channelVideos(channel.id).items.map { video ->
            video.copy(
                channelId = channel.id,
                channelName = video.channelName?.takeIf { it.isNotBlank() } ?: channel.title,
            )
        }

    /**
     * Every subscribed channel's uploads taking turns, so the newest of each lead. Channels are
     * fetched a few at a time; one failing channel does not fail the feed.
     */
    private suspend fun buildSubsFeed(channels: List<YoutubeChannel>): List<YoutubeVideo> =
        coroutineScope {
            var lastError: Exception? = null
            val uploads = channels.chunked(SUBS_PARALLEL_FETCHES).flatMap { chunk ->
                chunk.map { channel ->
                    async {
                        try {
                            channelUploads(channel)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            lastError = error
                            emptyList()
                        }
                    }
                }.awaitAll()
            }
            val feed = YoutubeFeedMixer.interleave(uploads, limit = maxOf(SUBS_FEED_LIMIT, channels.size))
            if (feed.isEmpty()) lastError?.let { throw it }
            feed
        }

    fun toggleLoved(video: YoutubeVideo, music: Boolean) {
        viewModelScope.launch { runCatching { prefs.toggleLoved(video, music) } }
    }

    fun toggleWatchLater(video: YoutubeVideo) {
        viewModelScope.launch { runCatching { prefs.toggleWatchLater(video) } }
    }

    /**
     * Hides [video] from every feed surface at once: the shelves and results are stripped in
     * memory, and the id is stored so future loads skip it too.
     */
    fun ignoreVideo(video: YoutubeVideo) {
        val id = video.id
        if (id.isBlank()) return
        _state.update { current ->
            current.copy(ignored = current.ignored + id)
                .withoutIgnored(setOf(id))
                .refreshedSuggestions()
        }
        viewModelScope.launch { runCatching { prefs.ignoreVideo(id) } }
    }

    /** Re-derives suggestions after the source lists changed while the viewer is still typing. */
    private fun YoutubeUiState.refreshedSuggestions(): YoutubeUiState =
        if (query.isNotBlank() && !queryCommitted) {
            copy(suggestions = suggestFor(query, this))
        } else {
            this
        }

    fun removeHistory(videoId: String) {
        viewModelScope.launch { runCatching { prefs.removeWatch(videoId) } }
    }

    fun clearHistory() {
        viewModelScope.launch { runCatching { prefs.clearWatchHistory() } }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch { runCatching { prefs.removeRecentSearch(query) } }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { runCatching { prefs.clearRecentSearches() } }
    }

    /**
     * Typing fills the suggestion list and triggers the debounced search behind it; the results
     * stay hidden under the suggestions until the query is submitted ([search] / [pickSuggestion]).
     */
    fun onQueryChange(value: String) {
        _state.update { current ->
            current.copy(
                query = value,
                queryCommitted = false,
                suggestions = suggestFor(value, current),
            )
        }
        searchJob?.cancel()
        if (value.isBlank()) {
            searchSeq++
            _state.update {
                it.copy(
                    results = emptyList(),
                    searched = false,
                    searching = false,
                    error = null,
                )
            }
            return
        }
        val tab = _state.value.tab
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            runSearch(tab, value)
        }
    }

    /** Keyboard search action: runs the search and remembers the query in Recent searches. */
    fun search() {
        val current = _state.value
        val query = current.query.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        val tab = current.tab
        _state.update { it.copy(query = query, queryCommitted = true, suggestions = emptyList()) }
        searchJob = viewModelScope.launch {
            runCatching { prefs.addRecentSearch(query) }
            runSearch(tab, query)
        }
    }

    /** Tapping a suggestion row searches it straight away. */
    fun pickSuggestion(text: String) {
        _state.update { it.copy(query = text) }
        search()
    }

    /** Tapping the fill arrow copies the completion into the box without searching yet. */
    fun fillSuggestion(text: String) {
        searchJob?.cancel()
        _state.update { current ->
            current.copy(
                query = text,
                queryCommitted = false,
                suggestions = suggestFor(text, current),
            )
        }
    }

    /** A result was opened from the current query — keep it in Recent searches too. */
    fun rememberQuery() {
        val current = _state.value
        val query = current.query.trim()
        if (query.isEmpty()) return
        viewModelScope.launch { runCatching { prefs.addRecentSearch(query) } }
    }

    /** Local completions: past searches first, then feed / history / channel titles. */
    private fun suggestFor(query: String, state: YoutubeUiState): List<String> {
        if (query.isBlank()) return emptyList()
        // Typing calls this per keystroke on the main thread: scan a bounded slice of each source
        // and dedupe once before the matcher's own two passes.
        val titles = LinkedHashSet<String>()
        fun offer(title: String) {
            if (titles.size >= SUGGESTION_CANDIDATES) return
            val clean = title.trim()
            if (clean.isNotEmpty()) titles.add(clean)
        }
        fun offerVideo(video: YoutubeVideo) {
            if (video.id !in state.ignored) offer(video.title)
        }
        state.videoShelves.values.forEach { shelf ->
            shelf.items.take(SUGGESTIONS_PER_SHELF).forEach { offerVideo(it) }
        }
        state.musicShelves.values.forEach { shelf ->
            shelf.items.take(SUGGESTIONS_PER_SHELF).forEach { offerVideo(it) }
        }
        state.subsShelf.items.take(SUGGESTION_SOURCE_LIMIT).forEach { offerVideo(it) }
        state.history.take(SUGGESTION_SOURCE_LIMIT).forEach { offerVideo(it.video) }
        state.channels.take(SUGGESTION_SOURCE_LIMIT).forEach { offer(it.title) }
        return YoutubeHistoryRules.suggestions(query, state.recentSearches, titles.toList())
    }

    private suspend fun runSearch(tab: YoutubeTab, query: String) {
        val seq = ++searchSeq
        _state.update { it.copy(searching = true, searched = true, error = null) }
        val videos: List<YoutubeVideo>
        try {
            videos = if (tab == YoutubeTab.MUSIC) {
                client.searchMusic(query)
            } else {
                client.searchVideos(query)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (seq != searchSeq) return
            _state.update { current ->
                if (current.tab != tab) return@update current
                current.copy(
                    searching = false,
                    results = emptyList(),
                    error = error.message ?: "Search failed",
                )
            }
            return
        }
        if (seq != searchSeq) return
        _state.update { current ->
            if (current.tab != tab) return@update current
            current.copy(
                searching = false,
                results = YoutubeIgnored.filter(videos, current.ignored),
            )
        }
    }

    fun onAddInputChange(value: String) {
        _state.update { it.copy(addInput = value, addError = null, addMessage = null) }
    }

    /**
     * Adds a channel. A link, `@handle` or `UC…` id resolves directly; anything else is treated as
     * a name and searched — the hits stay on screen with an Add button per row.
     */
    fun addChannel() {
        val input = _state.value.addInput.trim()
        if (input.isEmpty() || _state.value.adding) return
        viewModelScope.launch {
            _state.update {
                it.copy(adding = true, addError = null, addMessage = null, channelHits = emptyList())
            }
            try {
                val direct = client.resolveChannel(input)
                if (direct != null) {
                    prefs.addChannel(direct)
                    _state.update {
                        it.copy(adding = false, addInput = "", addMessage = "Added ${direct.title}")
                    }
                    return@launch
                }
                val hits = client.searchChannels(input)
                _state.update {
                    if (hits.isEmpty()) {
                        it.copy(adding = false, addError = "No channel matched that name")
                    } else {
                        it.copy(
                            adding = false,
                            channelHits = hits,
                            addMessage = "Pick a channel to add",
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(adding = false, addError = e.message ?: "Could not add the channel")
                }
            }
        }
    }

    fun subscribe(channel: YoutubeChannel) {
        viewModelScope.launch {
            runCatching { prefs.addChannel(channel) }
            _state.update {
                it.copy(addMessage = "${channel.title} added", addError = null)
            }
        }
    }

    fun unsubscribe(channel: YoutubeChannel) {
        viewModelScope.launch {
            runCatching { prefs.removeChannel(channel.id) }
            _state.update { it.copy(addError = null) }
        }
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 450L
        private const val SUBS_PARALLEL_FETCHES = 6
        private const val SUBS_FEED_LIMIT = 60
        private const val SUGGESTION_CANDIDATES = 80
        private const val SUGGESTIONS_PER_SHELF = 16
        private const val SUGGESTION_SOURCE_LIMIT = 20
        private val FALLBACK_CATEGORIES = listOf(
            YoutubeCategory.NEWS,
            YoutubeCategory.COMEDY,
            YoutubeCategory.TECHNOLOGY,
            YoutubeCategory.CRICKET,
        )
    }
}

fun youtubeViewModelFactory(
    client: YoutubeClient,
    prefs: YoutubePreferences,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { YoutubeViewModel(client, prefs) }
}

// ---------------------------------------------------------------- channel page

data class YoutubeChannelUiState(
    val channelId: String,
    val channel: YoutubeChannel? = null,
    val videos: List<YoutubeVideo> = emptyList(),
    val nextToken: String? = null,
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val subscribed: Boolean = false,
)

class YoutubeChannelViewModel(
    private val client: YoutubeClient,
    private val prefs: YoutubePreferences,
    private val channelId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(YoutubeChannelUiState(channelId = channelId))
    val state: StateFlow<YoutubeChannelUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            prefs.channels.collect { list ->
                _state.update { it.copy(subscribed = list.any { channel -> channel.id == channelId }) }
            }
        }
        load()
    }

    fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val channel = client.channelInfo(channelId)
                val page = client.channelVideos(channelId)
                _state.update { current ->
                    val name = channel?.title ?: current.channel?.title
                    current.copy(
                        loading = false,
                        channel = channel ?: current.channel,
                        videos = page.items.map { video ->
                            video.copy(channelId = channelId, channelName = name)
                        },
                        nextToken = page.nextToken,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(loading = false, error = e.message ?: "Could not load the channel")
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val token = current.nextToken ?: return
        if (current.loading || current.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            try {
                val page = client.channelVideos(channelId, continuation = token)
                _state.update { state ->
                    val known = state.videos.map { it.id }.toSet()
                    val fresh = page.items
                        .filterNot { it.id in known }
                        .map { it.copy(channelId = channelId, channelName = state.channel?.title) }
                    state.copy(
                        loadingMore = false,
                        videos = state.videos + fresh,
                        nextToken = page.nextToken,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the token: scrolling to the end again retries the same page.
                _state.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun toggleSubscribed() {
        val channel = _state.value.channel ?: YoutubeChannel(id = channelId, title = channelId)
        viewModelScope.launch {
            if (_state.value.subscribed) prefs.removeChannel(channel.id) else prefs.addChannel(channel)
        }
    }
}

fun youtubeChannelViewModelFactory(
    client: YoutubeClient,
    prefs: YoutubePreferences,
    channelId: String,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { YoutubeChannelViewModel(client, prefs, channelId) }
}

// ---------------------------------------------------------------- player

data class YoutubePlayerUiState(
    val videoId: String,
    val title: String = "",
    val channelName: String = "",
    val thumbnailUrl: String? = null,
    val info: YoutubeStreamInfo? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val audioOnly: Boolean = false,
    val selectedHeight: Int? = null,
    val playback: YoutubePlayback? = null,
    val reloadToken: Int = 0,
    val startPositionMs: Long = 0L,
    val related: List<YoutubeVideo> = emptyList(),
    val relatedLoading: Boolean = false,
    val relatedError: String? = null,
    val viewsText: String? = null,
    val publishedText: String? = null,
    /** Subscriptions, shared with the hub. */
    val channels: List<YoutubeChannel> = emptyList(),
    /** Ids on the love list, shared with the hub. */
    val lovedIds: Set<String> = emptySet(),
    /** Ids saved to Watch later, shared with the hub. */
    val watchLaterIds: Set<String> = emptySet(),
    /** Ids hidden by "Not interested", shared with the hub. */
    val ignoredIds: Set<String> = emptySet(),
    /** The Up next video that failed to load, so Retry goes for it rather than the current one. */
    val failedVideo: YoutubeVideo? = null,
    /** Playing a downloaded file: no other stream to switch to. */
    val local: Boolean = false,
) {
    val loved: Boolean get() = videoId in lovedIds

    /**
     * The channel to subscribe to: the resolved stream's id, or for a downloaded file a saved
     * channel whose title matches the playing channel.
     */
    val channelId: String?
        get() = info?.channelId?.takeIf { it.isNotBlank() }
            ?: channels.firstOrNull { channel ->
                channelName.isNotBlank() && channel.title.equals(channelName, ignoreCase = true)
            }?.id

    val savedChannel: YoutubeChannel? get() = channelId?.let { id -> channels.firstOrNull { it.id == id } }

    /** The current video as a list row: resolved metadata first, then the hints from the route. */
    fun asVideo(): YoutubeVideo {
        val resolved = info
        val length = resolved?.lengthSeconds?.takeIf { it > 0 }
        return YoutubeVideo(
            id = videoId,
            title = resolved?.title?.takeIf { it.isNotBlank() } ?: title,
            channelId = this.channelId,
            channelName = (resolved?.author?.takeIf { it.isNotBlank() } ?: channelName).takeIf { it.isNotBlank() },
            thumbnailUrl = resolved?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: thumbnailUrl,
            durationSeconds = length,
            durationText = length?.let(::formatYoutubeDuration),
            viewsText = viewsText,
            publishedText = publishedText,
        )
    }

    val qualities: List<YoutubeQuality> get() = info?.qualities.orEmpty()
    val activeQuality: YoutubeQuality?
        get() = qualities.firstOrNull { it.height == selectedHeight } ?: info?.defaultQuality()
}

class YoutubePlayerViewModel(
    private val client: YoutubeClient,
    private val webFallback: (suspend (String) -> YoutubeStreamInfo?)?,
    private val prefs: YoutubePreferences?,
    private val videoId: String,
    audioOnly: Boolean,
    titleHint: String,
    channelHint: String,
    startPositionMs: Long = 0L,
    viewsText: String? = null,
    publishedText: String? = null,
    /** A downloaded file to play in place of [videoId]'s stream. */
    val localUri: String? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(
        YoutubePlayerUiState(
            videoId = videoId,
            title = titleHint,
            channelName = channelHint,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            audioOnly = audioOnly,
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            viewsText = viewsText,
            publishedText = publishedText,
        ),
    )
    val state: StateFlow<YoutubePlayerUiState> = _state.asStateFlow()

    private var lastSavedPositionMs = -1L
    private var lastSavedAtMs = 0L
    private var relatedJob: Job? = null
    private var relatedSeq = 0
    private var switchJob: Job? = null
    private var switchSeq = 0
    private var switchRollback: (() -> Unit)? = null
    private val previousVideos = ArrayDeque<YoutubeVideo>()

    init {
        prefs?.let { store ->
            viewModelScope.launch {
                store.channels.collect { list -> _state.update { it.copy(channels = list) } }
            }
            viewModelScope.launch {
                store.loved.collect { list ->
                    _state.update { it.copy(lovedIds = list.map { item -> item.video.id }.toSet()) }
                }
            }
            viewModelScope.launch {
                store.watchLater.collect { list ->
                    _state.update { it.copy(watchLaterIds = list.map { video -> video.id }.toSet()) }
                }
            }
            viewModelScope.launch {
                store.ignoredIds.collect { ignored ->
                    _state.update { current ->
                        current.copy(
                            ignoredIds = ignored,
                            related = YoutubeIgnored.filter(current.related, ignored),
                        )
                    }
                }
            }
        }
        load()
        loadRelated()
    }

    fun toggleSubscribed() {
        val store = prefs ?: return
        val current = _state.value
        val channelId = current.channelId ?: return
        viewModelScope.launch {
            if (current.savedChannel != null) {
                store.removeChannel(channelId)
            } else {
                store.addChannel(
                    YoutubeChannel(id = channelId, title = current.channelName.ifBlank { channelId }),
                )
            }
        }
    }

    /** Loved from audio-only mode counts as a song. */
    fun toggleLoved() {
        val current = _state.value
        toggleLoved(current.asVideo(), current.audioOnly)
    }

    /** Toggles Love for one Up next video; audio-only mode counts it as a song. */
    fun toggleLoved(video: YoutubeVideo, music: Boolean) {
        val store = prefs ?: return
        if (video.id.isBlank() || video.title.isBlank()) return
        viewModelScope.launch { runCatching { store.toggleLoved(video, music) } }
    }

    /** Toggles Watch later for one Up next video. */
    fun toggleWatchLater(video: YoutubeVideo) {
        val store = prefs ?: return
        if (video.id.isBlank()) return
        viewModelScope.launch { runCatching { store.toggleWatchLater(video) } }
    }

    /** "Not interested" on an Up next video: drops it from the rail and stores the id. */
    fun ignoreVideo(video: YoutubeVideo) {
        val store = prefs ?: return
        val id = video.id
        if (id.isBlank()) return
        _state.update { current ->
            current.copy(
                ignoredIds = current.ignoredIds + id,
                related = YoutubeIgnored.filter(current.related, setOf(id)),
            )
        }
        viewModelScope.launch { runCatching { store.ignoreVideo(id) } }
    }

    fun load(freshSession: Boolean = false) {
        // A downloaded file needs nothing from the network.
        if (localUri != null && _state.value.videoId == videoId) {
            _state.update {
                it.copy(
                    loading = false,
                    error = null,
                    failedVideo = null,
                    local = true,
                    playback = if (it.audioOnly) {
                        YoutubePlayback(audioUrl = localUri)
                    } else {
                        YoutubePlayback(videoUrl = localUri)
                    },
                )
            }
            refreshLovedFor(_state.value)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, failedVideo = null) }
            try {
                val targetId = _state.value.videoId
                val info = resolveInfo(targetId, freshSession)
                _state.update { current ->
                    val playback = info.playback(current.selectedHeight, current.audioOnly)
                    current.copy(
                        loading = false,
                        info = info,
                        title = info.title.ifBlank { current.title },
                        channelName = info.author.ifBlank { current.channelName },
                        thumbnailUrl = info.thumbnailUrl ?: current.thumbnailUrl,
                        playback = playback,
                        error = if (playback == null) "No playable stream for this video" else null,
                    )
                }
                refreshLovedFor(_state.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(loading = false, error = e.message ?: "Could not load this video")
                }
            }
        }
    }

    /**
     * InnerTube first; when it refuses the video (bot check, missing formats) the invisible-WebView
     * fallback captures the web player's signed streams. A bot gate gets one automatic retry with a
     * fresh visitor/session; the first error is kept if every fallback fails.
     */
    private suspend fun resolveInfo(targetVideoId: String, freshSession: Boolean): YoutubeStreamInfo {
        val first = tryResolveInfo(targetVideoId, freshSession)
        first.getOrNull()?.let { return it }
        val error = first.exceptionOrNull()
        val message = error?.message.orEmpty()
        val gate = message.contains("bot", ignoreCase = true) ||
            message.contains("403") ||
            message.contains("confirm", ignoreCase = true)
        if (!freshSession && gate) {
            tryResolveInfo(targetVideoId, freshSession = true).getOrNull()?.let { return it }
        }
        throw error ?: YoutubeException("No playable stream for this video")
    }

    private suspend fun tryResolveInfo(
        targetVideoId: String,
        freshSession: Boolean,
    ): Result<YoutubeStreamInfo> {
        val primary = runCatching { client.playerInfo(targetVideoId, freshSession) }
        primary.getOrNull()?.takeIf { it.isPlayable() }?.let { return Result.success(it) }
        val fallback = webFallback?.let { resolver ->
            runCatching { resolver(targetVideoId) }.getOrNull()
        }
        if (fallback != null && fallback.formats.isNotEmpty() && fallback.isPlayable()) {
            return Result.success(fallback)
        }
        return Result.failure(
            primary.exceptionOrNull() ?: YoutubeException("No playable stream for this video"),
        )
    }

    private fun YoutubeStreamInfo.isPlayable(): Boolean =
        formats.isNotEmpty() && playback(null, audioOnly = false) != null

    /**
     * Related rail: `next` first; when it is empty/fails, the current title is searched so the
     * section still fills instead of showing an empty box.
     */
    fun loadRelated() {
        val current = _state.value
        loadRelatedFor(current.videoId, current.title)
    }

    private fun loadRelatedFor(targetVideoId: String, titleHint: String) {
        relatedJob?.cancel()
        val seq = ++relatedSeq
        relatedJob = viewModelScope.launch {
            _state.update { it.copy(relatedLoading = true, relatedError = null) }
            var lastError: Throwable? = null
            var list = runCatching { client.relatedVideos(targetVideoId) }
                .onFailure { lastError = it }
                .getOrNull()
                .orEmpty()
            if (list.isEmpty()) {
                if (titleHint.isNotBlank()) {
                    val extra = runCatching { client.searchVideos(titleHint) }
                        .onFailure { lastError = it }
                        .getOrNull()
                        .orEmpty()
                        .filterNot { it.id == targetVideoId }
                    if (extra.isNotEmpty()) {
                        list = extra
                        lastError = null
                    }
                }
            }
            _state.update { current ->
                if (seq != relatedSeq || current.videoId != targetVideoId) return@update current
                current.copy(
                    relatedLoading = false,
                    related = YoutubeIgnored.filter(list.distinctBy { video -> video.id }, current.ignoredIds)
                        .take(20),
                    relatedError = if (list.isEmpty()) {
                        lastError?.message ?: "No related videos"
                    } else {
                        null
                    },
                )
            }
        }
    }

    /** An Up next card: plays in the same player. A newer tap wins over one still loading. */
    fun playVideo(video: YoutubeVideo) {
        cancelSwitch()
        switchToVideo(video, pushCurrent = true)
    }

    /**
     * Notification / mini-player next: the first Up next video in place. A switch that is still
     * resolving is left alone rather than advancing the video that is on its way out.
     */
    fun playNextVideo() {
        if (switchJob?.isActive == true) return
        val next = _state.value.related.firstOrNull() ?: return
        switchToVideo(next, pushCurrent = true)
    }

    /**
     * Notification / media-button previous: back through videos opened with next. Returns false
     * when there is no earlier video, letting the session fall back to back navigation / restart.
     * During a switch it is swallowed (true) instead of popping or falling back mid-swap.
     */
    fun playPreviousVideo(): Boolean {
        if (switchJob?.isActive == true) return true
        val currentId = _state.value.videoId
        while (previousVideos.lastOrNull()?.id == currentId) previousVideos.removeLast()
        val previous = previousVideos.lastOrNull() ?: return false
        return switchToVideo(previous, pushCurrent = false, popPrevious = true)
    }

    /** Drops an in-flight switch and puts the Previous stack back the way it was. */
    private fun cancelSwitch() {
        if (switchJob?.isActive != true && switchRollback == null) return
        switchSeq++
        switchJob?.cancel()
        switchJob = null
        rollbackSwitch()
    }

    private fun rollbackSwitch() {
        val rollback = switchRollback
        switchRollback = null
        rollback?.invoke()
    }

    /**
     * Loads another video's stream; the session swaps it into the live player from 0:00. Works
     * without a player page too, so notification and mini player Next/Previous really change
     * videos.
     *
     * Only one switch resolves at a time. Its stack mutation ([pushCurrent] / [popPrevious]) is
     * applied up front and its undo is kept in [switchRollback], so a failed or cancelled switch
     * leaves the Previous stack exactly as it was. A superseded switch (older [switchSeq]) never
     * writes state.
     */
    private fun switchToVideo(
        video: YoutubeVideo,
        pushCurrent: Boolean,
        popPrevious: Boolean = false,
    ): Boolean {
        val current = _state.value
        if (video.id == current.videoId) {
            // Tapping the playing video again cancels whatever switch was in flight.
            if (current.loading || current.error != null || current.failedVideo != null) {
                _state.update {
                    it.copy(loading = false, error = null, failedVideo = null, relatedLoading = false)
                }
                loadRelated()
            }
            return false
        }
        if (switchJob?.isActive == true) return false
        val stackBefore = previousVideos.toList()
        if (popPrevious && previousVideos.removeLastOrNull() == null) return false
        if (pushCurrent && previousVideos.lastOrNull()?.id != current.videoId) {
            previousVideos.addLast(current.asVideo())
            while (previousVideos.size > MAX_PREVIOUS_VIDEOS) previousVideos.removeFirst()
        }
        switchRollback = {
            previousVideos.clear()
            previousVideos.addAll(stackBefore)
        }
        val seq = ++switchSeq
        switchJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    failedVideo = null,
                    relatedLoading = true,
                    relatedError = null,
                    related = emptyList(),
                )
            }
            try {
                val store = prefs
                if (store != null) {
                    val durationMs = YoutubePlaybackBridge.durationMs
                    if (durationMs > 0L) {
                        runCatching {
                            store.recordWatch(
                                current.asVideo(),
                                YoutubePlaybackBridge.positionMs,
                                durationMs,
                            )
                        }
                    }
                }
                val info = resolveInfo(video.id, freshSession = false)
                ensureActive()
                if (seq != switchSeq) return@launch
                val playback = info.playback(_state.value.selectedHeight, _state.value.audioOnly)
                    ?: throw YoutubeException("No playable stream for this video")
                val nextTitle = info.title.ifBlank { video.title }
                val nextChannel = info.author.ifBlank { video.channelName.orEmpty() }
                val nextThumbnail = info.thumbnailUrl ?: video.thumbnailUrl
                _state.update { state ->
                    state.copy(
                        videoId = video.id,
                        title = nextTitle,
                        channelName = nextChannel,
                        thumbnailUrl = nextThumbnail ?: state.thumbnailUrl,
                        info = info,
                        playback = playback,
                        local = false,
                        loading = false,
                        error = null,
                        startPositionMs = 0L,
                        viewsText = video.viewsText,
                        publishedText = video.publishedText,
                    )
                }
                switchRollback = null
                refreshLovedFor(_state.value)
                loadRelatedFor(video.id, nextTitle)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                if (seq != switchSeq) return@launch
                rollbackSwitch()
                _state.update {
                    it.copy(
                        loading = false,
                        relatedLoading = false,
                        error = e.message ?: "Could not load this video",
                        failedVideo = video,
                    )
                }
                loadRelated()
            }
        }
        return true
    }

    /** Keeps a loved video's title/thumbnail/music flag in step with what is playing. */
    private fun refreshLovedFor(state: YoutubePlayerUiState) {
        val store = prefs ?: return
        val video = state.asVideo()
        if (video.title.isBlank()) return
        viewModelScope.launch {
            runCatching { store.refreshLoved(video, state.audioOnly) }
        }
    }

    /**
     * Persists playback position (throttled, plus forced saves on stop/dispose). Local only —
     * this is what feeds Continue Watching and Recent, independent of any account. Works for a
     * downloaded file too, where there is no resolved [YoutubePlayerUiState.info].
     */
    fun recordProgress(positionMs: Long, durationMs: Long, force: Boolean = false) {
        val store = prefs ?: return
        if (durationMs <= 0L) return
        val current = _state.value
        val now = System.currentTimeMillis()
        if (!force && lastSavedPositionMs >= 0L && now - lastSavedAtMs < PROGRESS_SAVE_INTERVAL_MS) {
            return
        }
        if (!force && lastSavedPositionMs == positionMs) return
        lastSavedPositionMs = positionMs
        lastSavedAtMs = now
        val durationSeconds = (durationMs / 1000L).toInt()
        val video = current.asVideo().copy(
            durationSeconds = durationSeconds,
            durationText = formatYoutubeDuration(durationSeconds),
        )
        viewModelScope.launch {
            // The last save happens as the session closes; it must survive the scope ending.
            withContext(NonCancellable) {
                runCatching { store.recordWatch(video, positionMs, durationMs) }
            }
        }
    }

    fun retry() {
        _state.value.failedVideo?.let { return playVideo(it) }
        _state.update { it.copy(reloadToken = it.reloadToken + 1) }
        load()
    }

    /**
     * Resolve again after the user verified / signed in on the YouTube web page: the cookies in
     * the shared browser store changed, so the cached visitor id is dropped and a new one is
     * fetched with those cookies before the player call.
     */
    fun retryWithFreshSession() {
        _state.update { it.copy(reloadToken = it.reloadToken + 1) }
        load(freshSession = true)
    }

    /** `null` selects the default rendition (best at or below 720p). */
    fun selectQuality(height: Int?) {
        _state.update { current ->
            val info = current.info ?: return@update current
            val playback = info.playback(height, current.audioOnly) ?: return@update current
            current.copy(selectedHeight = height, playback = playback)
        }
    }

    /** Music mode: audio-only playback (falls back to video when no audio-only format exists). */
    fun toggleAudioOnly() {
        if (_state.value.local) return
        _state.update { current ->
            val info = current.info ?: return@update current.copy(audioOnly = !current.audioOnly)
            val nextAudioOnly = !current.audioOnly
            val playback = info.playback(current.selectedHeight, nextAudioOnly) ?: return@update current
            current.copy(audioOnly = nextAudioOnly, playback = playback)
        }
        refreshLovedFor(_state.value)
    }

    private companion object {
        const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
        const val MAX_PREVIOUS_VIDEOS = 20
    }
}

fun youtubePlayerViewModelFactory(
    client: YoutubeClient,
    webFallback: (suspend (String) -> YoutubeStreamInfo?)?,
    prefs: YoutubePreferences?,
    videoId: String,
    audioOnly: Boolean,
    title: String,
    channel: String,
    startPositionMs: Long = 0L,
    viewsText: String? = null,
    publishedText: String? = null,
    localUri: String? = null,
): ViewModelProvider.Factory = viewModelFactory {
    initializer {
        YoutubePlayerViewModel(
            client,
            webFallback,
            prefs,
            videoId,
            audioOnly,
            title,
            channel,
            startPositionMs,
            viewsText,
            publishedText,
            localUri,
        )
    }
}
