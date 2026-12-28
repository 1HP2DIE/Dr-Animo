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
import com.animo.app.youtube.YoutubePlayback
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeQuality
import com.animo.app.youtube.YoutubeStreamInfo
import com.animo.app.youtube.YoutubeVideo
import com.animo.app.youtube.YoutubeWatchProgress
import com.animo.app.youtube.formatYoutubeDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class YoutubeTab { HOME, VIDEOS, MUSIC, CHANNELS }

/** Where the Home suggestion feed came from; also the section title shown above it. */
enum class YoutubeFeedSource { CHANNELS, RELATED, TRENDING }

data class YoutubeUiState(
    val tab: YoutubeTab = YoutubeTab.HOME,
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
    /** The full-screen History page is open over the hub. */
    val historyOpen: Boolean = false,
    val feed: List<YoutubeVideo> = emptyList(),
    val feedSource: YoutubeFeedSource? = null,
    val feedLoading: Boolean = false,
    val feedLoaded: Boolean = false,
    val feedError: String? = null,
) {
    /** Started-but-unfinished entries, newest first, for the Continue Watching rail. */
    val continueWatching: List<YoutubeWatchProgress>
        get() = history.filter { it.resumable }.take(12)

    /** Everything watched, newest first (finished entries included). */
    val recent: List<YoutubeWatchProgress>
        get() = history.take(30)
}

/**
 * YouTube hub state: search per tab (videos / music / channels) plus the subscribed-channel list
 * and the add-channel flow (direct link/@handle resolution first, channel search as fallback).
 */
class YoutubeViewModel(
    private val client: YoutubeClient,
    private val prefs: YoutubePreferences,
) : ViewModel() {

    private val _state = MutableStateFlow(YoutubeUiState())
    val state: StateFlow<YoutubeUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var searchSeq = 0
    private var feedJob: Job? = null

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
                    if (!_state.value.feedLoaded && !_state.value.feedLoading) {
                        loadHome()
                    } else if (channelIdsChanged && _state.value.feedLoaded) {
                        loadHome(force = true)
                    }
                }
        }
    }

    fun onTabChange(tab: YoutubeTab) {
        if (_state.value.tab == tab) return
        searchJob?.cancel()
        searchSeq++
        _state.update {
            it.copy(
                tab = tab,
                query = "",
                queryCommitted = false,
                suggestions = emptyList(),
                historyOpen = false,
                results = emptyList(),
                channelHits = emptyList(),
                searched = false,
                searching = false,
                error = null,
                addMessage = null,
                addError = null,
            )
        }
        if (tab == YoutubeTab.HOME && !_state.value.feedLoaded && !_state.value.feedLoading) {
            loadHome()
        }
    }

    // ---------------------------------------------------------------- home

    /**
     * Suggestions feed with a fallback ladder:
     * 1. newest uploads from subscribed channels (fetched in parallel, a failing channel skipped),
     * 2. related videos for the most recently watched video,
     * 3. a broad search feed so Home is never empty when the network works.
     */
    fun loadHome(force: Boolean = false) {
        if (!force && (_state.value.feedLoading || _state.value.feedLoaded)) return
        feedJob?.cancel()
        val channels = _state.value.channels
        val history = _state.value.history
        feedJob = viewModelScope.launch {
            _state.update { it.copy(feedLoading = true, feedError = null) }
            var lastError: Throwable? = null
            val result = runCatching { buildHomeFeed(channels, history) }
            result.onFailure { lastError = it }
            val built = result.getOrNull()
            if (built == null || built.first.isEmpty()) {
                _state.update {
                    it.copy(
                        feedLoading = false,
                        feedLoaded = true,
                        feed = emptyList(),
                        feedSource = null,
                        feedError = lastError?.message?.takeIf { msg -> msg.isNotBlank() }
                            ?: "No suggestions yet",
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    feedLoading = false,
                    feedLoaded = true,
                    feed = built.first,
                    feedSource = built.second,
                    feedError = null,
                )
            }
        }
    }

    private suspend fun buildHomeFeed(
        channels: List<YoutubeChannel>,
        history: List<YoutubeWatchProgress>,
    ): Pair<List<YoutubeVideo>, YoutubeFeedSource> = coroutineScope {
        var lastError: Throwable? = null
        val fromChannels = channels.take(8).map { channel ->
            async {
                runCatching { client.channelVideos(channel.id) }
                    .onFailure { lastError = it }
                    .getOrNull()
                    ?.items
                    .orEmpty()
                    .map { video ->
                        video.copy(
                            channelId = channel.id,
                            channelName = video.channelName?.takeIf { it.isNotBlank() } ?: channel.title,
                        )
                    }
            }
        }.awaitAll().flatten().distinctBy { it.id }
        if (fromChannels.isNotEmpty()) {
            return@coroutineScope fromChannels.take(40) to YoutubeFeedSource.CHANNELS
        }
        history.firstOrNull()?.let { recent ->
            val related = runCatching { client.relatedVideos(recent.video.id) }
                .onFailure { lastError = it }
                .getOrNull()
                .orEmpty()
                .filterNot { it.id == recent.video.id }
            if (related.isNotEmpty()) {
                return@coroutineScope related.take(40) to YoutubeFeedSource.RELATED
            }
        }
        val searchFeed = runCatching { client.searchVideos("trending now") }
            .onFailure { lastError = it }
            .getOrNull()
            .orEmpty()
            .distinctBy { it.id }
        if (searchFeed.isNotEmpty()) {
            return@coroutineScope searchFeed.take(40) to YoutubeFeedSource.TRENDING
        }
        lastError?.let { throw it }
        emptyList<YoutubeVideo>() to YoutubeFeedSource.TRENDING
    }

    fun removeHistory(videoId: String) {
        viewModelScope.launch { runCatching { prefs.removeWatch(videoId) } }
    }

    fun clearHistory() {
        viewModelScope.launch { runCatching { prefs.clearWatchHistory() } }
    }

    /** Opens the full-screen History page; the hub's own top bar and tabs step aside. */
    fun openHistory() {
        _state.update { it.copy(historyOpen = true) }
    }

    fun closeHistory() {
        _state.update { it.copy(historyOpen = false) }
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
                    channelHits = emptyList(),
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
        if (current.tab == YoutubeTab.CHANNELS) return
        val query = current.query.trim()
        if (query.isEmpty()) return
        viewModelScope.launch { runCatching { prefs.addRecentSearch(query) } }
    }

    /** Local completions: past searches first, then feed / history / channel titles. */
    private fun suggestFor(query: String, state: YoutubeUiState): List<String> {
        if (query.isBlank()) return emptyList()
        val titles = buildList {
            addAll(state.feed.map { it.title })
            addAll(state.history.map { it.video.title })
            addAll(state.channels.map { it.title })
        }
        return YoutubeHistoryRules.suggestions(query, state.recentSearches, titles)
    }

    private suspend fun runSearch(tab: YoutubeTab, query: String) {
        val seq = ++searchSeq
        _state.update { it.copy(searching = true, searched = true, error = null) }
        val videos: List<YoutubeVideo>?
        val channels: List<YoutubeChannel>?
        try {
            when (tab) {
                YoutubeTab.HOME, YoutubeTab.VIDEOS -> {
                    videos = client.searchVideos(query)
                    channels = null
                }
                YoutubeTab.MUSIC -> {
                    videos = client.searchMusic(query)
                    channels = null
                }
                YoutubeTab.CHANNELS -> {
                    videos = null
                    channels = client.searchChannels(query)
                }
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
                    channelHits = emptyList(),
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
                results = videos.orEmpty(),
                channelHits = channels.orEmpty(),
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
) {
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
) : ViewModel() {

    private val _state = MutableStateFlow(
        YoutubePlayerUiState(
            videoId = videoId,
            title = titleHint,
            channelName = channelHint,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            audioOnly = audioOnly,
            startPositionMs = startPositionMs.coerceAtLeast(0L),
        ),
    )
    val state: StateFlow<YoutubePlayerUiState> = _state.asStateFlow()

    private var lastSavedPositionMs = -1L
    private var lastSavedAtMs = 0L
    private var relatedJob: Job? = null
    private var relatedSeq = 0
    private var switchJob: Job? = null
    private val previousVideos = ArrayDeque<YoutubeVideo>()

    init {
        load()
        loadRelated()
    }

    fun load(freshSession: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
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
                    related = list.distinctBy { video -> video.id }.take(20),
                    relatedError = if (list.isEmpty()) {
                        lastError?.message ?: "No related videos"
                    } else {
                        null
                    },
                )
            }
        }
    }

    /** Notification / media-button next: play the first Up next video in place, or skip +10 s. */
    fun playNextVideo() {
        val next = _state.value.related.firstOrNull()
        if (next == null) {
            YoutubePlaybackBridge.skipBy(10_000L)
            return
        }
        switchToVideo(next, pushCurrent = true)
    }

    /**
     * Notification / media-button previous: back through videos opened with next, otherwise allow
     * the screen's own previous fallback (back navigation).
     */
    fun playPreviousVideo(): Boolean {
        val previous = previousVideos.removeLastOrNull() ?: return false
        switchToVideo(previous, pushCurrent = false)
        return true
    }

    /**
     * Loads another video's stream and swaps it into the live player from 0:00 without rebuilding
     * the screen. Works while the app is in the background too, so notification Next/Previous
     * really change videos and the service notification updates its title.
     */
    private fun switchToVideo(video: YoutubeVideo, pushCurrent: Boolean) {
        val current = _state.value
        if (video.id == current.videoId) return
        if (switchJob?.isActive == true) return
        if (pushCurrent) {
            val oldInfo = current.info
            val snapshot = YoutubeVideo(
                id = current.videoId,
                title = current.title.ifBlank { oldInfo?.title.orEmpty() },
                channelId = oldInfo?.channelId,
                channelName = current.channelName.ifBlank { oldInfo?.author.orEmpty() },
                thumbnailUrl = current.thumbnailUrl ?: oldInfo?.thumbnailUrl,
                durationSeconds = oldInfo?.lengthSeconds,
                durationText = oldInfo?.lengthSeconds?.takeIf { it > 0 }?.let(::formatYoutubeDuration),
            )
            if (previousVideos.lastOrNull()?.id != snapshot.id) {
                previousVideos.addLast(snapshot)
                while (previousVideos.size > 20) previousVideos.removeFirst()
            }
        }
        switchJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    loading = true,
                    error = null,
                    relatedLoading = true,
                    relatedError = null,
                    related = emptyList(),
                )
            }
            try {
                val oldInfo = current.info
                val store = prefs
                if (store != null && oldInfo != null) {
                    val durationMs = YoutubePlaybackBridge.durationMs
                    if (durationMs > 0L) {
                        val oldVideo = YoutubeVideo(
                            id = current.videoId,
                            title = current.title.ifBlank { oldInfo.title },
                            channelId = oldInfo.channelId,
                            channelName = current.channelName.ifBlank { oldInfo.author },
                            thumbnailUrl = current.thumbnailUrl ?: oldInfo.thumbnailUrl,
                            durationSeconds = oldInfo.lengthSeconds,
                            durationText = oldInfo.lengthSeconds.takeIf { it > 0 }?.let(::formatYoutubeDuration),
                        )
                        runCatching {
                            store.recordWatch(
                                oldVideo,
                                YoutubePlaybackBridge.positionMs,
                                durationMs,
                            )
                        }
                    }
                }
                val info = resolveInfo(video.id, freshSession = false)
                val playback = info.playback(current.selectedHeight, current.audioOnly)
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
                        loading = false,
                        error = null,
                        startPositionMs = 0L,
                    )
                }
                YoutubePlaybackBridge.updateMeta(nextTitle, nextChannel)
                val key = "${playback.videoUrl}|${playback.audioUrl}|${playback.hlsUrl}|" +
                    "${_state.value.reloadToken}"
                YoutubePlaybackBridge.switchTo(playback, key)
                loadRelatedFor(video.id, nextTitle)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        relatedLoading = false,
                        error = e.message ?: "Could not load this video",
                    )
                }
            }
        }
    }

    /**
     * Persists playback position (throttled, plus forced saves on stop/dispose). Local only —
     * this is what feeds Continue Watching and Recent, independent of any account.
     */
    fun recordProgress(positionMs: Long, durationMs: Long, force: Boolean = false) {
        val store = prefs ?: return
        val current = _state.value
        val info = current.info ?: return
        if (durationMs <= 0L) return
        val now = System.currentTimeMillis()
        if (!force && lastSavedPositionMs >= 0L && now - lastSavedAtMs < PROGRESS_SAVE_INTERVAL_MS) {
            return
        }
        if (!force && lastSavedPositionMs == positionMs) return
        lastSavedPositionMs = positionMs
        lastSavedAtMs = now
        val durationSeconds = (durationMs / 1000L).toInt()
        val video = YoutubeVideo(
            id = current.videoId,
            title = info.title.ifBlank { current.title },
            channelId = info.channelId,
            channelName = info.author.ifBlank { current.channelName },
            thumbnailUrl = info.thumbnailUrl ?: current.thumbnailUrl,
            durationSeconds = durationSeconds,
            durationText = formatYoutubeDuration(durationSeconds),
        )
        viewModelScope.launch {
            runCatching { store.recordWatch(video, positionMs, durationMs) }
        }
    }

    fun retry() {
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
        _state.update { current ->
            val info = current.info ?: return@update current.copy(audioOnly = !current.audioOnly)
            val nextAudioOnly = !current.audioOnly
            val playback = info.playback(current.selectedHeight, nextAudioOnly) ?: return@update current
            current.copy(audioOnly = nextAudioOnly, playback = playback)
        }
    }

    private companion object {
        const val PROGRESS_SAVE_INTERVAL_MS = 5_000L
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
        )
    }
}
