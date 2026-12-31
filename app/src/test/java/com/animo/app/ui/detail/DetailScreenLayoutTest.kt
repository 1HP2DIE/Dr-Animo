package com.animo.app.ui.detail

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.animo.app.di.ServiceLocator
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.repo.EpisodeProgress
import com.animo.app.ui.common.EmptyState
import com.animo.app.ui.common.ErrorState
import com.animo.app.ui.flow.FakeAnimeRepository
import com.animo.app.ui.flow.testAnime
import com.animo.app.ui.flow.testEpisode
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
class DetailScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun seededRepository(): FakeAnimeRepository {
        ServiceLocator.install(ApplicationProvider.getApplicationContext())
        val repo = FakeAnimeRepository()
        repo.seedAnime(
            testAnime(
                id = 1,
                title = "Frieren",
                description = "An elf mage retraces the journey she shared with a hero party.",
            ),
        )
        repo.seedEpisodes(
            1,
            listOf(
                testEpisode(id = 1_001L, animeId = 1, number = 1, title = "The Journey's End"),
                testEpisode(id = 1_002L, animeId = 1, number = 2, title = "Second Step"),
            ),
        )
        repo.seedProgress(
            1,
            mapOf(
                1_001L to EpisodeProgress(positionMs = 600_000L, durationMs = 1_200_000L, updatedAtMs = 1L),
            ),
        )
        return repo
    }

    /** Two seasons in one episode list (three episodes), no progress rows. */
    private fun seasonRepository(): FakeAnimeRepository {
        ServiceLocator.install(ApplicationProvider.getApplicationContext())
        val repo = FakeAnimeRepository()
        repo.seedAnime(testAnime(id = 1, title = "Blue Box"))
        repo.seedEpisodes(
            1,
            listOf(
                testEpisode(id = 2_001L, animeId = 1, number = 1, title = "S1 · Ep 1 · First Steps"),
                testEpisode(id = 2_002L, animeId = 1, number = 2, title = "S1 · Ep 2 · Second Step"),
                testEpisode(id = 2_003L, animeId = 1, number = 3, title = "S2 · Ep 1 · Second Season Start"),
            ),
        )
        return repo
    }

    @Test
    fun `detail page filters episodes by season with chips`() {
        val viewModel = DetailViewModel(animeId = 1, repository = seasonRepository())
        compose.setContent {
            AnimoTheme {
                DetailScreen(viewModel = viewModel, onBack = {}, onPlayEpisode = { _, _ -> })
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        // One chip per season, tagged for accessibility.
        compose.onAllNodesWithText("S1").onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("S2").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("Season 2").assertExists()

        // No resume progress and no playing episode: the first season is the default.
        compose.onNodeWithText("S1 · Ep 1 · First Steps").assertIsDisplayed()
        compose.onNodeWithText("S2 · Ep 1 · Second Season Start").assertDoesNotExist()

        compose.onAllNodesWithText("S2").onFirst().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("S2 · Ep 1 · Second Season Start").assertIsDisplayed()
        compose.onNodeWithText("S1 · Ep 1 · First Steps").assertDoesNotExist()
    }

    @Test
    fun `single season episode list shows no season chips`() {
        val viewModel = DetailViewModel(animeId = 1, repository = seededRepository())
        compose.setContent {
            AnimoTheme {
                DetailScreen(viewModel = viewModel, onBack = {}, onPlayEpisode = { _, _ -> })
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        // Titles without season markers are one season: no chips, no accessibility tags.
        assertTrue(compose.onAllNodesWithText("S1").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithContentDescription("Season 1").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("The Journey's End").assertExists()
        compose.onNodeWithText("Second Step").assertExists()
    }

    @Test
    fun `grid drops the status bar inset only while the inline player is active`() {
        assertEquals(0.dp, detailGridTopInset(playerActive = true, statusBarTop = 24.dp))
        assertEquals(24.dp, detailGridTopInset(playerActive = false, statusBarTop = 24.dp))
    }

    @Test
    fun `idle page shows hero meta resume button and episode actions`() {
        val viewModel = DetailViewModel(animeId = 1, repository = seededRepository())
        val openedGenres = mutableListOf<String>()
        var playedEpisode: Long? = null
        compose.setContent {
            AnimoTheme {
                DetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onPlayEpisode = { episode, _ -> playedEpisode = episode.id },
                    onOpenGenre = { openedGenres += it },
                )
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        // Hero title plus the collapsed-bar title (faded out, still composed).
        assertEquals(2, compose.onAllNodesWithText("Frieren").fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        compose.onNodeWithText("★ 9.03", substring = true).assertIsDisplayed()
        // The hero's meta line and the list header both count the episodes.
        compose.onAllNodesWithText("2 episodes", substring = true).onFirst().assertIsDisplayed()
        // The full-width button is the only resume entry point.
        compose.onNodeWithText("Resume E1", substring = true).assertIsDisplayed().performClick()
        assertEquals(1_001L, playedEpisode)
        compose.onNodeWithText("Adventure").performScrollTo().performClick()
        assertEquals(listOf("Adventure"), openedGenres)
    }

    @Test
    fun `player active hides the hero and the floating back bar`() {
        val viewModel = DetailViewModel(animeId = 1, repository = seededRepository())
        compose.setContent {
            AnimoTheme {
                DetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onPlayEpisode = { _, _ -> },
                    playerActive = true,
                    playingEpisodeId = 1_001L,
                )
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        // Title, back arrow and heart live on the inline player's own top row instead of the grid.
        assertTrue(compose.onAllNodesWithText("Frieren").fetchSemanticsNodes().isEmpty())
        assertTrue(
            compose.onAllNodesWithContentDescription("Back").fetchSemanticsNodes().isEmpty(),
        )
        // The audio switch stays available while the video is up.
        compose.onNode(hasText("English · Dub") and isSelectable()).assertIsDisplayed()
        compose.onNodeWithText("Episodes").assertIsDisplayed()
    }

    @Test
    fun `long press opens the menu and selecting from it shows the selection bars`() {
        val viewModel = DetailViewModel(animeId = 1, repository = seededRepository())
        compose.setContent {
            AnimoTheme {
                DetailScreen(viewModel = viewModel, onBack = {}, onPlayEpisode = { _, _ -> })
            }
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Second Step"))
        compose.onNodeWithText("Second Step").performTouchInput { longClick() }
        compose.onNodeWithText("Mark all up to here as watched").assertExists()
        compose.onNodeWithText("Select episodes").performClick()

        compose.onNodeWithText("1 selected").assertIsDisplayed()
        compose.onNodeWithText("Download 1").assertIsDisplayed()
        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cancel selection").performClick()
        compose.onNodeWithText("2 selected").assertDoesNotExist()
    }

    @Test
    fun `audio switch selects dub through the screens audio callback`() {
        var picked: AudioTrack? = null
        val viewModel = DetailViewModel(animeId = 1, repository = seededRepository())
        compose.setContent {
            AnimoTheme {
                DetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onPlayEpisode = { _, _ -> },
                    pickedAudio = AudioTrack.SUB,
                    onPickAudio = { picked = it },
                )
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Episodes").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNode(hasText("Japanese · Sub") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("English · Dub") and isSelectable()).performClick()
        assertEquals(AudioTrack.DUB, picked)
    }

    @Test
    fun `check again button shows a spinner label while busy and stops accepting taps`() {
        compose.setContent {
            AnimoTheme {
                EmptyState(
                    title = "No episodes yet",
                    actionLabel = "Check again",
                    onAction = {},
                    actionBusy = true,
                    actionBusyLabel = "Checking…",
                )
            }
        }

        compose.onNodeWithText("Checking…").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Check again").assertDoesNotExist()
    }

    @Test
    fun `retry button is disabled while a retry is running`() {
        compose.setContent {
            AnimoTheme {
                ErrorState(message = "boom", onRetry = {}, retrying = true)
            }
        }

        compose.onNodeWithText("Retry").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun `check again asks the repository again and reports the empty result`() {
        ServiceLocator.install(ApplicationProvider.getApplicationContext())
        val repo = FakeAnimeRepository()
        repo.seedAnime(testAnime(id = 1, title = "Frieren"))
        val viewModel = DetailViewModel(animeId = 1, repository = repo)
        compose.setContent {
            AnimoTheme {
                DetailScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onPlayEpisode = { _, _ -> },
                )
            }
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Check again").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, repo.ensureEpisodesCalls)

        compose.onNodeWithText("Check again").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { repo.ensureEpisodesCalls == 2 }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Checked again — still no episodes")
                .fetchSemanticsNodes().isNotEmpty()
        }
    }
}
