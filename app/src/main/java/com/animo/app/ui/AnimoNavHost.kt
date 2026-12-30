package com.animo.app.ui

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.animo.app.domain.model.AudioTrack
import com.animo.app.ui.browse.BrowseScreen
import com.animo.app.ui.changelog.ChangelogScreen
import com.animo.app.ui.detail.DetailScreen
import com.animo.app.ui.downloads.DownloadsScreen
import com.animo.app.ui.home.HomeScreen
import com.animo.app.ui.library.LibraryScreen
import com.animo.app.ui.player.PlayerScreen
import com.animo.app.ui.providers.ProvidersScreen
import com.animo.app.ui.settings.SettingsScreen
import com.animo.app.ui.shell.MainScaffold
import com.animo.app.ui.shell.openGenre
import com.animo.app.ui.shell.openTopLevel
import com.animo.app.ui.youtube.YouTubePlayerScreen
import com.animo.app.ui.youtube.WithYoutubeMiniPlayer
import com.animo.app.ui.youtube.YouTubeScreen
import com.animo.app.ui.youtube.YoutubeChannelScreen
import com.animo.app.ui.youtube.YoutubePlayerUiState
import com.animo.app.ui.youtube.YoutubeSessionEffects
import com.animo.app.ui.youtube.YoutubeSessionHolder
import com.animo.app.ui.youtube.YoutubeVerifyScreen
import com.animo.app.ui.theme.AnimoAppTheme
import com.animo.app.ui.theme.LocalThemePreference
import com.animo.app.ui.theme.rememberThemePreference

const val ARG_ANIME_ID = "animeId"
const val ARG_EPISODE_ID = "episodeId"
const val ARG_AUDIO = "audio"
const val ARG_GENRE = "genre"
const val ARG_LETTER = "letter"
const val ARG_HINDI = "hindi"
const val ARG_CATEGORY = "category"
const val ARG_LANGUAGE = "language"
const val ARG_COUNTRY = "country"
const val ARG_CHANNEL_ID = "channelId"
const val ARG_VIDEO_ID = "videoId"
const val ARG_TITLE = "title"
const val ARG_CHANNEL_NAME = "channel"
const val ARG_AUDIO_ONLY = "audioOnly"
const val ARG_START_MS = "startMs"

/**
 * String routes (navigation-compose 2.8.5). Kept as a single object so call sites never hand-build
 * a path and the argument names live next to the route templates.
 */
object Routes {
    const val HOME = "home"

    /** Full Cinemeta movie/TV catalogue, pushed from the Home shelf's See all action. */
    const val CINEMETA = "cinemeta"

    /** Navigable base for Browse; the destination pattern adds the optional filters. */
    const val BROWSE_BASE = "browse"
    const val BROWSE =
        "$BROWSE_BASE?$ARG_GENRE={$ARG_GENRE}&$ARG_LETTER={$ARG_LETTER}&$ARG_HINDI={$ARG_HINDI}" +
            "&$ARG_CATEGORY={$ARG_CATEGORY}&$ARG_LANGUAGE={$ARG_LANGUAGE}&$ARG_COUNTRY={$ARG_COUNTRY}"

    const val LIBRARY = "library"
    const val SETTINGS = "settings"

    /** Provider page, pushed from Settings — not a drawer tab, so it carries a back arrow. */
    const val PROVIDERS = "providers"
    const val CHANGELOG = "changelog"
    const val DOWNLOADS = "downloads"
    const val FAVORITES = "favorites"
    const val SCHEDULE = "schedule"
    const val SUPPORT = "support"
    const val DETAIL = "detail/{$ARG_ANIME_ID}?$ARG_EPISODE_ID={$ARG_EPISODE_ID}&$ARG_AUDIO={$ARG_AUDIO}"
    const val PLAYER = "player/{$ARG_ANIME_ID}/{$ARG_EPISODE_ID}/{$ARG_AUDIO}"

    /** YouTube hub (videos / music search / channels), reached from the drawer. */
    const val YOUTUBE = "youtube"
    const val YOUTUBE_CHANNEL = "youtube/channel/{$ARG_CHANNEL_ID}"
    const val YOUTUBE_PLAYER =
        "youtube/play/{$ARG_VIDEO_ID}?$ARG_TITLE={$ARG_TITLE}" +
            "&$ARG_CHANNEL_NAME={$ARG_CHANNEL_NAME}&$ARG_AUDIO_ONLY={$ARG_AUDIO_ONLY}" +
            "&$ARG_START_MS={$ARG_START_MS}"

    /** Visible watch page for signing in / clearing a bot check (manual trust gain). */
    const val YOUTUBE_VERIFY = "youtube/verify/{$ARG_VIDEO_ID}?$ARG_TITLE={$ARG_TITLE}"

    fun youtubeChannel(channelId: String): String =
        "youtube/channel/${Uri.encode(channelId)}"

    fun youtubeVerify(videoId: String, title: String?): String =
        "youtube/verify/${Uri.encode(videoId)}" +
            "?$ARG_TITLE=${Uri.encode(title.orEmpty())}"

    fun youtubePlay(
        videoId: String,
        title: String,
        channel: String?,
        audioOnly: Boolean,
        startMs: Long = 0L,
    ): String = "youtube/play/${Uri.encode(videoId)}" +
        "?$ARG_TITLE=${Uri.encode(title)}" +
        "&$ARG_CHANNEL_NAME=${Uri.encode(channel.orEmpty())}" +
        "&$ARG_AUDIO_ONLY=$audioOnly" +
        "&$ARG_START_MS=${startMs.coerceAtLeast(0L)}"

    /**
     * Browse with an optional preset. Empty args collapse to the plain `browse` route.
     *
     * [hindi] is written as the literal `hindi=true` (never `false`), so the plain Browse route stays
     * untouched for every existing caller and the flag survives process death as a route argument.
     * Tapping the drawer's Hindi row therefore lands on `browse?hindi=true`.
     */
    fun browse(
        genre: String? = null,
        letter: Char? = null,
        hindi: Boolean = false,
        category: com.animo.app.ui.browse.BrowseCategory? = null,
        language: String? = null,
        country: String? = null,
    ): String {
        val query = buildList {
            if (!genre.isNullOrBlank()) add("$ARG_GENRE=${Uri.encode(genre)}")
            if (letter != null) add("$ARG_LETTER=${Uri.encode(letter.toString())}")
            if (hindi) add("$ARG_HINDI=true")
            if (category != null) add("$ARG_CATEGORY=${Uri.encode(category.key)}")
            if (!language.isNullOrBlank()) add("$ARG_LANGUAGE=${Uri.encode(language)}")
            if (!country.isNullOrBlank()) add("$ARG_COUNTRY=${Uri.encode(country)}")
        }
        return if (query.isEmpty()) BROWSE_BASE else "$BROWSE_BASE?${query.joinToString("&")}"
    }

    fun detail(animeId: Int): String = "detail/$animeId"

    /** The title page with [episodeId] already playing at its top (or full screen, per settings). */
    fun watch(animeId: Int, episodeId: Long, audio: AudioTrack): String =
        "detail/$animeId?$ARG_EPISODE_ID=$episodeId&$ARG_AUDIO=${audio.name}"

    fun player(animeId: Int, episodeId: Long, audio: AudioTrack): String =
        "player/$animeId/$episodeId/${audio.name}"
}

/**
 * App entry inside `MainActivity`'s `AnimoTheme { CompositionLocalProvider(LocalAppContainer …) }`.
 *
 * Layers, outside in: persisted theme -> drawer/bottom bar chrome -> nav graph. Detail and the
 * player are registered here too; they simply get no bottom bar because the shell hides it for
 * non-top-level destinations.
 */
@Composable
fun AnimoNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    startDestination: String = Routes.HOME,
) {
    val themePreference = rememberThemePreference()

    AnimoAppTheme(themePreference) {
        CompositionLocalProvider(LocalThemePreference provides themePreference) {
            val backStackEntry by navController.currentBackStackEntryAsState()
            YoutubeSessionEffects(route = backStackEntry?.destination?.route)
            // A download notification tapped: land on the screen it points at (Downloads).
            val requestedRoute = AppOpenRequests.route
            val navReady = backStackEntry != null
            LaunchedEffect(requestedRoute, navReady) {
                if (!navReady) return@LaunchedEffect
                val route = AppOpenRequests.take() ?: return@LaunchedEffect
                navController.navigate(route) { launchSingleTop = true }
            }
            val expandYoutube: (YoutubePlayerUiState) -> Unit = { playing ->
                YoutubeSessionHolder.expand()
                navController.navigate(
                    Routes.youtubePlay(
                        videoId = playing.videoId,
                        title = playing.title,
                        channel = playing.channelName,
                        audioOnly = playing.audioOnly,
                    ),
                ) { launchSingleTop = true }
            }
            MainScaffold(navController = navController, modifier = modifier) { openDrawer ->
                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize(),
                    enterTransition = { NavMotion.enter(initialState.destination.route, targetState.destination.route) },
                    exitTransition = { NavMotion.exit(initialState.destination.route, targetState.destination.route) },
                    popEnterTransition = { NavMotion.popEnter(initialState.destination.route, targetState.destination.route) },
                    popExitTransition = { NavMotion.popExit(initialState.destination.route, targetState.destination.route) },
                ) {
                    composable(Routes.HOME) {
                        HomeScreen(
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                            onOpenSearch = { navController.openTopLevel(Routes.BROWSE_BASE) },
                            onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                            onOpenDrawer = openDrawer,
                            onOpenLibrary = { navController.openTopLevel(Routes.LIBRARY) },
                            onOpenBrowse = { navController.openTopLevel(Routes.BROWSE_BASE) },
                            onOpenHindi = { navController.openTopLevel(Routes.browse(hindi = true)) },
                            onOpenSchedule = { navController.openTopLevel(Routes.SCHEDULE) },
                            onOpenFavorites = { navController.openTopLevel(Routes.FAVORITES) },
                            onOpenCategory = { category ->
                                navController.openTopLevel(Routes.browse(category = category))
                            },
                            onOpenLanguage = { code ->
                                navController.openTopLevel(Routes.browse(language = code))
                            },
                            onOpenGenre = { genre ->
                                navController.openTopLevel(Routes.browse(genre = genre))
                            },
                            onOpenCountry = { code ->
                                navController.openTopLevel(Routes.browse(country = code))
                            },
                            onOpenCinemeta = { navController.navigate(Routes.CINEMETA) },
                        )
                    }

                    composable(Routes.CINEMETA) {
                        com.animo.app.ui.cinemeta.CinemetaScreen(
                            onBack = { navController.backIfResumed() },
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(
                        route = Routes.BROWSE,
                        arguments = listOf(
                            navArgument(ARG_GENRE) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_LETTER) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_HINDI) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_CATEGORY) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_LANGUAGE) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_COUNTRY) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        BrowseScreen(
                            onOpenDrawer = openDrawer,
                            initialGenre = entry.arguments?.getString(ARG_GENRE),
                            initialLetter = entry.arguments?.getString(ARG_LETTER),
                            initialHindi = entry.arguments?.getString(ARG_HINDI) == "true",
                            initialCategory = entry.arguments?.getString(ARG_CATEGORY),
                            initialLanguage = entry.arguments?.getString(ARG_LANGUAGE),
                            initialCountry = entry.arguments?.getString(ARG_COUNTRY),
                            modifier = Modifier.fillMaxSize(),
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                        )
                    }

                    composable(Routes.LIBRARY) {
                        LibraryScreen(
                            onOpenDrawer = openDrawer,
                            modifier = Modifier.fillMaxSize(),
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                            onResume = { animeId, episodeId, audio ->
                                navController.navigate(Routes.watch(animeId, episodeId, audio))
                            },
                            onBrowse = { navController.openTopLevel(Routes.BROWSE_BASE) },
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            onOpenDrawer = openDrawer,
                            onOpenChangelog = { navController.navigate(Routes.CHANGELOG) },
                            onOpenSupport = { navController.navigate(Routes.SUPPORT) },
                            onOpenProviders = { navController.navigate(Routes.PROVIDERS) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(Routes.PROVIDERS) {
                        ProvidersScreen(
                            onBack = { navController.backIfResumed() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(Routes.FAVORITES) {
                        com.animo.app.ui.favorites.FavoritesScreen(
                            onOpenDrawer = openDrawer,
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                            onBrowse = { navController.openTopLevel(Routes.BROWSE_BASE) },
                        )
                    }

                    composable(Routes.SCHEDULE) {
                        com.animo.app.ui.schedule.ScheduleScreen(
                            onOpenDrawer = openDrawer,
                            onOpenAnime = { animeId -> navController.navigate(Routes.detail(animeId)) },
                        )
                    }

                    composable(Routes.DOWNLOADS) {
                        DownloadsScreen(
                            onBack = { navController.backIfResumed() },
                            onPlay = { animeId, episodeId, audio ->
                                navController.navigate(Routes.watch(animeId, episodeId, audio))
                            },
                            onPlayYoutube = { download ->
                                navController.navigate(
                                    Routes.youtubePlay(
                                        videoId = download.videoId,
                                        title = download.title,
                                        channel = download.channelName,
                                        audioOnly = download.isAudio,
                                    ),
                                )
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(Routes.SUPPORT) {
                        com.animo.app.ui.support.SupportScreen(
                            onBack = { navController.backIfResumed() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(Routes.CHANGELOG) {
                        ChangelogScreen(
                            onBack = { navController.backIfResumed() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(
                        route = Routes.DETAIL,
                        arguments = listOf(
                            navArgument(ARG_ANIME_ID) { type = NavType.IntType },
                            navArgument(ARG_EPISODE_ID) {
                                type = NavType.LongType
                                defaultValue = -1L
                            },
                            navArgument(ARG_AUDIO) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        val arguments = entry.arguments ?: return@composable
                        val animeId = arguments.getInt(ARG_ANIME_ID)
                        DetailScreen(
                            animeId = animeId,
                            onBack = { navController.backIfResumed() },
                            onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                            onOpenGenre = { genre -> navController.openGenre(genre) },
                            autoplayEpisodeId = arguments.getLong(ARG_EPISODE_ID).takeIf { it > 0L },
                            autoplayAudio = AudioTrack.entries.firstOrNull { it.name == arguments.getString(ARG_AUDIO) },
                        )
                    }

                    composable(Routes.YOUTUBE) {
                        // The hub docks the mini player itself, between its pages and its own bar.
                        YouTubeScreen(
                            onOpenChannel = { channel ->
                                navController.navigate(Routes.youtubeChannel(channel.id))
                            },
                            onPlay = { video, audioOnly ->
                                YoutubeSessionHolder.hint(video)
                                navController.navigate(
                                    Routes.youtubePlay(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channelName,
                                        audioOnly = audioOnly,
                                    ),
                                )
                            },
                            onResume = { video, positionMs ->
                                YoutubeSessionHolder.hint(video)
                                navController.navigate(
                                    Routes.youtubePlay(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channelName,
                                        audioOnly = false,
                                        startMs = positionMs,
                                    ),
                                )
                            },
                            onExpandPlayer = expandYoutube,
                            onOpenDrawer = openDrawer,
                        )
                    }

                    composable(
                        route = Routes.YOUTUBE_CHANNEL,
                        arguments = listOf(
                            navArgument(ARG_CHANNEL_ID) { type = NavType.StringType },
                        ),
                    ) { entry ->
                        val channelId = entry.arguments?.getString(ARG_CHANNEL_ID)
                            ?: return@composable
                        WithYoutubeMiniPlayer(onExpand = expandYoutube) { contentModifier ->
                            YoutubeChannelScreen(
                                channelId = channelId,
                                onBack = { navController.backIfResumed() },
                                onPlay = { video ->
                                    YoutubeSessionHolder.hint(video)
                                    navController.navigate(
                                        Routes.youtubePlay(
                                            videoId = video.id,
                                            title = video.title,
                                            channel = video.channelName,
                                            audioOnly = false,
                                        ),
                                    )
                                },
                                modifier = contentModifier,
                            )
                        }
                    }

                    composable(
                        route = Routes.YOUTUBE_PLAYER,
                        arguments = listOf(
                            navArgument(ARG_VIDEO_ID) { type = NavType.StringType },
                            navArgument(ARG_TITLE) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_CHANNEL_NAME) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                            navArgument(ARG_AUDIO_ONLY) {
                                type = NavType.BoolType
                                defaultValue = false
                            },
                            navArgument(ARG_START_MS) {
                                type = NavType.LongType
                                defaultValue = 0L
                            },
                        ),
                    ) { entry ->
                        val arguments = entry.arguments ?: return@composable
                        val videoId = arguments.getString(ARG_VIDEO_ID) ?: return@composable
                        val title = arguments.getString(ARG_TITLE).orEmpty()
                        YouTubePlayerScreen(
                            videoId = videoId,
                            audioOnly = arguments.getBoolean(ARG_AUDIO_ONLY),
                            title = title,
                            channel = arguments.getString(ARG_CHANNEL_NAME).orEmpty(),
                            requestKey = entry.id,
                            startMs = arguments.getLong(ARG_START_MS),
                            onBack = { navController.backIfResumed() },
                            onPrevious = { navController.backIfResumed() },
                            onVerify = {
                                navController.navigate(Routes.youtubeVerify(videoId, title))
                            },
                            onOpenChannel = { channelId ->
                                navController.navigate(Routes.youtubeChannel(channelId))
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(
                        route = Routes.YOUTUBE_VERIFY,
                        arguments = listOf(
                            navArgument(ARG_VIDEO_ID) { type = NavType.StringType },
                            navArgument(ARG_TITLE) {
                                type = NavType.StringType
                                nullable = true
                                defaultValue = null
                            },
                        ),
                    ) { entry ->
                        val arguments = entry.arguments ?: return@composable
                        val videoId = arguments.getString(ARG_VIDEO_ID) ?: return@composable
                        YoutubeVerifyScreen(
                            videoId = videoId,
                            title = arguments.getString(ARG_TITLE).orEmpty(),
                            onBack = { navController.backIfResumed() },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    composable(
                        route = Routes.PLAYER,
                        arguments = listOf(
                            navArgument(ARG_ANIME_ID) { type = NavType.IntType },
                            navArgument(ARG_EPISODE_ID) { type = NavType.LongType },
                            navArgument(ARG_AUDIO) { type = NavType.StringType },
                        ),
                    ) { entry ->
                        val arguments = entry.arguments ?: return@composable
                        val animeId = arguments.getInt(ARG_ANIME_ID)
                        val episodeId = arguments.getLong(ARG_EPISODE_ID)
                        val audio = AudioTrack.entries
                            .firstOrNull { it.name == arguments.getString(ARG_AUDIO) }
                            ?: AudioTrack.SUB
                        PlayerScreen(
                            animeId = animeId,
                            episodeId = episodeId,
                            initialAudio = audio,
                            onBack = { navController.backIfResumed() },
                            // The timer stopped playback and let the screen go; leaving the player
                            // is what stops the app holding the display awake.
                            onSleepTimerEnded = { navController.backIfResumed() },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Back, ignoring a second tap that lands before the first one has been handled.
 *
 * `popBackStack()` on a destination that is already leaving pops the one underneath it — tap twice
 * quickly enough and the start destination goes too, leaving an empty host.
 */
private fun NavHostController.backIfResumed() {
    val entry = currentBackStackEntry ?: return
    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) popBackStack()
}
