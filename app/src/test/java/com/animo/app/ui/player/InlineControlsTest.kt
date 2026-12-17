package com.animo.app.ui.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
@Config(application = Application::class, qualifiers = "w891dp-h411dp")
class InlineControlsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun inlineControls(
        opened: MutableList<PlayerMenuTab>,
        onToggleFullscreen: () -> Unit = {},
        serverLabel: String? = "S1 · Hindi",
    ) {
        compose.setContent {
            AnimoTheme {
                InlineControlsOverlay(
                    surfaceState = PlayerSurfaceState().apply {
                        update(0L, 100_000L, 0L, isPlaying = false, isBuffering = false)
                    },
                    position = 0L,
                    duration = 100_000L,
                    onScrub = {},
                    onSeek = {},
                    chapters = emptyList(),
                    preview = null,
                    speed = 1f,
                    serverLabel = serverLabel,
                    qualityLabel = "Auto",
                    audioLabel = "Audio",
                    subtitlesOn = false,
                    onOpenSettings = { opened += it },
                    onToggleFullscreen = onToggleFullscreen,
                    // The stage hands this overlay a full-size box; without it the layout wraps
                    // its content and the top chips sit under the bottom row.
                    modifier = Modifier.size(360.dp, 202.dp),
                )
            }
        }
    }

    @Test
    fun `inline gear opens playback settings`() {
        val opened = mutableListOf<PlayerMenuTab>()
        inlineControls(opened)

        compose.onNodeWithContentDescription("Playback settings").performClick()

        assertEquals(listOf(PlayerMenuTab.QUALITY), opened)
    }

    @Test
    fun `inline quick chips open their matching settings tabs`() {
        val opened = mutableListOf<PlayerMenuTab>()
        inlineControls(opened)

        compose.onNodeWithText("S1 · Hindi").performClick()
        compose.onNodeWithText("Auto").performClick()
        compose.onNodeWithText("Audio").performClick()
        compose.onNodeWithContentDescription("Subtitles").performClick()
        compose.onNodeWithContentDescription("Playback speed").performClick()

        assertEquals(
            listOf(
                PlayerMenuTab.SERVERS,
                PlayerMenuTab.QUALITY,
                PlayerMenuTab.AUDIO,
                PlayerMenuTab.SUBTITLE,
                PlayerMenuTab.SPEED,
            ),
            opened,
        )
    }

    @Test
    fun `inline server chip is hidden when no server is usable`() {
        val opened = mutableListOf<PlayerMenuTab>()
        inlineControls(opened, serverLabel = null)

        compose.onNodeWithText("S1 · Hindi").assertDoesNotExist()
        compose.onNodeWithText("Auto").assertIsDisplayed()
        compose.onNodeWithText("Audio").assertIsDisplayed()
    }

    @Test
    fun `inline fullscreen glyph still toggles fullscreen`() {
        val opened = mutableListOf<PlayerMenuTab>()
        var toggles = 0
        inlineControls(opened, onToggleFullscreen = { toggles++ })

        compose.onNodeWithContentDescription("Full screen").performClick()

        assertTrue(toggles == 1)
    }
}
