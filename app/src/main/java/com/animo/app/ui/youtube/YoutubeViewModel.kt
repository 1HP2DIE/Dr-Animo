package com.animo.app.ui.youtube

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.R
import com.animo.app.player.YoutubePlaybackBridge
import com.animo.app.youtube.YoutubeCaptionCue
import com.animo.app.youtube.YoutubeCaptionTrack
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubeChannelTab
import com.animo.app.youtube.YoutubeChapter
import com.animo.app.youtube.YoutubeClient
import com.animo.app.youtube.YoutubeException
import com.animo.app.youtube.YoutubeIgnored
import com.animo.app.youtube.YoutubeLovedItem
import com.animo.app.youtube.YoutubePlayback
import com.animo.app.youtube.YoutubePlaylist
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeQuality
import com.animo.app.youtube.YoutubeSavedPlaylist
import com.animo.app.youtube.YoutubeSearchFilters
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
    /** True while "Pause watch history" is on: the player stops writing history rows. */
    val historyPaused: Boolean = false,
    /** Past submitted queries, newest first; shown as "Recent searches" on a blank search box. */
    val recentSearches: List<String> = emptyList(),
    /** YouTube's own completions merged with local matches for the text in the search box. */
    val suggestions: List<String> = emptyList(),
    /** True once the query was submitted (keyboard search / suggestion tap), false while typing. */
    val queryCommitted: Boolean = false,
    /** Filters for the next video search: sort, upload date, type, duration and features. */
    val searchFilters: YoutubeSearchFilters = YoutubeSearchFilters(),
    /** Channel ids hidden by "Don't recommend channel"; stripped at render time, so undo restores. */
    val ignoredChannels: Set<String> = emptySet(),
    /** Hand-built playlists, newest first. */
    val playlists: List<YoutubeSavedPlaylist> = emptyList(),
    /** One-shot snackbar message; cleared with [YoutubeViewModel.clearMessage]. */
    val message: YoutubeHubMessage? = null,
) {
    /** The Home tab's mixed feed. */
    val homeShelf: YoutubeShelf
        get() = (videoShelves[YoutubeCategory.ALL] ?: YoutubeShelf()).filtered()

    val videoShelf: YoutubeShelf
        get() = (videoShelves[category] ?: YoutubeShelf()).filtered()

    val musicShelf: YoutubeShelf
        get() = (musicShelves[mood] ?: YoutubeShelf()).filtered()

    /** Latest uploads of the subscribed channels, hidden videos and channels removed. */
    val visibleSubsShelf: YoutubeShelf
        get() = subsShelf.filtered()

    /** Search results, hidden videos and channels removed. */
    val visibleResults: List<YoutubeVideo>
        get() = YoutubeIgnored.filter(results, ignored, ignoredChannels)

    /** Started-but-unfinished entries, newest first, for the Continue Watching rail. */
    val continueWatching: List<YoutubeWatchProgress>
        get() = history.filter { it.resumable }.take(12)

    /**
     * Hidden videos and channels are filtered here, when rows are read, instead of being
     * stripped from the cached lists — so "Undo" on Not interested brings the video straight back.
     */
    private fun YoutubeShelf.filtered(): YoutubeShelf {
        if (ignored.isEmpty() && ignoredChannels.isEmpty()) return this
        val visible = YoutubeIgnored.filter(items, ignored, ignoredChannels)
        return if (visible.size == items.size) this else copy(items = visible)
    }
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
    private var suggestJob: Job? = null
    private var searchSeq = 0
    /** The last remote completion list for the current query, merged back in on local refreshes. */
    private var remoteSuggestions: List<String> = emptyList()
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
            prefs.historyPaused.collect { paused -> _state.update { it.copy(historyPaused = paused) } }
        }
        viewModelScope.launch {
            prefs.watchLater.collect { list -> _state.update { it.copy(watchLater = list) } }
        }
        viewModelScope.launch {
            prefs.ignoredIds.collect { ignored ->
                _state.update { current -> current.copy(ignored = ignored).refreshedSuggestions() }
            }
        }
        viewModelScope.launch {
            prefs.ignoredChannelIds.collect { channels ->
                _state.update { current ->
                    current.copy(ignoredChannels = channels).refreshedSuggestions()
                }
            }
        }
        viewModelScope.launch {
            prefs.playlists.collect { lists -> _state.update { it.copy(playlists = lists) } }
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
        suggestJob?.cancel()
        remoteSuggestions = emptyList()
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
                searchFilters = YoutubeSearchFilters(),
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
                // Kept unfiltered: hidden videos and channels are stripped when the shelf is read,
                // so undoing Not interested shows the cached row again without a reload.
                val videos = fetch()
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

    /** Saves [video] to Watch later or takes it out, confirming with a snackbar either way. */
    fun toggleWatchLater(video: YoutubeVideo) {
        val wasSaved = _state.value.watchLater.any { it.id == video.id }
        showMessage(
            YoutubeHubMessage(
                if (wasSaved) R.string.ui_youtube_removed_watch_later
                else R.string.ui_youtube_saved_watch_later,
            ),
        )
        viewModelScope.launch { runCatching { prefs.toggleWatchLater(video) } }
    }

    /** Drops every selected video from Watch later (Library multi-select). */
    fun removeWatchLater(ids: Set<String>) {
        if (ids.isEmpty()) return
        showMessage(YoutubeHubMessage(R.string.ui_youtube_watch_later_removed_many))
        viewModelScope.launch { runCatching { prefs.removeWatchLater(ids) } }
    }

    /**
     * Hides [video] from every feed surface at once: the shelves and results read through the
     * ignored set so the row drops out right away, and the id is stored so future loads skip it
     * too. Undo ([undoIgnore]) puts it back without a reload because the cache was not touched.
     */
    fun ignoreVideo(video: YoutubeVideo) {
        val id = video.id
        if (id.isBlank()) return
        _state.update { current ->
            current.copy(ignored = current.ignored + id).refreshedSuggestions()
        }
        showMessage(YoutubeHubMessage(R.string.ui_youtube_not_interested_toast, undoVideoId = id))
        viewModelScope.launch { runCatching { prefs.ignoreVideo(id) } }
    }

    /** "Report" is handled on this device like Not interested: the video is hidden from the feeds. */
    fun reportVideo(video: YoutubeVideo) {
        val id = video.id
        if (id.isBlank()) return
        _state.update { current ->
            current.copy(ignored = current.ignored + id).refreshedSuggestions()
        }
        showMessage(YoutubeHubMessage(R.string.ui_youtube_reported))
        viewModelScope.launch { runCatching { prefs.ignoreVideo(id) } }
    }

    /** Undo for Not interested: the cached shelves keep their rows, so the video comes right back. */
    fun undoIgnore(videoId: String) {
        val clean = videoId.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            current.copy(ignored = current.ignored - clean).refreshedSuggestions()
        }
        viewModelScope.launch { runCatching { prefs.unignoreVideo(clean) } }
    }

    /** "Don't recommend channel": hides every video from [channelId] at render time. */
    fun ignoreChannel(channelId: String) {
        val clean = channelId.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            current.copy(ignoredChannels = current.ignoredChannels + clean).refreshedSuggestions()
        }
        showMessage(YoutubeHubMessage(R.string.ui_youtube_channel_hidden))
        viewModelScope.launch { runCatching { prefs.ignoreChannel(clean) } }
    }

    /** Re-derives suggestions after the source lists changed while the viewer is still typing. */
    private fun YoutubeUiState.refreshedSuggestions(): YoutubeUiState =
        if (query.isNotBlank() && !queryCommitted) {
            copy(suggestions = YoutubeSuggestions.merge(remoteSuggestions, suggestFor(query, this)))
        } else {
            this
        }

    /** Last history removal, kept so the snackbar's Undo can put the rows back. */
    private var removedHistory: List<YoutubeWatchProgress> = emptyList()

    fun removeHistory(videoId: String) = removeHistory(setOf(videoId))

    /** Drops every selected video from the watch history (History multi-select), with Undo. */
    fun removeHistory(ids: Set<String>) {
        if (ids.isEmpty()) return
        val removed = _state.value.history.filter { it.video.id in ids }
        removedHistory = removed
        showMessage(
            YoutubeHubMessage(
                R.string.ui_youtube_history_removed_many,
                undoHistory = removed.isNotEmpty(),
            ),
        )
        viewModelScope.launch { runCatching { prefs.removeWatchHistory(ids) } }
    }

    fun clearHistory() {
        val removed = _state.value.history
        if (removed.isEmpty()) return
        removedHistory = removed
        showMessage(
            YoutubeHubMessage(R.string.ui_youtube_history_cleared, undoHistory = true),
        )
        viewModelScope.launch { runCatching { prefs.clearWatchHistory() } }
    }

    /** Undo for a history removal: puts the rows back with their old timestamps and positions. */
    fun undoHistoryRemoval() {
        val items = removedHistory
        removedHistory = emptyList()
        if (items.isEmpty()) return
        viewModelScope.launch { runCatching { prefs.restoreWatchHistory(items) } }
    }

    /** The History page's "Pause watch history" switch. */
    fun setHistoryPaused(paused: Boolean) {
        _state.update { it.copy(historyPaused = paused) }
        viewModelScope.launch { runCatching { prefs.setHistoryPaused(paused) } }
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch { runCatching { prefs.removeRecentSearch(query) } }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { runCatching { prefs.clearRecentSearches() } }
    }

    // ---------------------------------------------------------------- playlists

    /**
     * Creates a playlist named [name]; with [addToPlaylist] and a [first] video, that video is
     * saved in it straight away ("New playlist" from the Save to playlist sheet).
     */
    fun createPlaylist(name: String, first: YoutubeVideo?, addToPlaylist: Boolean = true) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            val id = runCatching {
                prefs.createPlaylist(clean, if (addToPlaylist) first else null)
            }.getOrNull()
            showMessage(
                if (id != null) {
                    YoutubeHubMessage(R.string.ui_youtube_playlist_created, formatArg = clean)
                } else {
                    YoutubeHubMessage(R.string.ui_youtube_playlist_create_failed)
                },
            )
        }
    }

    /** Toggles [video] in one playlist (the Save to playlist sheet's checkbox rows). */
    fun toggleInPlaylist(playlistId: String, video: YoutubeVideo) {
        val wasIn = _state.value.playlists.firstOrNull { it.id == playlistId }?.contains(video.id) == true
        showMessage(
            YoutubeHubMessage(
                if (wasIn) R.string.ui_youtube_playlist_removed else R.string.ui_youtube_playlist_added,
            ),
        )
        viewModelScope.launch { runCatching { prefs.toggleInPlaylist(playlistId, video) } }
    }

    fun addToPlaylist(playlistId: String, video: YoutubeVideo) {
        if (playlistId.isBlank() || video.id.isBlank()) return
        showMessage(YoutubeHubMessage(R.string.ui_youtube_playlist_added))
        viewModelScope.launch { runCatching { prefs.addToPlaylist(playlistId, video) } }
    }

    fun removeFromPlaylist(playlistId: String, ids: Set<String>) {
        if (playlistId.isBlank() || ids.isEmpty()) return
        showMessage(YoutubeHubMessage(R.string.ui_youtube_playlist_removed))
        viewModelScope.launch { runCatching { prefs.removeFromPlaylist(playlistId, ids) } }
    }

    fun deletePlaylist(playlistId: String) {
        if (playlistId.isBlank()) return
        showMessage(YoutubeHubMessage(R.string.ui_youtube_playlist_deleted))
        viewModelScope.launch { runCatching { prefs.deletePlaylist(playlistId) } }
    }

    fun renamePlaylist(playlistId: String, name: String) {
        val clean = name.trim()
        if (playlistId.isBlank() || clean.isEmpty()) return
        showMessage(YoutubeHubMessage(R.string.ui_youtube_playlist_renamed))
        viewModelScope.launch { runCatching { prefs.renamePlaylist(playlistId, clean) } }
    }

    // ---------------------------------------------------------------- queue + messages

    /** "Play next" from a card: only does something while a player session is live. */
    fun playNextInQueue(video: YoutubeVideo) {
        val session = YoutubeSessionHolder.current ?: return
        session.viewModel.playNextInQueue(video)
        showMessage(YoutubeHubMessage(R.string.ui_youtube_play_next_added))
    }

    /** "Add to queue" from a card: only does something while a player session is live. */
    fun addToQueue(video: YoutubeVideo) {
        val session = YoutubeSessionHolder.current ?: return
        session.viewModel.addToQueue(video)
        showMessage(YoutubeHubMessage(R.string.ui_youtube_queued))
    }

    /** The snackbar finished showing (or its Undo was tapped): drop it so it is not shown again. */
    fun clearMessage() {
        _state.update { if (it.message == null) it else it.copy(message = null) }
    }

    private fun showMessage(message: YoutubeHubMessage) {
        _state.update { it.copy(message = message) }
    }

    /**
     * Typing fills the suggestion list and triggers the debounced search behind it; the results
     * stay hidden under the suggestions until the query is submitted ([search] / [pickSuggestion]).
     * Local matches show at once; YouTube's own completions follow on a shorter debounce and are
     * merged in front of them.
     */
    fun onQueryChange(value: String) {
        remoteSuggestions = emptyList()
        _state.update { current ->
            current.copy(
                query = value,
                queryCommitted = false,
                suggestions = YoutubeSuggestions.merge(emptyList(), suggestFor(value, current)),
            )
        }
        searchJob?.cancel()
        suggestJob?.cancel()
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
        suggestJob = viewModelScope.launch {
            delay(SUGGEST_DEBOUNCE_MS)
            val remote = try {
                client.suggestQueries(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (remote.isEmpty()) return@launch
            val current = _state.value
            if (current.query != value || current.queryCommitted) return@launch
            remoteSuggestions = remote
            _state.update { state ->
                if (state.query != value || state.queryCommitted) return@update state
                state.copy(suggestions = YoutubeSuggestions.merge(remote, suggestFor(value, state)))
            }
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
        suggestJob?.cancel()
        remoteSuggestions = emptyList()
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
        suggestJob?.cancel()
        remoteSuggestions = emptyList()
        _state.update { current ->
            current.copy(
                query = text,
                queryCommitted = false,
                suggestions = YoutubeSuggestions.merge(emptyList(), suggestFor(text, current)),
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

    // ---------------------------------------------------------------- search filters

    /** Applies new search filters; a committed search runs again straight away. */
    fun setSearchFilters(filters: YoutubeSearchFilters) {
        if (_state.value.searchFilters == filters) return
        _state.update { it.copy(searchFilters = filters) }
        rerunCommittedSearch()
    }

    /** Back to the default videos-only search; a committed search runs again straight away. */
    fun resetSearchFilters() {
        if (_state.value.searchFilters.isDefault) return
        _state.update { it.copy(searchFilters = YoutubeSearchFilters()) }
        rerunCommittedSearch()
    }

    private fun rerunCommittedSearch() {
        val current = _state.value
        val query = current.query.trim()
        if (!current.queryCommitted || query.isEmpty()) return
        searchJob?.cancel()
        val tab = current.tab
        searchJob = viewModelScope.launch { runSearch(tab, query) }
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
            if (video.id in state.ignored) return
            val channelId = video.channelId?.trim()
            if (!channelId.isNullOrEmpty() && channelId in state.ignoredChannels) return
            offer(video.title)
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
        val filters = _state.value.searchFilters
        _state.update { it.copy(searching = true, searched = true, error = null) }
        val videos: List<YoutubeVideo>
        try {
            videos = if (tab == YoutubeTab.MUSIC) {
                client.searchMusic(query)
            } else {
                client.searchVideos(query, filters)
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
            // Hidden videos and channels are filtered when the results are read.
            current.copy(searching = false, results = videos)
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
        private const val SUGGEST_DEBOUNCE_MS = 200L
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

/** One channel tab's loaded page: videos (Home, Videos, Live) or playlist cards (Playlists). */
data class YoutubeChannelTabState(
    val videos: List<YoutubeVideo> = emptyList(),
    val playlists: List<YoutubePlaylist> = emptyList(),
    val nextToken: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loaded: Boolean = false,
    /** Non-null when the last load failed; blank when there is no message to show. */
    val error: String? = null,
)

/** One playlist inside the channel page: its videos, loaded page by page. */
data class YoutubeChannelPlaylistState(
    val playlist: YoutubePlaylist? = null,
    val videos: List<YoutubeVideo> = emptyList(),
    val nextToken: String? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    /** Non-null when the last load failed; blank when there is no message to show. */
    val error: String? = null,
)

data class YoutubeChannelUiState(
    val channelId: String,
    val channel: YoutubeChannel? = null,
    /** True while the channel header itself is loading. */
    val loading: Boolean = true,
    val error: String? = null,
    val subscribed: Boolean = false,
    val tab: YoutubeChannelTab = YoutubeChannelTab.HOME,
    val tabs: Map<YoutubeChannelTab, YoutubeChannelTabState> = emptyMap(),
    /** The playlist opened from the Playlists tab; null while the channel itself is on screen. */
    val playlist: YoutubeChannelPlaylistState? = null,
) {
    val activeTab: YoutubeChannelTabState
        get() = tabs[tab] ?: YoutubeChannelTabState()
}

class YoutubeChannelViewModel(
    private val client: YoutubeClient,
    private val prefs: YoutubePreferences,
    private val channelId: String,
) : ViewModel() {

    private val _state = MutableStateFlow(YoutubeChannelUiState(channelId = channelId))
    val state: StateFlow<YoutubeChannelUiState> = _state.asStateFlow()

    private var channelJob: Job? = null
    private var tabJob: Job? = null
    private var playlistJob: Job? = null

    init {
        viewModelScope.launch {
            prefs.channels.collect { list ->
                _state.update { it.copy(subscribed = list.any { channel -> channel.id == channelId }) }
            }
        }
        load()
    }

    /** Loads the channel header and the selected tab (the initial load and Retry). */
    fun load() {
        loadChannel()
        loadTab(_state.value.tab, force = true)
    }

    private fun loadChannel() {
        channelJob?.cancel()
        channelJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val channel = client.channelInfo(channelId)
                _state.update { current ->
                    current.copy(loading = false, channel = channel ?: current.channel)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message ?: "") }
            }
        }
    }

    /** Switching tabs loads each one once; the empty inputs just read the cache. */
    fun onTabSelect(tab: YoutubeChannelTab) {
        val current = _state.value
        if (current.tab == tab && current.playlist == null) return
        _state.update { it.copy(tab = tab, playlist = null) }
        playlistJob?.cancel()
        loadTab(tab, force = false)
    }

    private fun loadTab(tab: YoutubeChannelTab, force: Boolean) {
        val cached = _state.value.tabs[tab]
        if (!force && cached != null && (cached.loading || cached.loaded)) return
        tabJob?.cancel()
        updateTab(tab) { it.copy(loading = true, error = null) }
        tabJob = viewModelScope.launch {
            try {
                val page = client.channelTab(channelId, tab)
                updateTab(tab) { state ->
                    state.copy(
                        loading = false,
                        loadingMore = false,
                        loaded = true,
                        error = null,
                        nextToken = page.nextToken,
                        videos = withChannel(page.videos),
                        playlists = page.playlists,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                updateTab(tab) { it.copy(loading = false, error = e.message ?: "") }
            }
        }
    }

    /** Next page of the selected tab (Videos, Live or Playlists). */
    fun loadMore() {
        val current = _state.value
        val tab = current.tab
        val tabState = current.activeTab
        val token = tabState.nextToken ?: return
        if (tabState.loading || tabState.loadingMore) return
        updateTab(tab) { it.copy(loadingMore = true) }
        viewModelScope.launch {
            try {
                val page = client.channelTab(channelId, tab, continuation = token)
                updateTab(tab) { state ->
                    val knownVideos = state.videos.map { it.id }.toSet()
                    val knownPlaylists = state.playlists.map { it.id }.toSet()
                    state.copy(
                        loadingMore = false,
                        videos = state.videos + withChannel(page.videos).filterNot { it.id in knownVideos },
                        playlists = state.playlists + page.playlists.filterNot { it.id in knownPlaylists },
                        nextToken = page.nextToken,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the token: scrolling to the end again retries the same page.
                updateTab(tab) { it.copy(loadingMore = false) }
            }
        }
    }

    /** Opens a playlist card from the Playlists tab: its videos replace the tab's content. */
    fun openPlaylist(playlist: YoutubePlaylist) {
        _state.update {
            it.copy(
                playlist = YoutubeChannelPlaylistState(playlist = playlist, loading = true),
            )
        }
        loadPlaylistPage(playlist.id, continuation = null, reset = true)
    }

    fun closePlaylist() {
        playlistJob?.cancel()
        _state.update { it.copy(playlist = null) }
    }

    /** Next page of the open playlist. */
    fun loadMorePlaylist() {
        val current = _state.value.playlist ?: return
        val token = current.nextToken ?: return
        if (current.loading) return
        val playlistId = current.playlist?.id ?: return
        _state.update { it.copy(playlist = current.copy(loading = true)) }
        loadPlaylistPage(playlistId, continuation = token, reset = false)
    }

    private fun loadPlaylistPage(playlistId: String, continuation: String?, reset: Boolean) {
        playlistJob?.cancel()
        playlistJob = viewModelScope.launch {
            try {
                val page = client.playlistVideos(playlistId, continuation)
                _state.update { state ->
                    val open = state.playlist ?: return@update state
                    if (open.playlist?.id != playlistId) return@update state
                    val known = if (reset) emptySet() else open.videos.map { it.id }.toSet()
                    open.copy(
                        loading = false,
                        loaded = true,
                        error = null,
                        videos = if (reset) page.items else open.videos + page.items.filterNot { it.id in known },
                        nextToken = page.nextToken,
                    ).let { updated -> state.copy(playlist = updated) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update { state ->
                    val open = state.playlist ?: return@update state
                    if (open.playlist?.id != playlistId) return@update state
                    state.copy(playlist = open.copy(loading = false, loaded = true, error = e.message ?: ""))
                }
            }
        }
    }

    /** Retry for the header, the selected tab or the open playlist, whichever is showing. */
    fun retry() {
        val current = _state.value
        val open = current.playlist
        if (open != null) {
            val playlist = open.playlist ?: return
            _state.update {
                it.copy(playlist = YoutubeChannelPlaylistState(playlist = playlist, loading = true))
            }
            loadPlaylistPage(playlist.id, continuation = null, reset = true)
            return
        }
        if (current.channel == null) loadChannel()
        loadTab(current.tab, force = true)
    }

    fun toggleSubscribed() {
        val channel = _state.value.channel ?: YoutubeChannel(id = channelId, title = channelId)
        viewModelScope.launch {
            if (_state.value.subscribed) prefs.removeChannel(channel.id) else prefs.addChannel(channel)
        }
    }

    private fun updateTab(tab: YoutubeChannelTab, transform: (YoutubeChannelTabState) -> YoutubeChannelTabState) {
        _state.update { current ->
            val existing = current.tabs[tab] ?: YoutubeChannelTabState()
            current.copy(tabs = current.tabs + (tab to transform(existing)))
        }
    }

    /** Channel tabs omit channel ids on some rows; fill them in so "Don't recommend" works. */
    private fun withChannel(videos: List<YoutubeVideo>): List<YoutubeVideo> {
        val name = _state.value.channel?.title
        return videos.map { video ->
            video.copy(
                channelId = video.channelId?.takeIf { it.isNotBlank() } ?: channelId,
                channelName = video.channelName?.takeIf { it.isNotBlank() } ?: name,
            )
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
    /** Videos queued with "Play next" (at the front) and "Add to queue" (at the back), in play order. */
    val queue: List<YoutubeVideo> = emptyList(),
    /** Continue to the next video when one finishes. On unless turned off. */
    val autoplay: Boolean = true,
    /** Replay the same video instead of moving on when it finishes. */
    val repeatVideo: Boolean = false,
    /** Pick the next video at random from Up next instead of the first one. */
    val shuffleNext: Boolean = false,
    /** Caption tracks the resolved stream offered (empty for a downloaded file or no captions). */
    val captionTracks: List<YoutubeCaptionTrack> = emptyList(),
    /** The caption track on screen; `null` when captions are off. */
    val selectedCaptionTrack: YoutubeCaptionTrack? = null,
    /** Timed lines of [selectedCaptionTrack], sorted by start time. */
    val captionCues: List<YoutubeCaptionCue> = emptyList(),
    /** True while [captionCues] for [selectedCaptionTrack] is being fetched. */
    val captionLoading: Boolean = false,
    /** Hand-built playlists, shared with the hub, for the ⋮ sheet's Save to playlist. */
    val playlists: List<YoutubeSavedPlaylist> = emptyList(),
    /** Channel ids hidden by "Don't recommend channel", shared with the hub. */
    val ignoredChannels: Set<String> = emptySet(),
    /** Chapter markers of the current video, sorted by start; empty when the video has none. */
    val chapters: List<YoutubeChapter> = emptyList(),
    /** Turn captions on automatically while muted. */
    val captionsWhenMuted: Boolean = false,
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
    private var captionJob: Job? = null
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
                            related = YoutubeIgnored.filter(current.related, ignored, current.ignoredChannels),
                        )
                    }
                }
            }
            viewModelScope.launch {
                store.ignoredChannelIds.collect { channels ->
                    _state.update { current ->
                        current.copy(
                            ignoredChannels = channels,
                            related = YoutubeIgnored.filter(current.related, current.ignoredIds, channels),
                        )
                    }
                }
            }
            viewModelScope.launch {
                store.playlists.collect { lists -> _state.update { it.copy(playlists = lists) } }
            }
            viewModelScope.launch {
                store.autoplay.collect { enabled -> _state.update { it.copy(autoplay = enabled) } }
            }
            viewModelScope.launch {
                store.repeatVideo.collect { enabled -> _state.update { it.copy(repeatVideo = enabled) } }
            }
            viewModelScope.launch {
                store.shuffleNext.collect { enabled -> _state.update { it.copy(shuffleNext = enabled) } }
            }
            viewModelScope.launch {
                store.captionsWhenMuted.collect { enabled ->
                    _state.update { it.copy(captionsWhenMuted = enabled) }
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

    /** "Don't recommend channel": drops the channel's videos from the rail and stores the id. */
    fun ignoreChannel(channelId: String) {
        val store = prefs ?: return
        val clean = channelId.trim()
        if (clean.isEmpty()) return
        _state.update { current ->
            val channels = current.ignoredChannels + clean
            current.copy(
                ignoredChannels = channels,
                related = YoutubeIgnored.filter(current.related, current.ignoredIds, channels),
            )
        }
        viewModelScope.launch { runCatching { store.ignoreChannel(clean) } }
    }

    /** Toggles [video] in one saved playlist from the player's Save to playlist sheet. */
    fun toggleInPlaylist(playlistId: String, video: YoutubeVideo) {
        val store = prefs ?: return
        if (playlistId.isBlank() || video.id.isBlank()) return
        viewModelScope.launch { runCatching { store.toggleInPlaylist(playlistId, video) } }
    }

    /** "New playlist" from the player's Save to playlist sheet, with [video] as its first item. */
    fun createPlaylist(name: String, video: YoutubeVideo) {
        val store = prefs ?: return
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch { runCatching { store.createPlaylist(clean, video) } }
    }

    fun load(freshSession: Boolean = false) {
        // A downloaded file needs nothing from the network.
        if (localUri != null && _state.value.videoId == videoId) {
            captionJob?.cancel()
            _state.update {
                it.copy(
                    loading = false,
                    error = null,
                    failedVideo = null,
                    local = true,
                    captionTracks = emptyList(),
                    selectedCaptionTrack = null,
                    captionCues = emptyList(),
                    captionLoading = false,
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
                        // The watch-page call usually carries the chapters; keep them when the
                        // player response has none.
                        chapters = if (info.chapters.isNotEmpty()) info.chapters else current.chapters,
                        error = if (playback == null) "No playable stream for this video" else null,
                    )
                }
                applyCaptions(info)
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

    // ---------------------------------------------------------------- captions

    /**
     * Points captions at the new stream's tracks: the language the viewer already chose is kept
     * when the new video offers it (same language, auto-generated or not), otherwise captions turn
     * off. A kept track's cues are fetched again for the new video.
     */
    private fun applyCaptions(info: YoutubeStreamInfo) {
        val tracks = info.captionTracks
        val previous = _state.value.selectedCaptionTrack
        val match = previous?.let { YoutubeCaptionRules.match(tracks, it) }
        captionJob?.cancel()
        _state.update { current ->
            current.copy(
                captionTracks = tracks,
                selectedCaptionTrack = match,
                captionCues = emptyList(),
                captionLoading = false,
            )
        }
        if (match != null) loadCaptionCues(match)
    }

    /** Picks a caption track, or turns captions off with `null`; the cues load right away. */
    fun selectCaption(track: YoutubeCaptionTrack?) {
        captionJob?.cancel()
        if (track == null) {
            _state.update {
                it.copy(
                    selectedCaptionTrack = null,
                    captionCues = emptyList(),
                    captionLoading = false,
                )
            }
            return
        }
        _state.update { it.copy(selectedCaptionTrack = track) }
        loadCaptionCues(track)
    }

    private fun loadCaptionCues(track: YoutubeCaptionTrack) {
        captionJob?.cancel()
        _state.update { it.copy(captionLoading = true, captionCues = emptyList()) }
        captionJob = viewModelScope.launch {
            val cues = try {
                client.fetchCaptionCues(track)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            _state.update { current ->
                if (current.selectedCaptionTrack != track) return@update current
                current.copy(captionCues = cues, captionLoading = false)
            }
        }
    }

    // ---------------------------------------------------------------- queue + behaviour

    /** "Play next": puts [video] at the front of the queue so it plays right after this one. */
    fun playNextInQueue(video: YoutubeVideo) {
        val currentId = _state.value.videoId
        _state.update { it.copy(queue = YoutubeQueue.addNext(it.queue, video, currentId)) }
    }

    /** "Add to queue": appends [video] after everything already queued. */
    fun addToQueue(video: YoutubeVideo) {
        val currentId = _state.value.videoId
        _state.update { it.copy(queue = YoutubeQueue.addLast(it.queue, video, currentId)) }
    }

    fun removeFromQueue(videoId: String) {
        _state.update { it.copy(queue = YoutubeQueue.remove(it.queue, videoId)) }
    }

    fun clearQueue() {
        _state.update { if (it.queue.isEmpty()) it else it.copy(queue = emptyList()) }
    }

    fun setAutoplay(enabled: Boolean) {
        _state.update { it.copy(autoplay = enabled) }
        val store = prefs ?: return
        viewModelScope.launch { runCatching { store.setAutoplay(enabled) } }
    }

    fun setRepeatVideo(enabled: Boolean) {
        _state.update { it.copy(repeatVideo = enabled) }
        val store = prefs ?: return
        viewModelScope.launch { runCatching { store.setRepeatVideo(enabled) } }
    }

    fun setShuffleNext(enabled: Boolean) {
        _state.update { it.copy(shuffleNext = enabled) }
        val store = prefs ?: return
        viewModelScope.launch { runCatching { store.setShuffleNext(enabled) } }
    }

    fun setCaptionsWhenMuted(enabled: Boolean) {
        _state.update { it.copy(captionsWhenMuted = enabled) }
        val store = prefs ?: return
        viewModelScope.launch { runCatching { store.setCaptionsWhenMuted(enabled) } }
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
            val page = runCatching { client.watchPage(targetVideoId) }
                .onFailure { lastError = it }
                .getOrNull()
            var list = page?.related.orEmpty()
            if (page != null && page.chapters.isNotEmpty()) {
                _state.update { current ->
                    if (seq != relatedSeq || current.videoId != targetVideoId) return@update current
                    if (current.chapters.isNotEmpty()) {
                        current
                    } else {
                        current.copy(chapters = page.chapters)
                    }
                }
            }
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
                    related = YoutubeIgnored.filter(
                        list.distinctBy { video -> video.id },
                        current.ignoredIds,
                        current.ignoredChannels,
                    ).take(20),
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
     * Notification / mini-player next in place: the queue first, then — with shuffle on — a
     * random Up next video, otherwise the first one. A switch that is still resolving is left
     * alone rather than advancing the video that is on its way out.
     */
    fun playNextVideo() {
        if (switchJob?.isActive == true) return
        val current = _state.value
        val queued = current.queue.firstOrNull { it.id != current.videoId }
        if (queued != null) {
            _state.update { state -> state.copy(queue = state.queue.filterNot { it.id == queued.id }) }
            if (switchToVideo(queued, pushCurrent = true)) return
        }
        val next = if (current.shuffleNext) {
            YoutubeQueue.pickShuffled(current.related, current.videoId) ?: current.related.firstOrNull()
        } else {
            current.related.firstOrNull()
        } ?: return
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
        captionJob?.cancel()
        switchJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    failedVideo = null,
                    relatedLoading = true,
                    relatedError = null,
                    related = emptyList(),
                    captionTracks = emptyList(),
                    captionCues = emptyList(),
                    captionLoading = false,
                    chapters = emptyList(),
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
                        chapters = if (info.chapters.isNotEmpty()) info.chapters else state.chapters,
                        local = false,
                        loading = false,
                        error = null,
                        startPositionMs = 0L,
                        viewsText = video.viewsText,
                        publishedText = video.publishedText,
                    )
                }
                switchRollback = null
                applyCaptions(info)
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
