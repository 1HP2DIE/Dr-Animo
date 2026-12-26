package com.animo.app.domain.model

/**
 * One playable backend for the current episode.
 *
 * The app has more than one way to obtain a stream, and they are not interchangeable: a server can
 * be down, or carry a different set of languages. Presenting them as numbered servers keeps the
 * player honest — the user picks a server when they want a language, and playback falls through to
 * the next one when a server fails.
 */
enum class StreamServer(val number: Int) {
    /** The embed chain the catalogue itself links to. */
    PRIMARY(1),

    /** The multi-language alternative, keyed by AniList id. */
    ALTERNATIVE(2),

    /** File mirror keyed by AniList id: one multi-audio file per episode, with chapters. */
    MIRROR(3),

    /** Direct-file archive found by title: per-quality files, its own sub/dub split. */
    ARCHIVE(4),

    /** Castle (hlowb) API: multi-audio, encrypted JSON, signed HLS URL per language. */
    CASTLE(5),

    /** NetMirror TV API: OTP session token, per-platform catalog, multi-audio HLS master. */
    NETMIRROR(6),

    /** MovieBox H5 BFF: guest JWT, per-language dub subjects, signed progressive MP4. */
    MOVIEBOX(7),

    /** VidSync R2 manifests + shard workers: Anime catalogue, keyed by AniList id. */
    VIDSYNC(8),

    /** VidZee streams API: TMDB-keyed movie/TV, unencrypted HLS. */
    VIDZEE(9),

    /** VidNest encrypted stream API: TMDB movie/TV and AniList anime servers. */
    VIDNEST(10),

    /** Vidly player API: TMDB movie/TV and AniList anime, encrypted sources payload. */
    VIDLY(11),

    /** VixSrc TMDB-keyed movie/TV: API embed token + HLS master with per-language audio. */
    VIXSRC(12),

    /** ReAnime servers: AniList-keyed sub/dub files, looked up by id or title. */
    REANIME(13),

    /** AnimEgg: per-quality direct files, found by title with explicit sub/dub pages. */
    ANIMEGG(14),

    /** AniZone: multi-audio HLS playlist keyed by its own slug, found by title. */
    ANIZONE(15);

    /**
     * User-facing server name. Branded names for the MovieLink fallbacks (their chip says
     * "Castle"/"NetMirror" rather than a bare number); the original four keep "Server N" because
     * every existing note and screen already calls them that.
     */
    val label: String get() = when (this) {
        CASTLE -> "Castle"
        NETMIRROR -> "NetMirror"
        MOVIEBOX -> "MovieBox"
        VIDSYNC -> "VidSync"
        VIDZEE -> "VidZee"
        VIDNEST -> "VidNest"
        VIDLY -> "Vidly"
        VIXSRC -> "VixSrc"
        REANIME -> "ReAnime"
        ANIMEGG -> "AnimEgg"
        ANIZONE -> "AniZone"
        else -> "Server $number"
    }

    companion object {
        fun fromNumber(number: Int): StreamServer? = entries.firstOrNull { it.number == number }
    }
}

/**
 * One selectable language on one server.
 *
 * [id] is what the server wants (`sub`/`dub` for the primary, an ISO code such as `hi` for the
 * alternative). [audio] is only used by the primary to pick which embed URL to resolve; the
 * alternative encodes the language in the request itself.
 */
data class ServerLanguage(
    val id: String,
    val label: String,
    val audio: AudioTrack,
    val languageCode: String? = null,
)

/** A server plus the languages it actually offers for this episode. */
data class ServerOption(
    val server: StreamServer,
    val languages: List<ServerLanguage> = emptyList(),
    /** True once a probe has answered; an unprobed server is shown as "checking". */
    val probed: Boolean = false,
    val reachable: Boolean = true,
) {
    val isUsable: Boolean get() = languages.isNotEmpty()
}
