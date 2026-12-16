package com.animo.app.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.ui.UiState
import com.animo.app.ui.common.pickAudio
import com.animo.app.ui.common.supportsAudio
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class PlayerUiModel(
    val anime: Anime,
    val episode: Episode,
    val episodes: List<Episode>,
    val index: Int,
    val audio: AudioTrack,
    val startPositionMs: Long,
    val reloadToken: Int,
    val errorMessage: String? = null,
    /** Server the viewer picked; `null` = auto (primary first, alternative on failure). */
    val server: StreamServer? = null,
    /** Language id on that server (`sub`, `dub`, `hi`, `en`, …), `null` = server default. */
    val languageId: String? = null,
    /** Every server and the languages it offers for this episode, filled as the probe answers. */
    val servers: List<ServerOption> = emptyList(),
) {
    val hasSub: Boolean get() = !episode.subUrl.isNullOrBlank()
    val hasDub: Boolean get() = !episode.dubUrl.isNullOrBlank()
    val canSwitchAudio: Boolean get() = hasSub && hasDub
    /**
     * The language row that should read as selected when the viewer has not chosen one explicitly:
     * the primary names its languages "sub"/"dub", a Hindi row just has "hi", and the multi-language
     * server has ISO codes. One derivation, used by both the chip and the server pane.
     */
    val displayedLanguageId: String?
        get() = displayedLanguageIdFor(server)

    /**
     * The language row to mark selected on [actualServer] — the server that really produced the
     * playing stream, which can differ from the requested one after a fallback (BD-33). An explicit
     * [languageId] is only trusted when that server's row still offers it.
     */
    fun displayedLanguageIdFor(actualServer: StreamServer?): String? {
        val number = (actualServer ?: server ?: StreamServer.PRIMARY).number
        val row = servers.firstOrNull { it.server.number == number }
        languageId?.let { explicit ->
            if (row == null || row.languages.any { it.id == explicit }) return explicit
        }
        if (row == null) return null
        val audioId = if (audio == AudioTrack.DUB) "dub" else "sub"
        return row.languages.firstOrNull { it.id == audioId }?.id
            ?: row.languages.firstOrNull { it.id == "hi" && audio == AudioTrack.DUB }?.id
            ?: row.languages.firstOrNull()?.id
    }

    val hasNext: Boolean get() = index >= 0 && index < episodes.lastIndex
    val hasPrevious: Boolean get() = index > 0
    val nextEpisode: Episode? get() = episodes.getOrNull(index + 1)
    val previousEpisode: Episode? get() = episodes.getOrNull(index - 1)
}

fun playerViewModelFactory(
    animeId: Int,
    episodeId: Long,
    audio: AudioTrack,
    animeRepository: AnimeRepository,
    streamRepository: StreamRepository,
): ViewModelProvider.Factory = viewModelFactory {
    initializer { PlayerScreenViewModel(animeId, episodeId, audio, animeRepository, streamRepository) }
}

class PlayerScreenViewModel(
    private val animeId: Int,
    private val requestedEpisodeId: Long,
    private val requestedAudio: AudioTrack,
    private val repository: AnimeRepository,
    private val streamRepository: StreamRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<UiState<PlayerUiModel>>(UiState.Loading)
    val state: StateFlow<UiState<PlayerUiModel>> = _state.asStateFlow()

    private var anime: Anime? = null
    private var episodes: List<Episode> = emptyList()
    private var opening = false

    private var lastPositionMs = 0L
    private var lastDurationMs = 0L
    private var lastSavedAtMs = 0L

    init {
        viewModelScope.launch {
            combine(
                repository.observeAnime(animeId),
                repository.observeEpisodes(animeId),
            ) { anime, episodes -> anime to episodes }
                .collect { (loadedAnime, loadedEpisodes) ->
                    val sorted = loadedEpisodes.sortedBy { it.number }
                    episodes = sorted
                    if (loadedAnime == null) {
                        _state.value = UiState.Error(NOT_IN_CATALOG)
                        return@collect
                    }
                    anime = loadedAnime

                    val current = (_state.value as? UiState.Content)?.data
                    if (current == null) {
                        val target = sorted.firstOrNull { it.id == requestedEpisodeId } ?: sorted.firstOrNull()
                        if (target == null) {
                            _state.value = UiState.Error(NO_EPISODES)
                        } else {
                            open(target, requestedAudio, reloadToken = 0, startPositionMs = null)
                        }
                    } else {
                        // Room emitted a newer episode row (or the list grew): refresh in place
                        // without restarting playback.
                        val refreshed = sorted.firstOrNull { it.id == current.episode.id } ?: current.episode
                        val newIndex = sorted.indexOfFirst { it.id == refreshed.id }
                        if (refreshed != current.episode || newIndex != current.index || sorted != current.episodes) {
                            _state.value = UiState.Content(
                                current.copy(
                                    episode = refreshed,
                                    episodes = sorted,
                                    index = if (newIndex >= 0) newIndex else current.index,
                                ),
                            )
                        }
                    }
                }
        }
    }

    /** Resolves the stream for whatever is currently on screen. Called by the Media3 host. */
    suspend fun resolveStream(): Result<PlayableStream> {
        val current = (_state.value as? UiState.Content)?.data
            ?: return Result.failure(IllegalStateException("player is not ready"))
        return streamRepository.resolve(
            animeId = animeId,
            episode = current.episode,
            audio = current.audio,
            server = current.server,
            languageId = current.languageId,
        )
    }

    /**
     * Automatic 403/410 recovery: the repository caches are only invalidated by an explicit Retry
     * today, so calling [resolveStream] here returned the same dead master URL for up to 15 minutes
     * (BD-01). Drop every cache layer first, then resolve for real.
     */
    suspend fun reResolveStream(): Result<PlayableStream> {
        val current = (_state.value as? UiState.Content)?.data
            ?: return Result.failure(IllegalStateException("player is not ready"))
        streamRepository.invalidate(current.episode.id)
        return streamRepository.resolve(
            animeId = animeId,
            episode = current.episode,
            audio = current.audio,
            server = current.server,
            languageId = current.languageId,
        )
    }

    fun next() {
        val current = current() ?: return
        current.nextEpisode?.let {
            open(
                it,
                current.audio,
                reloadToken = 0,
                startPositionMs = null,
                server = current.server,
                languageId = current.languageId,
            )
        }
    }

    fun previous() {
        val current = current() ?: return
        current.previousEpisode?.let {
            open(
                it,
                current.audio,
                reloadToken = 0,
                startPositionMs = null,
                server = current.server,
                languageId = current.languageId,
            )
        }
    }

    /**
     * Jump to another episode from the in-player drawer. Uses the resume position the repository
     * stored for that episode, and keeps the current audio preference.
     */
    fun selectEpisode(episode: Episode) {
        val current = current() ?: return
        if (episode.id == current.episode.id) return
        open(
            episode,
            current.audio,
            reloadToken = 0,
            startPositionMs = null,
            server = current.server,
            languageId = current.languageId,
        )
    }

    /** The track the player is on, or null before anything is open. */
    fun playingAudio(): AudioTrack? = current()?.audio

    /**
     * Switches SUB/DUB on the episode that is already playing, from the resume position.
     *
     * Returns false when this episode has no such track, so the caller can keep its chip on what is
     * really on screen instead of promising a track the player cannot start.
     */
    fun selectAudio(audio: AudioTrack): Boolean {
        val current = current() ?: return false
        if (audio == current.audio) return true
        if (!current.episode.supportsAudio(audio)) return false
        open(
            episode = current.episode,
            preferredAudio = audio,
            reloadToken = current.reloadToken + 1,
            startPositionMs = resumePosition(current.startPositionMs),
            // Keep the server the viewer picked; the language id named the track just left.
            server = current.server,
            languageId = null,
        )
        return true
    }

    fun retry() {
        val current = current() ?: return
        viewModelScope.launch {
            streamRepository.invalidate(current.episode.id)
            _state.value = UiState.Content(
                current.copy(
                    errorMessage = null,
                    reloadToken = current.reloadToken + 1,
                    startPositionMs = resumePosition(current.startPositionMs),
                ),
            )
        }
    }

    fun onPlaybackError(error: Throwable) {
        val current = current() ?: return
        _state.value = UiState.Content(
            current.copy(errorMessage = error.message ?: error::class.simpleName ?: "playback error"),
        )
    }

    /** The player became READY again (or was re-resolved): the old error card is stale (BD-08). */
    fun clearError() {
        val current = current() ?: return
        if (current.errorMessage == null) return
        _state.value = UiState.Content(current.copy(errorMessage = null))
    }

    fun onProgress(positionMs: Long, durationMs: Long) {
        lastPositionMs = positionMs
        lastDurationMs = durationMs
        if (durationMs <= 0L) return
        val current = current() ?: return
        val now = System.currentTimeMillis()
        if (now - lastSavedAtMs < SAVE_INTERVAL_MS) return
        lastSavedAtMs = now
        viewModelScope.launch {
            repository.saveProgress(animeId, current.episode.id, positionMs, durationMs)
        }
    }

    /** Called when the player leaves composition: persists the last known position even mid-tick. */
    fun flushProgress() {
        val current = current() ?: return
        val position = lastPositionMs
        val duration = lastDurationMs
        if (position <= 0L || duration <= 0L) return
        lastSavedAtMs = System.currentTimeMillis()
        viewModelScope.launch(NonCancellable) {
            repository.saveProgress(animeId, current.episode.id, position, duration)
        }
    }

    private fun current(): PlayerUiModel? = (_state.value as? UiState.Content)?.data

    private fun open(
        episode: Episode,
        preferredAudio: AudioTrack,
        reloadToken: Int,
        startPositionMs: Long?,
        server: StreamServer? = null,
        languageId: String? = null,
    ) {
        val loadedAnime = anime ?: return
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                val position = startPositionMs ?: runCatching { repository.progressFor(episode.id) }
                    .getOrDefault(0L)
                val index = episodes.indexOfFirst { it.id == episode.id }
                val (audio, language) = openedTrack(episode, preferredAudio, languageId)
                _state.value = UiState.Content(
                    PlayerUiModel(
                        anime = loadedAnime,
                        episode = episode,
                        episodes = episodes,
                        index = if (index >= 0) index else 0,
                        audio = audio,
                        startPositionMs = if (position > MIN_RESUME_MS) position else 0L,
                        reloadToken = reloadToken,
                        server = server,
                        languageId = language,
                    ),
                )
                // The primary answers instantly; the alternative costs one probe. Filling it in
                // afterwards keeps the player start fast and the server list honest.
                refreshServers(episode, reloadToken, server, language)
            } finally {
                opening = false
            }
        }
    }

    private fun refreshServers(
        episode: Episode,
        reloadToken: Int,
        server: StreamServer?,
        languageId: String?,
    ) {
        viewModelScope.launch {
            val options = runCatching { streamRepository.serverOptions(animeId, episode) }
                .getOrDefault(emptyList())
            if (options.isEmpty()) return@launch

            val current = current() ?: return@launch
            if (current.episode.id != episode.id || current.reloadToken != reloadToken) return@launch
            _state.value = UiState.Content(
                current.copy(servers = options, server = server, languageId = languageId),
            )
        }
    }

    /**
     * The server chip in the player: pick a server and one of the languages it offers.
     *
     * Changing either re-resolves from the resume position, so the switch keeps the timestamp the
     * viewer was at.
     */
    fun selectLanguage(server: StreamServer, languageId: String) {
        val current = current() ?: return
        val language = current.servers
            .firstOrNull { it.server == server }
            ?.languages
            ?.firstOrNull { it.id == languageId }
            ?: return

        open(
            episode = current.episode,
            preferredAudio = language.audio,
            reloadToken = current.reloadToken + 1,
            startPositionMs = resumePosition(current.startPositionMs),
            server = server,
            languageId = languageId,
        )
    }

    private fun resumePosition(fallback: Long): Long =
        if (lastPositionMs > MIN_RESUME_MS) lastPositionMs else fallback

    private companion object {
        const val MIN_RESUME_MS = 5_000L
        const val SAVE_INTERVAL_MS = 5_000L
        const val NOT_IN_CATALOG = "series not in the local catalog (not synced yet)"
        const val NO_EPISODES = "this series has no episodes yet"
    }
}

/**
 * The language id worth carrying onto a new episode.
 *
 * A language id belongs to one episode's server row, so moving to the next episode with "dub" still
 * attached asks the server for a track that episode may not have — the switch then either fails or
 * comes back in the wrong language. When the track is not there, the id goes with it and the
 * resolver picks from the audio alone.
 */
internal fun carriedLanguageId(
    languageId: String?,
    requested: AudioTrack,
    resolved: AudioTrack,
): String? = languageId.takeIf { resolved == requested }

/**
 * The audio + language an episode opens with.
 *
 * Only the catalogue's own `sub` / `dub` names can be validated against `episode.dubUrl`; the
 * multi-language servers (Server 2/4) name languages by ISO code (`hi`, `en`, `ta`, …) and carry a
 * DUB audio enum that `pickAudio` would downgrade to SUB when the catalogue row has no `dubUrl`,
 * dropping the explicit language in [carriedLanguageId]. Such an explicit server-language choice is
 * kept verbatim; the no-language/catalogue path keeps the existing fallback behaviour.
 */
internal fun openedTrack(
    episode: Episode,
    preferredAudio: AudioTrack,
    languageId: String?,
): Pair<AudioTrack, String?> {
    if (languageId != null && languageId != "sub" && languageId != "dub") {
        return preferredAudio to languageId
    }
    val audio = episode.pickAudio(preferredAudio)
    return audio to carriedLanguageId(languageId, preferredAudio, audio)
}
