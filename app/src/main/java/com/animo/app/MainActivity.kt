package com.animo.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import com.animo.app.data.sync.ProviderSync
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.Anime
import com.animo.app.domain.repo.AnimeRepository
import com.animo.app.domain.repo.HindiCatalog
import com.animo.app.domain.repo.StreamRepository
import com.animo.app.ui.AnimoNavHost
import com.animo.app.ui.AppContainer
import com.animo.app.ui.AppOpenRequests
import com.animo.app.ui.EXTRA_OPEN_ROUTE
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.LocalAppContainerOrNull
import com.animo.app.ui.common.AppWindowRef
import com.animo.app.ui.player.PipState
import com.animo.app.ui.theme.AnimoTheme

/**
 * Single activity host.
 *
 * The app is Compose-only: one activity, every screen is a navigation destination, and the manifest's
 * `configChanges` keeps rotation from recreating a live player surface.
 *
 * Nothing here reads the database or the network — the container is installed, the theme is applied,
 * and the nav host owns everything else.
 */
class MainActivity : ComponentActivity() {

    /**
     * Bridges the service graph into Compose without making `di` depend on `ui` (or vice versa):
     * the container is resolved lazily so the first frame never blocks on the database.
     */
    private val container: AppContainer = object : AppContainer {
        override val animeRepository: AnimeRepository get() = ServiceLocator.animeRepository
        override val streamRepository: StreamRepository get() = ServiceLocator.streamRepository
        override val hindiCatalog: HindiCatalog? get() = ServiceLocator.hindiCatalog
        override val providerSync: ProviderSync? get() = ServiceLocator.providerSync
        override suspend fun searchRemote(query: String): Int = ServiceLocator.searchRemote(query)
        override suspend fun resolvePoster(anime: Anime): String? =
            ServiceLocator.resolvePoster(anime.id, anime.imdbId, anime.title, anime.year)
    }

    /**
     * PiP is entered from the player chrome. Publishing the flag here is what lets the Compose
     * overlay hide itself: inside the small window our seek bar and buttons are unusable, and the
     * system provides its own.
     */
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        PipState.inPip.value = isInPictureInPictureMode
    }

    /**
     * Publishes this Activity for the one caller that needs a window: the WebView warm-up in
     * `net.webview` parks its throw-away WebView in the decor for the length of one page load.
     * The reference is weak and dropped again in [onPause]/[onDestroy], so nothing outlives the
     * Activity.
     */
    override fun onResume() {
        super.onResume()
        AppWindowRef.register(this)
    }

    override fun onPause() {
        AppWindowRef.clear(this)
        super.onPause()
    }

    override fun onDestroy() {
        AppWindowRef.clear(this)
        super.onDestroy()
    }

    /** A notification tapped while the app is already open: bring the asked screen to the front. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        AppOpenRequests.request(intent.getStringExtra(EXTRA_OPEN_ROUTE))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ServiceLocator.install(applicationContext)
        enableEdgeToEdge()
        AppOpenRequests.request(intent?.getStringExtra(EXTRA_OPEN_ROUTE))

        setContent {
            AnimoTheme {
                CompositionLocalProvider(
                    LocalAppContainer provides container,
                    LocalAppContainerOrNull provides container,
                ) {
                    AnimoNavHost()
                }
            }
        }
    }
}
