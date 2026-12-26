package com.animo.app.ui.youtube

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.youtube.YoutubeChannel
import com.animo.app.youtube.YoutubeClient
import com.animo.app.youtube.YoutubeException
import com.animo.app.youtube.YoutubePlayback
import com.animo.app.youtube.YoutubePreferences
import com.animo.app.youtube.YoutubeQuality
import com.animo.app.youtube.YoutubeStreamInfo
import com.animo.app.youtube.YoutubeVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class YoutubeTab { VIDEOS, MUSIC, CHANNELS }

data class YoutubeUiState(
    val tab: YoutubeTab = YoutubeTab.VIDEOS,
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
)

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

    init {
        viewModelScope.launch {
            prefs.channels.collect { list -> _state.update { it.copy(channels = list) } }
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
                results = emptyList(),
                channelHits = emptyList(),
                searched = false,
                searching = false,
                error = null,
                addMessage = null,
                addError = null,
            )
        }
    }

    /** Typing triggers a debounced search; a blank query clears the list instead of searching. */
    fun onQueryChange(value: String) {
        _state.update { it.copy(query = value) }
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

    fun search() {
        val current = _state.value
        if (current.query.isBlank()) return
        searchJob?.cancel()
        val tab = current.tab
        val query = current.query
        searchJob = viewModelScope.launch { runSearch(tab, query) }
    }

    private suspend fun runSearch(tab: YoutubeTab, query: String) {
        val seq = ++searchSeq
        _state.update { it.copy(searching = true, searched = true, error = null) }
        val videos: List<YoutubeVideo>?
        val channels: List<YoutubeChannel>?
        try {
            when (tab) {
                YoutubeTab.VIDEOS -> {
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
) {
    val qualities: List<YoutubeQuality> get() = info?.qualities.orEmpty()
    val activeQuality: YoutubeQuality?
        get() = qualities.firstOrNull { it.height == selectedHeight } ?: info?.defaultQuality()
}

class YoutubePlayerViewModel(
    private val client: YoutubeClient,
    private val webFallback: (suspend (String) -> YoutubeStreamInfo?)?,
    private val videoId: String,
    audioOnly: Boolean,
    titleHint: String,
    channelHint: String,
) : ViewModel() {

    private val _state = MutableStateFlow(
        YoutubePlayerUiState(
            videoId = videoId,
            title = titleHint,
            channelName = channelHint,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            audioOnly = audioOnly,
        ),
    )
    val state: StateFlow<YoutubePlayerUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load(freshSession: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val info = resolveInfo(freshSession)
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
     * fallback captures the web player's signed streams. The API error is kept when both fail.
     */
    private suspend fun resolveInfo(freshSession: Boolean): YoutubeStreamInfo {
        val primary = runCatching { client.playerInfo(videoId, freshSession) }
        primary.getOrNull()?.let { info ->
            val hasPlayable = info.formats.isNotEmpty() &&
                info.playback(null, audioOnly = false) != null
            if (hasPlayable) return info
        }
        val fallback = webFallback?.let { resolver ->
            runCatching { resolver(videoId) }.getOrNull()
        }
        if (fallback != null && fallback.formats.isNotEmpty()) return fallback
        primary.getOrThrow()
        return primary.getOrElse { throw YoutubeException("No playable stream for this video") }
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
}

fun youtubePlayerViewModelFactory(
    client: YoutubeClient,
    webFallback: (suspend (String) -> YoutubeStreamInfo?)?,
    videoId: String,
    audioOnly: Boolean,
    title: String,
    channel: String,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { YoutubePlayerViewModel(client, webFallback, videoId, audioOnly, title, channel) }
}
