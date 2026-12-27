package com.animo.app

import android.app.Application
import com.animo.app.data.hindi.HindiCatalogImpl
import com.animo.app.data.hindi.HindiStreamRepositoryImpl
import com.animo.app.data.hindi.RareAnimesProvider
import com.animo.app.data.hindi.ToonoProvider
import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixClient
import com.animo.app.data.remote.provider.cinemeta.CinemetaClient
import com.animo.app.data.remote.provider.kisskh.KisskhClient
import com.animo.app.data.remote.provider.movielink.MovieLinkProvider
import com.animo.app.data.sync.SyncScheduler
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.player.MegaplayStreamResolver
import com.animo.app.player.castle.CastleSource
import com.animo.app.player.movielink.MovieLinkStreamResolver
import com.animo.app.player.moviebox.MovieBoxSource
import com.animo.app.player.netmirror.NetMirrorSource
import com.animo.app.player.tmdb.TmdbResolver
import com.animo.app.player.vidly.VidlySource
import com.animo.app.player.vidnest.VidnestSource
import com.animo.app.player.vidzee.VidzeeSource
import com.animo.app.player.vixsrc.VixSrcSource
import com.animo.app.provider.ProviderKey
import com.animo.app.provider.ProviderVault

/**
 * Process entry point. Order matters:
 *
 * 1. install the container (everything else calls into it),
 * 2. schedule the nightly catalog sync (idempotent, `KEEP`),
 * 3. nothing else — no eager network, no eager DB open. The first screen decides what it needs, and
 *    "cache or crash" means an empty catalog is a valid, renderable state.
 */
class AnimoApp : Application() {

    override fun onCreate() {
        super.onCreate()

        ServiceLocator.install(this)
        AppLog.i("Animo ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) starting")

        // Deterministic resolver wiring (skips the reflective lookup in ServiceLocator).
        ServiceLocator.registerStreamResolver(
            MegaplayStreamResolver(client = ServiceLocator.httpClient),
        )

        // Shared TMDB lookup + fallback stream servers. Built before the catalogues so both the
        // MovieLink catalogue and the Cinemeta catalogue can use the same server list. The lookup
        // is memoised, so resolving the same title twice (once per source) costs one upstream chain.
        val tmdb: TmdbResolver by lazy {
            TmdbResolver(client = ServiceLocator.httpClient, log = AppLog::d)
        }
        val fallbacks = buildFallbackSources(tmdb)

        // Second catalogue source. Both host slots are optional: when either is missing the provider
        // is not registered at all, so the chain stays at P0 and start-up never throws.
        val movieLinkIndex = ProviderVault.optionalUrl(ProviderKey.MOVIELINK_INDEX_HOST)
        val movieLinkReferer = ProviderVault.optionalUrl(ProviderKey.MOVIELINK_WATCH_REFERER)
        if (movieLinkIndex != null && movieLinkReferer != null) {
            val movieLinkResolver = MovieLinkStreamResolver(
                client = ServiceLocator.httpClient,
                watchReferer = movieLinkReferer,
                userAgent = ProviderVault.optionalUrl(ProviderKey.MOVIELINK_AVATAR_UA)
                    ?: HttpClientFactory.UA_DESKTOP,
            )
            val provider = MovieLinkProvider(
                client = ServiceLocator.httpClient,
                indexHost = movieLinkIndex,
                resolverProvider = { movieLinkResolver },
            )
            ServiceLocator.registerProvider(provider)
            ServiceLocator.registerMovieLink(provider, movieLinkResolver, fallbacks)
        } else {
            AppLog.w(
                "catalogue provider skipped: slots " +
                    "${ProviderKey.MOVIELINK_INDEX_HOST.slot}/" +
                    "${ProviderKey.MOVIELINK_WATCH_REFERER.slot} not provisioned",
            )
        }

        // Third catalogue: Cinemeta (keyless TMDB-keyed movie/TV metadata). Needs no vault slot, so
        // it is always registered; its stream backends are the shared fallback servers above.
        ServiceLocator.registerCinemeta(
            client = CinemetaClient(client = ServiceLocator.httpClient, log = AppLog::d),
            fallbacks = fallbacks,
        )

        // Fourth catalogue: KissKH drama listing (keyless, catalogue only; playback has no native
        // source yet and resolves to a typed "no source" failure).
        ServiceLocator.registerKisskh(
            client = KisskhClient(client = ServiceLocator.httpClient, log = AppLog::d),
        )

        // Fifth catalogue: AnivoFlix (Hindi movies/dramas). Catalogue, seasons and episodes come
        // from the Firestore WebChannel; playback resolves each episode's embed link through its
        // player session. Both vault slots are optional, so a build without them simply has no
        // AnivoFlix catalogue instead of crashing at startup.
        val anivoFlixProject = ProviderVault.optionalUrl(ProviderKey.ANIVOFLIX_PROJECT)?.trim().orEmpty()
        val anivoFlixKey = ProviderVault.optionalUrl(ProviderKey.ANIVOFLIX_API_KEY)?.trim().orEmpty()
        if (anivoFlixProject.isNotEmpty() && anivoFlixKey.isNotEmpty()) {
            ServiceLocator.registerAnivoFlix(
                AnivoFlixClient(
                    client = ServiceLocator.httpClient,
                    project = { anivoFlixProject },
                    apiKey = { anivoFlixKey },
                    log = AppLog::d,
                ),
            )
        } else {
            AppLog.w(
                "AnivoFlix catalogue skipped: slots ${ProviderKey.ANIVOFLIX_PROJECT.slot}/" +
                    "${ProviderKey.ANIVOFLIX_API_KEY.slot} not provisioned",
            )
        }

        // Hindi sources: two providers, one catalogue, one resolver. Registered rather than built by
        // the container so every Hindi path degrades to a readable failure if it is missing.
        val hindiHttp = ServiceLocator.httpClient
        val toono = ToonoProvider(hindiHttp)
        val rareAnimes = RareAnimesProvider(hindiHttp)
        ServiceLocator.registerHindiCatalog(
            HindiCatalogImpl(
                animeDao = ServiceLocator.animeDao,
                episodeDao = ServiceLocator.episodeDao,
                toono = toono,
                rareAnimes = rareAnimes,
                log = AppLog::d,
            ),
        )
        ServiceLocator.registerHindiStreamRepository(
            HindiStreamRepositoryImpl(
                http = hindiHttp,
                toono = toono,
                rareAnimes = rareAnimes,
                log = AppLog::d,
            ),
        )

        SyncScheduler.ensureScheduled(this)
        SyncScheduler.syncAiredSoon(this)
    }
    /**
     * The numbered fallback stream servers shared by the MovieLink and Cinemeta catalogues.
     *
     * Each is enabled only when its vault slots are provisioned; a missing slot disables that
     * source cleanly instead of crashing startup. Order is the try order: Castle, NetMirror,
     * MovieBox, VidZee, VidNest, Vidly, VixSrc.
     */
    private fun buildFallbackSources(tmdb: TmdbResolver): List<FallbackStreamSource> {
        val castleHost = ProviderVault.optionalUrl(ProviderKey.CASTLE_API)?.trim()?.takeIf { it.isNotEmpty() }
        val netMirrorApi = ProviderVault.optionalUrl(ProviderKey.NETMIRROR_API)?.trim()?.takeIf { it.isNotEmpty() }
        val netMirrorReferer = ProviderVault.optionalUrl(ProviderKey.NETMIRROR_REFERER)?.trim()?.takeIf { it.isNotEmpty() }
        val movieBoxApi = ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_API)?.trim()?.takeIf { it.isNotEmpty() }
        val movieBoxHost = ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_HOST)?.trim()?.takeIf { it.isNotEmpty() }
        val movieBoxReferer = ProviderVault.optionalUrl(ProviderKey.MOVIEBOX_REFERER)?.trim()?.takeIf { it.isNotEmpty() }
        val vidzeeCore = ProviderVault.optionalUrl(ProviderKey.VIDZEE_CORE)?.trim()?.takeIf { it.isNotEmpty() }
        val vidnestApi = ProviderVault.optionalUrl(ProviderKey.VIDNEST_API)?.trim()?.takeIf { it.isNotEmpty() }
        val vidnestKey = ProviderVault.optionalUrl(ProviderKey.VIDNEST_KEY)?.trim()?.takeIf { it.isNotEmpty() }
        val vidlyHost = ProviderVault.optionalUrl(ProviderKey.VIDLY_HOST)?.trim()?.takeIf { it.isNotEmpty() }
        val vixSrcHost = ProviderVault.optionalUrl(ProviderKey.VIXSRC_HOST)?.trim()?.takeIf { it.isNotEmpty() }

        return buildList {
            if (castleHost != null) {
                add(CastleSource(client = ServiceLocator.httpClient, api = { castleHost }, log = AppLog::d))
            }
            if (netMirrorApi != null && netMirrorReferer != null) {
                add(
                    NetMirrorSource(
                        client = ServiceLocator.httpClient,
                        api = { netMirrorApi },
                        referer = { netMirrorReferer },
                        log = AppLog::d,
                    ),
                )
            } else if (netMirrorApi != null || netMirrorReferer != null) {
                AppLog.w(
                    "NetMirror fallback skipped: slots ${ProviderKey.NETMIRROR_API.slot}/" +
                        "${ProviderKey.NETMIRROR_REFERER.slot} must both be provisioned",
                )
            }
            if (movieBoxApi != null && movieBoxHost != null && movieBoxReferer != null) {
                add(
                    MovieBoxSource(
                        api = { movieBoxApi },
                        host = { movieBoxHost },
                        referer = { movieBoxReferer },
                        log = AppLog::d,
                    ),
                )
            } else if (movieBoxApi != null || movieBoxHost != null || movieBoxReferer != null) {
                AppLog.w(
                    "MovieBox fallback skipped: slots ${ProviderKey.MOVIEBOX_API.slot}/" +
                        "${ProviderKey.MOVIEBOX_HOST.slot}/${ProviderKey.MOVIEBOX_REFERER.slot} " +
                        "must all be provisioned",
                )
            }
            if (vidzeeCore != null) {
                add(
                    VidzeeSource(
                        client = ServiceLocator.httpClient,
                        tmdbLookup = { request -> tmdb.resolve(request) },
                        log = AppLog::d,
                    ),
                )
            }
            if (vidnestApi != null && vidnestKey != null) {
                add(
                    VidnestSource(
                        client = ServiceLocator.httpClient,
                        tmdbLookup = { request -> tmdb.resolve(request) },
                        log = AppLog::d,
                    ),
                )
            } else if (vidnestApi != null || vidnestKey != null) {
                AppLog.w(
                    "VidNest fallback skipped: slots ${ProviderKey.VIDNEST_API.slot}/" +
                        "${ProviderKey.VIDNEST_KEY.slot} must both be provisioned",
                )
            }
            if (vidlyHost != null) {
                add(
                    VidlySource(
                        client = ServiceLocator.httpClient,
                        tmdbLookup = { request -> tmdb.resolve(request) },
                        log = AppLog::d,
                    ),
                )
            }
            if (vixSrcHost != null) {
                add(
                    VixSrcSource(
                        client = ServiceLocator.httpClient,
                        tmdbLookup = { request -> tmdb.resolve(request) },
                        log = AppLog::d,
                    ),
                )
            }
        }
    }

}
