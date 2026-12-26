package com.animo.app.data.repo

import com.animo.app.domain.model.CatalogIds

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.Episode
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerOption
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.StreamRepository

/**
 * Sends a playback request to the right backend.
 *
 * The split is the **sign of the anime id** — the same rule the catalogue uses (`Anime.isHindi`):
 * original-catalogue rows are positive, Hindi-dub rows are negative. One rule, three consumers
 * (browse filter, episode loader, resolver), so there is no flag that can disagree with itself.
 *
 * The Hindi delegate is a provider lambda because the Hindi layer is wired by [com.animo.app.di.ServiceLocator]
 * after the app starts; when it is missing, playback fails with a normal `Result.failure` instead of
 * a crash, exactly like the unavailable original resolver.
 */
class RoutingStreamRepository(
    private val original: StreamRepository,
    private val hindi: () -> StreamRepository?,
    /**
     * The second catalogue's backend (its own band, below Hindi). Lazy for the same reason as
     * [hindi]: the container registers it after this object is built.
     */
    private val movieLink: () -> StreamRepository? = { null },
    /** The Cinemeta catalogue's backend (its own band, below MovieLink). Lazy like the others. */
    private val cinemeta: () -> StreamRepository? = { null },
    /** The KissKH drama catalogue's backend (catalogue only: resolves to a typed "no source"). */
    private val kisskh: () -> StreamRepository? = { null },
) : StreamRepository {

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
    ): Result<PlayableStream> {
        if (animeId >= 0) return original.resolve(animeId, episode, audio)
        if (CatalogIds.isAnivoFlix(animeId)) {
            return CatalogueOnlyStreamRepository.resolve(animeId, episode, audio)
        }

        val delegate = delegateFor(animeId)
        return delegate.resolve(animeId, episode, audio)
    }

    /** Server choice only exists on the original catalogue; Hindi rows keep their own resolver. */
    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
        server: StreamServer?,
        languageId: String?,
    ): Result<PlayableStream> {
        if (animeId >= 0) return original.resolve(animeId, episode, audio, server, languageId)
        if (CatalogIds.isAnivoFlix(animeId)) {
            return CatalogueOnlyStreamRepository.resolve(
                animeId,
                episode,
                audio,
                server,
                languageId,
            )
        }

        val delegate = delegateFor(animeId)
        return delegate.resolve(animeId, episode, audio, server, languageId)
    }

    /**
     * Whose backend owns [animeId].
     *
     * Two negative bands are not enough any more: the second catalogue sits below both, and sending
     * its ids to the Hindi resolver would fail with "not available in this build" for every title.
     */
    private fun delegateFor(animeId: Int): StreamRepository {
        val isCinemeta = CatalogIds.isCinemeta(animeId)
        val isMovieLink = CatalogIds.isMovieLink(animeId)
        val isKisskh = CatalogIds.isKisskh(animeId)
        val delegate = when {
            isCinemeta -> cinemeta()
            isMovieLink -> movieLink()
            isKisskh -> kisskh()
            else -> hindi()
        }
        if (delegate == null) {
            throw IllegalStateException(
                when {
                    isCinemeta -> "Cinemeta"
                    isMovieLink -> "MovieLink"
                    isKisskh -> "KissKH"
                    else -> "Hindi"
                } + " playback is not available in this build (id $animeId)",
            )
        }
        return delegate
    }

    /** Each backend knows its own servers: the original has two, a Hindi row has only its own. */
    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> =
        when {
            animeId >= 0 -> original.serverOptions(animeId, episode)
            CatalogIds.isAnivoFlix(animeId) -> emptyList()
            CatalogIds.isCinemeta(animeId) -> cinemeta()?.serverOptions(animeId, episode).orEmpty()
            CatalogIds.isMovieLink(animeId) -> movieLink()?.serverOptions(animeId, episode).orEmpty()
            CatalogIds.isKisskh(animeId) -> kisskh()?.serverOptions(animeId, episode).orEmpty()
            else -> hindi()?.serverOptions(animeId, episode).orEmpty()
        }

    /**
     * Beats both caches: the id spaces never overlap, so a blind two-sided invalidate is cheaper than
     * asking the delegates whether they own it.
     */
    override suspend fun invalidate(episodeId: Long) {
        original.invalidate(episodeId)
        hindi()?.invalidate(episodeId)
        movieLink()?.invalidate(episodeId)
        cinemeta()?.invalidate(episodeId)
        kisskh()?.invalidate(episodeId)
    }
}

/** Shown when a catalogue-only row is opened without a playback path wired in this build. */
const val CATALOGUE_ONLY_NO_SOURCE = "No playable source for this episode"

/**
 * Catalogue-only backend: an id band whose catalogue syncs but whose provider publishes no
 * non-cryptic playable stream in this build. Every resolve fails with the standard no-source
 * error instead of falling through to another catalogue's resolver or crashing.
 */
private object CatalogueOnlyStreamRepository : StreamRepository {

    override suspend fun resolve(
        animeId: Int,
        episode: Episode,
        audio: AudioTrack,
    ): Result<PlayableStream> = Result.failure(
        com.animo.app.player.ResolveException.NotFound(CATALOGUE_ONLY_NO_SOURCE),
    )

    override suspend fun serverOptions(animeId: Int, episode: Episode): List<ServerOption> = emptyList()

    override suspend fun invalidate(episodeId: Long) = Unit
}
