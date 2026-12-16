package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animo.app.domain.model.AudioTrack
import com.animo.app.ui.player.EpisodeDrawer
import com.animo.app.ui.player.PlayerMenuTab
import com.animo.app.ui.player.PlayerSettingsSheet
import com.animo.app.ui.player.PlayerTuning
import com.animo.app.ui.player.SkipChapterButton
import com.animo.app.ui.player.SleepTimerState
import com.animo.app.ui.player.SubtitlePanelActions
import com.animo.app.ui.player.SubtitlePanelState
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
@Config(application = Application::class, qualifiers = "w891dp-h411dp")
class PlayerFlowTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `subtitle tab timing stepper reports plus and minus 0_1s offsets`() {
        val offsets = mutableListOf<Long>()
        val actions = SubtitlePanelActions(
            onStyleChange = { style -> offsets += style.timingOffsetMs },
        )
        compose.setContent {
            AnimoTheme {
                PlayerSettingsSheet(
                    tuning = PlayerTuning(),
                    sleepTimer = SleepTimerState(),
                    onDismiss = {},
                    onSelectQuality = {},
                    onSelectAudio = {},
                    onSelectSpeed = {},
                    onSelectSleep = {},
                    subtitle = SubtitlePanelState(),
                    subtitleActions = actions,
                    initialTab = PlayerMenuTab.SUBTITLE,
                )
            }
        }

        compose.onNodeWithText("Subtitle delay").assertIsDisplayed()
        compose.onNodeWithText("0.0 s").assertIsDisplayed()
        compose.onNodeWithText("+0.1 s").performClick()
        compose.onNodeWithText("-0.1 s").performClick()

        assertEquals(listOf(100L, -100L), offsets)
    }

    @Test
    fun `episode drawer shows rows progress and close and selects an episode`() {
        val episodes = listOf(
            testEpisode(id = 101L, number = 1, title = "The Journey's End"),
            testEpisode(id = 102L, number = 2, title = "Second Step", dubUrl = null),
        )
        val selected = mutableListOf<com.animo.app.domain.model.Episode>()
        var dismissals = 0
        compose.setContent {
            AnimoTheme {
                EpisodeDrawer(
                    visible = true,
                    episodes = episodes,
                    currentEpisodeId = 101L,
                    progress = mapOf(101L to 0.5f),
                    currentAudio = AudioTrack.SUB,
                    onSelect = { selected += it },
                    onDismiss = { dismissals++ },
                )
            }
        }

        compose.onNodeWithText("Episodes").assertIsDisplayed()
        compose.onNodeWithText("2 episodes").assertIsDisplayed()
        compose.onNodeWithText("The Journey's End").assertIsDisplayed()
        compose.onNodeWithText("Second Step").assertIsDisplayed()
        compose.onNodeWithContentDescription("Now playing").assertIsDisplayed()
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))).assertExists()

        compose.onNodeWithText("Second Step").performClick()
        compose.onNodeWithContentDescription("Close episode list").performClick()

        assertEquals(listOf(102L), selected.map { it.id })
        assertEquals(1, dismissals)
    }

    @Test
    fun `skip chapter button is visible when shown and reports clicks`() {
        var clicks = 0
        compose.setContent {
            AnimoTheme {
                SkipChapterButton(
                    visible = true,
                    label = "Skip intro",
                    onClick = { clicks++ },
                )
            }
        }

        compose.onNodeWithText("Skip intro").assertIsDisplayed().performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `skip chapter button is hidden when not visible`() {
        compose.setContent {
            AnimoTheme {
                SkipChapterButton(
                    visible = false,
                    label = "Skip intro",
                    onClick = {},
                )
            }
        }

        compose.onNodeWithText("Skip intro").assertDoesNotExist()
    }
}
