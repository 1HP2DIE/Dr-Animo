package com.animo.app.ui.detail

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    @Test
    fun `grid drops the status bar inset only while the inline player is active`() {
        assertEquals(0.dp, detailGridTopInset(playerActive = true, statusBarTop = 24.dp))
        assertEquals(24.dp, detailGridTopInset(playerActive = false, statusBarTop = 24.dp))
    }

    @Test
    fun `idle page shows hero meta resume card and episode actions`() {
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
        compose.onNodeWithText("★ 9.03").assertIsDisplayed()
        compose.onNodeWithText("Adventure").assertIsDisplayed().performClick()
        assertEquals(listOf("Adventure"), openedGenres)
        compose.onNodeWithText("Continue watching").assertIsDisplayed()
        compose.onNodeWithText("Episode 1 · 10:00 watched").assertIsDisplayed()
        // Meta chip + episodes-header subtitle.
        assertEquals(2, compose.onAllNodesWithText("2 episodes").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("2 episodes").onFirst().assertIsDisplayed()
        // Primary CTA and the episodes-header action both point at the resume episode.
        assertEquals(2, compose.onAllNodesWithText("Resume E1").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("Resume E1").onFirst().performClick()
        assertEquals(1_001L, playedEpisode)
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
        // The SUB/DUB switch stays available while the video is up.
        compose.onNode(hasText("DUB") and isSelectable()).assertIsDisplayed()
        compose.onNodeWithText("Episodes").assertIsDisplayed()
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

        compose.onNode(hasText("SUB") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("DUB") and isSelectable()).performClick()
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
