package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.CatalogueCounts
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.ui.LocalAppContainer
import com.animo.app.ui.home.HomeScreen
import com.animo.app.ui.home.HomeViewModel
import com.animo.app.ui.theme.AnimoTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class HomeScreenFlowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `empty catalogue shows empty state and Sync now and Browse call back`() {
        val repo = FakeAnimeRepository()
        val viewModel = HomeViewModel(repo)
        var browseClicks = 0
        compose.setContent {
            AnimoTheme {
                CompositionLocalProvider(LocalAppContainer provides FakeAppContainer(repo)) {
                    HomeScreen(
                        viewModel = viewModel,
                        onOpenAnime = {},
                        onOpenSearch = {},
                        onOpenBrowse = { browseClicks++ },
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Catalog is empty").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Catalog is empty").assertIsDisplayed()
        compose.onNodeWithText("Pull down to sync. The first full pass downloads the anime, Hindi and movies catalogues and takes a few minutes.")
            .assertIsDisplayed()

        compose.onNodeWithText("Sync now").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { repo.refreshCatalogCalls == 1 }
        compose.onNodeWithText("Browse").performClick()

        assertEquals(1, repo.refreshCatalogCalls)
        assertEquals(1, browseClicks)
    }

    @Test
    fun `home shelves show continue watching recent hindi and top rated and a card click opens the anime`() {
        ServiceLocator.install(ApplicationProvider.getApplicationContext())
        val repo = FakeAnimeRepository()
        val continueAnime = testAnime(id = 1, title = "Continue Show")
        val recentAnime = testAnime(id = 2, title = "Recent Show")
        val hindiAnime = testAnime(id = 3, title = "Hindi Show")
        val topAnime = testAnime(id = 4, title = "Top Show")
        repo.seedAnime(continueAnime)
        repo.seedEpisodes(1, listOf(testEpisode(id = 1_001L, animeId = 1, number = 7)))
        repo.seedProgress(
            1,
            mapOf(1_001L to EpisodeProgress(positionMs = 600_000L, durationMs = 1_200_000L, updatedAtMs = 1L)),
        )
        repo.recentOriginalOverride = listOf(recentAnime)
        repo.recentHindiOverride = listOf(hindiAnime)
        repo.topRatedOverride = listOf(topAnime)
        repo.countsValue = CatalogueCounts(original = 10, hindi = 2)
        val viewModel = HomeViewModel(repo)
        val opened = mutableListOf<Int>()
        var openedCategory: com.animo.app.ui.browse.BrowseCategory? = null
        compose.setContent {
            AnimoTheme {
                CompositionLocalProvider(LocalAppContainer provides FakeAppContainer(repo)) {
                    HomeScreen(
                        viewModel = viewModel,
                        onOpenAnime = { opened += it },
                        onOpenSearch = {},
                        onOpenCategory = { openedCategory = it },
                    )
                }
            }
        }

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Continue watching").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("Continue Show").assertIsDisplayed()

        // Category shortcuts sit under the hero and hand the chosen preset to Browse.
        compose.onNodeWithText("Anime").assertIsDisplayed()
        compose.onNodeWithText("Dubbed [EN]").assertIsDisplayed()
        compose.onNodeWithText("Dubbed [EN]").performClick()
        assertEquals(com.animo.app.ui.browse.BrowseCategory.DUBBED_EN, openedCategory)

        compose.onNodeWithText("Recently updated").assertIsDisplayed()
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Recent Show"))
        compose.onNodeWithText("Recent Show").assertIsDisplayed()
        compose.onNodeWithText("New Hindi dubs").assertIsDisplayed()
        compose.onNodeWithText("Hindi Show").assertIsDisplayed()

        compose.onNodeWithText("Recent Show").performClick()
        assertEquals(listOf(2), opened)

        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Top Show"))
        compose.onNodeWithText("Top rated").assertIsDisplayed()
        compose.onNodeWithText("Top Show").assertIsDisplayed()
    }
}
