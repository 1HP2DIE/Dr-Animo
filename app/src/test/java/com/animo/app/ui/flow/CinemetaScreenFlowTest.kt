package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.cinemeta.CinemetaScreen
import com.animo.app.ui.home.HomeScreen
import com.animo.app.ui.home.HomeViewModel
import com.animo.app.ui.theme.AnimoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class CinemetaScreenFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private val movie = testAnime(
        id = -2_100_000_005,
        title = "Cinemeta Film",
        type = "Movie",
        episodeCount = 1,
    ).copy(providerId = Providers.CINEMETA, contentKind = ContentKind.MOVIE)

    private val series = testAnime(
        id = -2_100_000_006,
        title = "Cinemeta Show",
        type = "TV",
        episodeCount = 0,
    ).copy(providerId = Providers.CINEMETA, contentKind = ContentKind.SERIES)

    private val original = testAnime(id = 42, title = "Original Anime")
        .copy(providerId = Providers.ORIGINAL, contentKind = ContentKind.ANIME)

    private fun seededRepo(): FakeAnimeRepository = FakeAnimeRepository().apply {
        seedAnime(movie)
        seedAnime(series)
        seedAnime(original)
    }

    @Test
    fun `cinemeta page lists only its catalogue, filters by kind and opens a card`() {
        val repo = seededRepo()
        var backs = 0
        val opened = mutableListOf<Int>()
        compose.setContent {
            AnimoTheme {
                CompositionLocalProvider(LocalAppContainer provides FakeAppContainer(repo)) {
                    CinemetaScreen(
                        onBack = { backs++ },
                        onOpenAnime = { opened += it },
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Cinemeta Film").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Cinemeta Film").assertIsDisplayed()
        compose.onNodeWithText("Cinemeta Show").assertIsDisplayed()
        compose.onNodeWithText("Original Anime").assertDoesNotExist()

        compose.onNodeWithText("Movies").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Cinemeta Show").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Cinemeta Film").assertIsDisplayed()
        val movieSearch = repo.lastSearch?.second
        assertEquals(setOf(Providers.CINEMETA), movieSearch?.providers)
        assertEquals(setOf(ContentKind.MOVIE), movieSearch?.kinds)

        compose.onNodeWithText("Series").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Cinemeta Film").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Cinemeta Show").assertIsDisplayed()
        assertEquals(setOf(ContentKind.SERIES), repo.lastSearch?.second?.kinds)

        compose.onNodeWithText("All").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Cinemeta Film").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Cinemeta Film").performClick()
        assertTrue(opened.contains(movie.id))

        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `home movies shelf see all opens the cinemeta page hook`() {
        ServiceLocator.install(ApplicationProvider.getApplicationContext())
        val repo = FakeAnimeRepository().apply {
            recentCinemetaOverride = listOf(movie)
            countsValue = CatalogueCounts(original = 1, hindi = 0)
        }
        var cinemetaClicks = 0
        compose.setContent {
            AnimoTheme {
                CompositionLocalProvider(LocalAppContainer provides FakeAppContainer(repo)) {
                    HomeScreen(
                        viewModel = HomeViewModel(repo),
                        onOpenAnime = {},
                        onOpenSearch = {},
                        onOpenCinemeta = { cinemetaClicks++ },
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Movies & TV").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Cinemeta Film").assertIsDisplayed()
        // Only the movies shelf is populated, so the single See all belongs to it.
        compose.onNodeWithText("See all").performClick()
        assertEquals(1, cinemetaClicks)
    }
}
