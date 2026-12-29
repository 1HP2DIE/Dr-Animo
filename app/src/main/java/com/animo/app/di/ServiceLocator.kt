package com.animo.app.di

import android.content.Context
import com.animo.app.AppLog
import com.animo.app.data.local.AnimoDatabase
import com.animo.app.data.local.dao.AnimeDao
import com.animo.app.data.local.dao.EpisodeDao
import com.animo.app.data.local.dao.ProgressDao
import com.animo.app.data.remote.AnikotoApi
import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.data.remote.dto.AnimoJson
import com.animo.app.data.remote.provider.AnikotoProvider
import com.animo.app.data.remote.provider.AnimeProvider
import com.animo.app.data.repo.AnimeRepositoryImpl
import com.animo.app.data.repo.StreamRepositoryImpl
import com.animo.app.data.sync.CatalogSyncer
import com.animo.app.data.sync.EpisodeBackfill
import com.animo.app.data.sync.SeriesFetcher
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.data.repo.RoutingStreamRepository
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.HindiCatalog
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.data.repo.MovieLinkStreamRepository
import com.animo.app.data.sync.MovieLinkSyncer
import com.animo.app.data.sync.ProviderSync
import com.animo.app.data.sync.RoomMovieLinkCursorStore
import com.animo.app.data.sync.RoomMovieLinkStore
import com.animo.app.domain.model.CatalogIds
import com.animo.app.net.OkHttpTransportChannel
import com.animo.app.net.TransportRouter
import com.animo.app.net.webview.WebViewChannel
import com.animo.app.player.ResolveException
import com.animo.app.player.StreamResolver
import com.animo.app.player.AltStreamSource
import com.animo.app.provider.ProviderVault
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * Manual dependency container (no Hilt — STACK.md rule 7).
 *
 * `AnimoApp` calls [install] before anything else; every getter is a process-wide lazy singleton.
 * The container is intentionally *not* an `Application` field so `WorkManager` (which builds the
 * worker before/independently of UI state) can call [install] with the same application context and
 * get the same instances.
 *
 * ## Contract for the other build agents
 * - **Agent B (UI)** — `ServiceLocator.animeRepository` and nothing else. It is an
 *   `AnimeRepository`, so it never sees Room, OkHttp or DTOs.
 * - **Agent C (Player)** — `ServiceLocator.streamRepository` for resolution and
 *   `ServiceLocator.httpClient` for the Media3 `OkHttpDataSource`. If your resolver needs a custom
 *   constructor, call `ServiceLocator.registerStreamResolver(...)` once during app start, or keep a
 *   public `(OkHttpClient)` constructor and it will be found reflectively.
 */
object ServiceLocator {

    @Volatile
    private var applicationContext: Context? = null

    private val explicitResolver = AtomicReference<StreamResolver?>(null)

    /**
     * The Hindi layer (catalogue + resolver) is registered by the app once it is constructed, because
     * it owns two OkHttp-backed providers and a JS-free decoder that the rest of the graph never
     * needs. `null` is a supported state: every Hindi path then fails with a message instead of a
     * `NoClassDefFoundError`.
     */
    private val hindiCatalogRef = AtomicReference<HindiCatalog?>(null)

    private val hindiStreamRef = AtomicReference<StreamRepository?>(null)

    /**
     * Idempotent. Safe to call from `Application.onCreate` and from a `CoroutineWorker`.
     */
    fun install(context: Context) {
        val app = context.applicationContext ?: context
        if (applicationContext == null) {
            synchronized(this) {
                if (applicationContext == null) {
                    applicationContext = app
                    // Endpoints are decrypted once, here, before anything can ask for one.
                    ProviderVault.install(app)
                    AppLog.i("container installed")
                }
            }
        }
    }

    fun isInstalled(): Boolean = applicationContext != null

    // ---------------------------------------------------------------- infrastructure

    val httpClient: OkHttpClient by lazy { HttpClientFactory.create(requireContext()) }

    /**
     * The fallback ladder every third-party host goes through: the shared OkHttp client first, the
     * invisible System WebView last (it can solve a JS challenge and leaves the clearance cookie in
     * the same `CookieManager` [httpClient] reads from).
     *
     * Lazy on purpose: building the channels touches no WebView and opens no socket, but there is
     * also no reason to pay for it in `onCreate`.
     */
    val transport: TransportRouter by lazy {
        val webView = WebViewChannel(requireContext(), httpClient)
        val router = TransportRouter(
            listOf(
                OkHttpTransportChannel(httpClient),
                webView,
            ),
            log = AppLog::d,
        )
        // A clearance and a cooldown are both statements about the IP that earned them: after a
        // Wi-Fi to mobile switch neither is true any more, so the ladder starts clean.
        HttpClientFactory.addNetworkChangeListener {
            webView.clearAll()
            router.resetBudget()
        }
        router
    }

    val json: Json by lazy { AnimoJson }

    /**
     * Plain JSON client for YouTube (no browser-navigation fingerprint, no header interceptors)
     * that still shares the Chromium cookie jar: YouTube's watch page, verify/login WebView and
     * InnerTube calls then look like one returning browser session instead of a fresh visitor.
     */
    private val youtubeHttp: OkHttpClient by lazy {
        HttpClientFactory.createApi().newBuilder()
            .cookieJar(HttpClientFactory.cookieJar)
            .build()
    }

    /** YouTube InnerTube client (search, channels, stream resolution). */
    val youtubeClient: com.animo.app.youtube.YoutubeClient by lazy {
        val prefs = com.animo.app.youtube.YoutubePreferences(requireContext())
        com.animo.app.youtube.YoutubeClient(
            client = youtubeHttp,
            log = AppLog::d,
            loadVisitorData = { prefs.visitorData() },
            saveVisitorData = { prefs.saveVisitorData(it) },
        )
    }

    /**
     * Playback fallback when InnerTube refuses a video (bot check): an invisible WebView plays the
     * web page just long enough to capture signed googlevideo URLs for the native Media3 player.
     */
    val youtubeWebResolver: com.animo.app.youtube.YoutubeWebResolver by lazy {
        com.animo.app.youtube.YoutubeWebResolver(requireContext(), youtubeHttp)
    }

    /** YouTube video and audio downloads; resolves the same way the player does. */
    val youtubeDownloads: com.animo.app.youtube.download.YoutubeDownloadCenter by lazy {
        com.animo.app.youtube.download.YoutubeDownloadCenter(
            context = requireContext(),
            resolve = { videoId ->
                val primary = try {
                    Result.success(youtubeClient.playerInfo(videoId))
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    // Cancellation is not a resolution failure: never fall through to the WebView.
                    throw cancelled
                } catch (error: Throwable) {
                    Result.failure(error)
                }
                primary.getOrNull()
                    ?: youtubeWebResolver.resolve(videoId)
                    ?: throw (
                        primary.exceptionOrNull()
                            ?: com.animo.app.youtube.YoutubeException(
                                requireContext().getString(com.animo.app.R.string.ui_youtube_dl_error_failed),
                            )
                    )
            },
        )
    }

    val api: AnikotoApi by lazy { AnikotoApi(client = httpClient, json = json) }

    val database: AnimoDatabase by lazy { AnimoDatabase.build(requireContext()) }

    val animeDao: AnimeDao by lazy { database.animeDao() }

    /** Per-provider sync preference; see `ProviderPrefDao`. */
    val providerPrefDao: com.animo.app.data.local.dao.ProviderPrefDao
        get() = database.providerPrefDao()

    val episodeDao: EpisodeDao by lazy { database.episodeDao() }

    val progressDao: ProgressDao by lazy { database.progressDao() }

    val favorites: com.animo.app.data.repo.FavoritesRepository by lazy {
        com.animo.app.data.repo.FavoritesRepository(database.favoriteDao())
    }

    // ---------------------------------------------------------------- data layer

    val seriesFetcher: SeriesFetcher by lazy {
        SeriesFetcher(api = api, db = database, animeDao = animeDao, episodeDao = episodeDao)
    }

    val catalogSyncer: CatalogSyncer by lazy {
        CatalogSyncer(api = api, db = database, animeDao = animeDao, seriesFetcher = seriesFetcher)
    }

    val episodeBackfill: EpisodeBackfill by lazy {
        EpisodeBackfill(seriesFetcher = seriesFetcher, animeDao = animeDao, favoriteDao = database.favoriteDao())
    }

    val animeRepository: AnimeRepository by lazy {
        AnimeRepositoryImpl(
            db = database,
            animeDao = animeDao,
            episodeDao = episodeDao,
            progressDao = progressDao,
            catalogSyncer = catalogSyncer,
            episodeBackfill = episodeBackfill,
            hindiCatalog = { hindiCatalogRef.get() },
            movieLinkStream = { movieLinkRef.get()?.stream },
            cinemetaStream = { cinemetaRef.get()?.stream },
            kisskhStream = { kisskhRef.get()?.stream },
            anivoFlixStream = { anivoFlixRef.get()?.stream },
            recordSynced = { epochMs ->
                com.animo.app.ui.settings.SettingsPreferences(requireContext()).recordSync(epochMs)
            },
        )
    }

    /**
     * The single entry point every sync caller shares: the provider page's Sync button and the
     * nightly [com.animo.app.data.sync.SyncWorker]. Lazy like the rest — nothing here reads the
     * preference table until a mode is actually asked for, and each catalogue's syncer is resolved
     * through its own accessor at call time, so a provider registered later is still reachable.
     */
    val providerSync: ProviderSync by lazy {
        ProviderSync(prefs = providerPrefDao, log = AppLog::d)
    }

    /** What the player resolves through: a downloaded episode first, the network otherwise. */
    val streamRepository: StreamRepository by lazy {
        com.animo.app.download.OfflineFirstStreamRepository(
            network = networkStreamRepository,
            local = { episodeId, audio -> downloads.localStream(episodeId, audio) },
        )
    }

    val downloads: com.animo.app.download.DownloadCenter by lazy {
        com.animo.app.download.DownloadCenter(
            context = requireContext(),
            animeRepository = animeRepository,
            streamRepository = { networkStreamRepository },
            client = httpClient,
        )
    }

    val networkStreamRepository: StreamRepository by lazy {
        RoutingStreamRepository(
            original = StreamRepositoryImpl(
                resolverProvider = { streamResolver },
                // Second chance for episodes the embed chain cannot open, in up to seven audio
                // tracks. The AniList id comes from the catalogue row, read on demand.
                alternative = AltStreamSource(httpClient),
                anilistIdOf = { id -> animeDao.findById(id)?.aniId?.takeIf { it.isNotBlank() } },
                animeTitlesOf = { id ->
                    animeDao.findById(id)?.let { row -> listOf(row.title, row.alternative) }.orEmpty()
                },
                animeYearOf = { id -> animeDao.findById(id)?.year },
                fallbacks = buildList {
                    add(com.animo.app.player.MirrorStreamSource(httpClient))
                    add(com.animo.app.player.ArchiveStreamSource(httpClient))
                    // Anime title fallbacks in priority order — ReAnime, AnimEgg, AniZone. Each is
                    // included only when its endpoint slots are provisioned.
                    addAll(
                        com.animo.app.player.anime.AnimeFallbackChain.sources(
                            client = httpClient,
                            log = AppLog::d,
                        ),
                    )
                    // VidSync is keyed by AniList id through R2 manifests + shard workers; it is
                    // only offered when its vault slots are provisioned.
                    if (!com.animo.app.provider.ProviderVault.optionalUrl(
                            com.animo.app.provider.ProviderKey.VIDSYNC_R2,
                        ).isNullOrBlank()
                    ) {
                        add(com.animo.app.player.vidsync.VidsyncSource(httpClient))
                    }
                    // VidNest anime servers key on AniList id; a null lookup forces its `/hianime`
                    // path instead of TMDB, whose season numbering is wrong for anime.
                    if (!com.animo.app.provider.ProviderVault.optionalUrl(
                            com.animo.app.provider.ProviderKey.VIDNEST_API,
                        ).isNullOrBlank() &&
                        !com.animo.app.provider.ProviderVault.optionalUrl(
                            com.animo.app.provider.ProviderKey.VIDNEST_KEY,
                        ).isNullOrBlank()
                    ) {
                        add(
                            com.animo.app.player.vidnest.VidnestSource(
                                client = httpClient,
                                tmdbLookup = { null },
                                log = AppLog::d,
                            ),
                        )
                    }
                    // Vidly anime servers key on AniList id; a null lookup forces its anime path
                    // instead of TMDB, whose season numbering is wrong for anime.
                    if (!com.animo.app.provider.ProviderVault.optionalUrl(
                            com.animo.app.provider.ProviderKey.VIDLY_HOST,
                        ).isNullOrBlank()
                    ) {
                        add(
                            com.animo.app.player.vidly.VidlySource(
                                client = httpClient,
                                tmdbLookup = { null },
                                log = AppLog::d,
                            ),
                        )
                    }
                },
            ),
            hindi = { hindiStreamRef.get() },
            movieLink = { movieLinkRef.get()?.stream },
            cinemeta = { cinemetaRef.get()?.stream },
            kisskh = { kisskhRef.get()?.stream },
            anivoFlix = { anivoFlixRef.get()?.stream },
        )
    }

    // ---------------------------------------------------------------- second catalogue

    /** What the container keeps once the second catalogue is registered. */
    private class MovieLinkBundle(
        val syncer: MovieLinkSyncer,
        val stream: MovieLinkStreamRepository,
        val catalogue: com.animo.app.data.remote.provider.movielink.MovieLinkCatalogue,
    )

    private val movieLinkRef = java.util.concurrent.atomic.AtomicReference<MovieLinkBundle?>(null)

    /** Settings' sync button; `null` when the build has no second catalogue provisioned. */
    val movieLinkSyncer: MovieLinkSyncer? get() = movieLinkRef.get()?.syncer

    /** Read by the episode/stream routing for ids in the second catalogue's band. */
    val movieLinkStream: MovieLinkStreamRepository? get() = movieLinkRef.get()?.stream

    /** Rows the second catalogue has written. Cheap: one indexed count on the id band. */
    suspend fun movieLinkCount(): Int =
        animeDao.countInBand(CatalogIds.MOVIE_LINK_MIN, CatalogIds.MOVIE_LINK_MAX)

    /**
     * Registers the second catalogue: catalogue walker, stream backend and the pieces the routing
     * layers read lazily. Called from [AnimoApp] only when both vault slots are provisioned.
     */
    fun registerMovieLink(
        provider: com.animo.app.data.remote.provider.movielink.MovieLinkProvider,
        resolver: com.animo.app.player.movielink.MovieLinkStreamResolver,
        /**
         * Multi-audio fallback servers for the catalogue (Castle, NetMirror). Empty when their
         * vault slots are not provisioned, which leaves the catalogue primary-only.
         */
        fallbacks: List<FallbackStreamSource> = emptyList(),
    ) {
        val syncer = MovieLinkSyncer(
            catalogue = provider,
            store = RoomMovieLinkStore(animeDao),
            cursorStore = RoomMovieLinkCursorStore(database.syncCursorDao()),
            log = AppLog::d,
        )
        val stream = MovieLinkStreamRepository(
            resolverProvider = { resolver },
            episodesOf = { seriesId -> provider.episodes(seriesId) },
            seriesIdOf = { id -> animeDao.findById(id)?.originUrl },
            // The stored `/p/<token>` rotates, so playback re-reads a current one from the title page
            // and writes it back onto the row (see MovieLinkProvider.playerLink).
            playerLinkOf = { seriesId -> provider.playerLink(seriesId) },
            onLinkRefreshed = { episodeId, link ->
                episodeDao.findById(episodeId)?.let { row -> episodeDao.upsert(row.copy(subUrl = link)) }
            },
            log = AppLog::d,
            fallbacks = fallbacks,
            // Fallback sources search by title; the catalogue row carries it, its year and its shape.
            titleOf = { id -> animeDao.findById(id)?.title },
            yearOf = { id -> animeDao.findById(id)?.year },
            isSeriesOf = { id ->
                animeDao.findById(id)?.contentKind
                    ?.equals(com.animo.app.domain.model.ContentKind.SERIES.name, ignoreCase = true)
            },
        )
        movieLinkRef.set(MovieLinkBundle(syncer, stream, provider))
        AppLog.i("second catalogue registered")
    }

    // ---------------------------------------------------------------- third catalogue (Cinemeta)

    /** What the container keeps once the Cinemeta catalogue is registered. */
    private class CinemetaBundle(
        val syncer: com.animo.app.data.sync.CinemetaSyncer,
        val stream: com.animo.app.data.repo.CinemetaStreamRepository,
        val client: com.animo.app.data.remote.provider.cinemeta.CinemetaClient,
    )

    private val cinemetaRef = java.util.concurrent.atomic.AtomicReference<CinemetaBundle?>(null)

    /** Settings' sync button; `null` when the build has no Cinemeta catalogue provisioned. */
    val cinemetaSyncer: com.animo.app.data.sync.CinemetaSyncer? get() = cinemetaRef.get()?.syncer

    /** Read by the episode/stream routing for ids in the Cinemeta band. */
    val cinemetaStream: com.animo.app.data.repo.CinemetaStreamRepository? get() = cinemetaRef.get()?.stream

    /** Rows the Cinemeta catalogue has written. Cheap: one indexed count on the id band. */
    suspend fun cinemetaCount(): Int =
        animeDao.countInBand(CatalogIds.CINEMETA_MIN, CatalogIds.CINEMETA_MAX)

    /**
     * Registers the Cinemeta catalogue: catalogue walker, stream backend and the pieces the routing
     * layers read lazily. Called from [AnimoApp] unconditionally — Cinemeta needs no vault slot.
     */
    fun registerCinemeta(
        client: com.animo.app.data.remote.provider.cinemeta.CinemetaClient,
        /** Multi-audio fallback servers for the catalogue; empty when none is provisioned. */
        fallbacks: List<FallbackStreamSource> = emptyList(),
    ) {
        val syncer = com.animo.app.data.sync.CinemetaSyncer(
            client = client,
            store = com.animo.app.data.sync.RoomCinemetaStore(animeDao),
            cursorStore = com.animo.app.data.sync.RoomCinemetaCursorStore(database.syncCursorDao()),
            log = AppLog::d,
        )
        val stream = com.animo.app.data.repo.CinemetaStreamRepository(
            fallbacks = fallbacks,
            rowOf = { id ->
                animeDao.findById(id)?.let { row ->
                    com.animo.app.data.repo.CinemetaStreamRepository.CinemetaRow(
                        title = row.title,
                        year = row.year,
                        isSeries = row.contentKind.equals(
                            com.animo.app.domain.model.ContentKind.SERIES.name,
                            ignoreCase = true,
                        ),
                        tmdbId = row.tmdbId,
                        imdbId = row.imdbId,
                        originUrl = row.originUrl,
                    )
                }
            },
            metaOf = { kind, imdbId ->
                client.meta(kind, imdbId).getOrNull()
            },
            log = AppLog::d,
        )
        cinemetaRef.set(CinemetaBundle(syncer, stream, client))
        AppLog.i("cinemeta catalogue registered")
    }

    // ---------------------------------------------------------------- fourth catalogue (KissKH)

    /** What the container keeps once the KissKH drama catalogue is registered. */
    private class KisskhBundle(
        val syncer: com.animo.app.data.sync.KisskhSyncer,
        val stream: com.animo.app.data.repo.KisskhStreamRepository,
        val client: com.animo.app.data.remote.provider.kisskh.KisskhClient,
    )

    private val kisskhRef = java.util.concurrent.atomic.AtomicReference<KisskhBundle?>(null)

    /** Settings' sync button; `null` until the catalogue is registered. */
    val kisskhSyncer: com.animo.app.data.sync.KisskhSyncer? get() = kisskhRef.get()?.syncer

    /** Read by the episode/stream routing for ids in the KissKH band. */
    val kisskhStream: com.animo.app.data.repo.KisskhStreamRepository? get() = kisskhRef.get()?.stream

    /** Rows the drama catalogue has written. Cheap: one indexed count on the id band. */
    suspend fun kisskhCount(): Int =
        animeDao.countInBand(CatalogIds.KISSKH_MIN, CatalogIds.KISSKH_MAX)

    /**
     * Registers the drama catalogue: listing walker, episode/metadata backend and the pieces the
     * routing layers read lazily. Needs no vault slot, so it is called unconditionally; playback
     * resolves to the repository's typed "no source" failure until a native stream source exists.
     */
    fun registerKisskh(
        client: com.animo.app.data.remote.provider.kisskh.KisskhClient,
    ) {
        val syncer = com.animo.app.data.sync.KisskhSyncer(
            catalogue = client,
            store = com.animo.app.data.sync.RoomKisskhStore(animeDao),
            cursorStore = com.animo.app.data.sync.RoomKisskhCursorStore(database.syncCursorDao()),
            log = AppLog::d,
        )
        val stream = com.animo.app.data.repo.KisskhStreamRepository(
            detailOf = { dramaId -> client.detail(dramaId).getOrNull() },
            log = AppLog::d,
        )
        kisskhRef.set(KisskhBundle(syncer, stream, client))
        AppLog.i("kisskh catalogue registered")
    }

    // ---------------------------------------------------------------- fifth catalogue (AnivoFlix)

    /** What the container keeps once the AnivoFlix Firestore catalogue is registered. */
    private class AnivoFlixBundle(
        val syncer: com.animo.app.data.sync.AnivoFlixSyncer,
        val stream: com.animo.app.data.repo.AnivoFlixStreamRepository,
        val client: com.animo.app.data.remote.provider.anivoflix.AnivoFlixClient,
    )

    private val anivoFlixRef = java.util.concurrent.atomic.AtomicReference<AnivoFlixBundle?>(null)

    /** Provider page / worker sync entry; `null` when the Firestore slots are not provisioned. */
    val anivoFlixSyncer: com.animo.app.data.sync.AnivoFlixSyncer? get() = anivoFlixRef.get()?.syncer

    /** Read by the episode/stream routing for ids in the AnivoFlix band. */
    val anivoFlixStream: com.animo.app.data.repo.AnivoFlixStreamRepository? get() = anivoFlixRef.get()?.stream

    /** Rows the AnivoFlix catalogue has written. Cheap: one indexed count on the id band. */
    suspend fun anivoFlixCount(): Int =
        animeDao.countInBand(CatalogIds.ANIVOFLIX_MIN, CatalogIds.ANIVOFLIX_MAX)

    /**
     * Registers the AnivoFlix Firestore catalogue walker and its playback repository. Called from
     * [AnimoApp] only when both vault slots (`anivoflix_project`, `anivoflix_api_key`) are
     * provisioned.
     */
    fun registerAnivoFlix(client: com.animo.app.data.remote.provider.anivoflix.AnivoFlixClient) {
        val syncer = com.animo.app.data.sync.AnivoFlixSyncer(
            catalogue = client,
            store = com.animo.app.data.sync.RoomAnivoFlixStore(animeDao),
            cursorStore = com.animo.app.data.sync.RoomAnivoFlixCursorStore(database.syncCursorDao()),
            log = AppLog::d,
        )
        val stream = com.animo.app.data.repo.AnivoFlixStreamRepository(
            media = client,
            playback = com.animo.app.player.anivoflix.AnivoFlixPlayback(
                client = httpClient,
                log = AppLog::d,
            ),
            originOf = { id -> animeDao.findById(id)?.originUrl },
            log = AppLog::d,
        )
        anivoFlixRef.set(AnivoFlixBundle(syncer = syncer, stream = stream, client = client))
        AppLog.i("anivoflix catalogue registered")
    }

    /**
     * On-demand catalogue lookup for the Browse search box. Asks the catalogues that publish a
     * search endpoint and upserts the hits into Room, so a title the bounded background sync has
     * not reached yet still shows up for a query. Reads the refs at call time so it works whichever
     * catalogues this build registered.
     */
    suspend fun searchRemote(query: String): Int =
        com.animo.app.data.sync.RemoteSearch(
            cinemeta = cinemetaRef.get()?.client,
            movieLink = movieLinkRef.get()?.catalogue,
            store = com.animo.app.data.sync.RoomCinemetaStore(animeDao),
            log = AppLog::d,
        ).search(query)

    private val posterFallback: com.animo.app.data.sync.PosterFallback by lazy {
        com.animo.app.data.sync.PosterFallback(client = httpClient, log = AppLog::d)
    }

    /** Shared keyless TMDB resolver (ani.zip + IMDb suggestion + Cinemeta). */
    private val tmdbResolver: com.animo.app.player.tmdb.TmdbResolver by lazy {
        com.animo.app.player.tmdb.TmdbResolver(client = httpClient, log = AppLog::d)
    }

    /** Fills TMDB ids onto anime rows from their AniList id; budgeted per call. */
    val animeTmdbBackfill: com.animo.app.data.sync.AnimeTmdbBackfill by lazy {
        com.animo.app.data.sync.AnimeTmdbBackfill.fromDao(
            dao = animeDao,
            lookup = { anilistId, malId -> tmdbResolver.resolveAnilist(anilistId, malId) },
            log = AppLog::d,
        )
    }

    /** On-demand TMDB-id backfill for anime rows; returns how many rows were mapped. */
    suspend fun backfillAnimeTmdb(
        limit: Int = com.animo.app.data.sync.AnimeTmdbBackfill.DEFAULT_LIMIT,
    ): Int = animeTmdbBackfill.backfill(limit)

    /** Keyless title metadata resolver: IMDb suggestion → Cinemeta meta (genres, country). */
    private val titleMetaResolver: com.animo.app.player.tmdb.TitleMetaResolver by lazy {
        com.animo.app.player.tmdb.TitleMetaResolver(client = httpClient, log = AppLog::d)
    }

    /** Fills genres/language/description onto drama rows (MovieLink, KissKH); budgeted per call. */
    val titleMetaBackfill: com.animo.app.data.sync.TitleMetaBackfill by lazy {
        com.animo.app.data.sync.TitleMetaBackfill.fromDao(
            dao = animeDao,
            lookup = { target ->
                titleMetaResolver.resolve(
                    titles = listOf(target.title),
                    year = target.year,
                    isSeries = target.isSeries,
                )
            },
            log = AppLog::d,
        )
    }

    /** On-demand metadata backfill for drama rows; returns how many rows were enriched. */
    suspend fun backfillTitleMeta(
        limit: Int = com.animo.app.data.sync.TitleMetaBackfill.DEFAULT_LIMIT,
    ): Int = titleMetaBackfill.backfill(limit)

    /**
     * Recovers a working poster for a row whose catalogue image 404s: looks the title up on IMDb's
     * keyless suggestion endpoint and writes the image URL back onto the row, so the card reloads.
     * Returns the new URL, or `null` when the title has no poster there either.
     */
    suspend fun resolvePoster(animeId: Int, imdbId: String?, title: String, year: Int? = null): String? {
        val id = imdbId?.trim().orEmpty()
        if (!id.startsWith("tt")) return null
        val row = animeDao.findById(animeId) ?: return null
        val poster = posterFallback.resolve(id, row.title.ifBlank { title }, row.year ?: year) ?: return null
        if (poster != row.poster) animeDao.updatePoster(animeId, poster)
        return poster
    }

    /** Read by the UI to show Hindi counts and to trigger a Hindi sync; `null` until registered. */
    val hindiCatalog: HindiCatalog? get() = hindiCatalogRef.get()

    fun registerHindiCatalog(catalog: HindiCatalog) {
        hindiCatalogRef.set(catalog)
        AppLog.i("hindi catalogue registered: ${catalog.javaClass.simpleName}")
    }

    fun registerHindiStreamRepository(repository: StreamRepository) {
        hindiStreamRef.set(repository)
        AppLog.i("hindi stream repository registered: ${repository.javaClass.simpleName}")
    }

    // ---------------------------------------------------------------- providers

    /**
     * Providers the app adds at start-up, after the P0 chain. Kept in a separate list so a provider
     * whose slots are not provisioned can only *shorten* the chain: the P0 entry is never replaced,
     * and an empty list is a supported state.
     */
    @Volatile
    private var extraProviders: List<AnimeProvider> = emptyList()

    fun registerProvider(provider: AnimeProvider) {
        synchronized(this) { extraProviders = extraProviders + provider }
        AppLog.i("catalogue provider registered: ${provider.javaClass.simpleName}")
    }

    private val p0Provider: AnimeProvider by lazy {
        AnikotoProvider(api = api, resolverProvider = { streamResolver })
    }

    /** P0 chain. ReAnime/AnimeEgg join here once their recipes are ported. */
    val providerChain: List<AnimeProvider>
        get() = listOf(p0Provider) + extraProviders

    // ---------------------------------------------------------------- stream resolver

    /**
     * Overrides the reflective lookup — call before the first playback if your resolver takes a
     * constructor this container cannot guess (see class KDoc).
     */
    fun registerStreamResolver(resolver: StreamResolver) {
        explicitResolver.set(resolver)
        AppLog.i("stream resolver registered: ${resolver.javaClass.simpleName}")
    }

    /**
     * Exactly one resolver per process, registered by `AnimoApp` rather than looked up by class name.
     *
     * The old reflective lookup had two problems: it broke under R8 (the class gets renamed), and it
     * left the provider's name as a string in the DEX. A direct registration fixes both.
     */
    val streamResolver: StreamResolver
        get() = explicitResolver.get() ?: UnavailableStreamResolver

    private fun requireContext(): Context = applicationContext
        ?: error("ServiceLocator.install(context) was never called")

    /**
     * Stand-in while the player module is not compiled in. Returning a normal failure (instead of
     * `TODO()`) keeps every UI path exercised and shows the user a real error message.
     */
    private object UnavailableStreamResolver : StreamResolver {
        override suspend fun resolve(
            embedUrl: String,
            audio: AudioTrack,
        ): Result<PlayableStream> = Result.failure(
            ResolveException.Parse("stream resolver unavailable (player module not installed)"),
        )
    }
}
