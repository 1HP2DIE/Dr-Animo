package com.animo.app.ui.player

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class PlayerMenusTest {

    @get:Rule
    val compose = createComposeRule()

    private val mixedServers = listOf(
        ServerRow(
            number = 1,
            label = "Server 1",
            reachable = true,
            languages = listOf(LanguageRow("sub", "Sub")),
        ),
        ServerRow(
            number = 2,
            label = "Server 2",
            reachable = false,
            languages = listOf(LanguageRow("hi", "Hindi")),
        ),
        ServerRow(
            number = 3,
            label = "Server 3",
            reachable = true,
            languages = emptyList(),
        ),
        ServerRow(
            number = 4,
            label = "Server 4",
            reachable = true,
            languages = listOf(LanguageRow("hi", "Hindi"), LanguageRow("en", "English")),
        ),
    )

    private fun sheet(
        tuning: PlayerTuning,
        tab: PlayerMenuTab,
        onSelectLanguage: (Int, String) -> Unit = { _, _ -> },
        onSelectAudio: (String) -> Unit = {},
    ) {
        compose.setContent {
            AnimoTheme {
                PlayerSettingsSheet(
                    tuning = tuning,
                    sleepTimer = SleepTimerState(),
                    onDismiss = {},
                    onSelectQuality = {},
                    onSelectAudio = onSelectAudio,
                    onSelectLanguage = onSelectLanguage,
                    onSelectSpeed = {},
                    onSelectSleep = {},
                    initialTab = tab,
                )
            }
        }
    }

    @Test
    fun `servers tab hides empty and unreachable servers`() {
        sheet(
            tuning = PlayerTuning(servers = mixedServers),
            tab = PlayerMenuTab.SERVERS,
        )

        compose.onNodeWithText("SERVER 1").assertIsDisplayed()
        compose.onNodeWithText("SERVER 4").assertIsDisplayed()
        compose.onNodeWithText("Sub").assertIsDisplayed()
        compose.onNodeWithText("English").assertIsDisplayed()

        compose.onNodeWithText("SERVER 2").assertDoesNotExist()
        compose.onNodeWithText("SERVER 3").assertDoesNotExist()
    }

    @Test
    fun `servers tab picks a server and language and shows the active one`() {
        val picked = mutableListOf<Pair<Int, String>>()
        sheet(
            tuning = PlayerTuning(
                servers = mixedServers,
                activeServer = 4,
                activeLanguageId = "hi",
            ),
            tab = PlayerMenuTab.SERVERS,
            onSelectLanguage = { server, language -> picked += server to language },
        )

        compose.onNodeWithText("Hindi").assertIsSelected()
        compose.onNodeWithText("Playing").assertIsDisplayed()

        compose.onNodeWithText("English").performClick()
        compose.onNodeWithText("Sub").performClick()

        assertEquals(listOf(4 to "en", 1 to "sub"), picked)
    }

    @Test
    fun `servers tab shows one empty note when no server is usable`() {
        sheet(
            tuning = PlayerTuning(
                servers = listOf(
                    ServerRow(1, "Server 1", reachable = false, languages = emptyList()),
                    ServerRow(2, "Server 2", reachable = true, languages = emptyList()),
                ),
            ),
            tab = PlayerMenuTab.SERVERS,
        )

        compose.onNodeWithText("No server has this episode right now.").assertIsDisplayed()
        compose.onNodeWithText("SERVER 1").assertDoesNotExist()
        compose.onNodeWithText("SERVER 2").assertDoesNotExist()
    }

    @Test
    fun `servers tab keeps the checking note while no probe has answered`() {
        sheet(
            tuning = PlayerTuning(servers = emptyList()),
            tab = PlayerMenuTab.SERVERS,
        )

        compose.onNodeWithText("Looking for available servers…").assertIsDisplayed()
    }

    @Test
    fun `audio tab only lists in-stream audio tracks`() {
        val picked = mutableListOf<String>()
        sheet(
            tuning = PlayerTuning(
                servers = mixedServers,
                audios = listOf(TrackRow("a1", "Japanese"), TrackRow("a2", "Hindi")),
                selectedAudioId = "a2",
                hasAudioTracks = true,
            ),
            tab = PlayerMenuTab.AUDIO,
            onSelectAudio = { picked += it },
        )

        compose.onNodeWithText("SERVER 1").assertDoesNotExist()
        compose.onNodeWithText("SERVER 4").assertDoesNotExist()
        compose.onNodeWithText("Japanese").assertIsDisplayed()
        compose.onNodeWithText("Hindi").assertIsSelected()

        compose.onNodeWithText("Japanese").performClick()
        assertEquals(listOf("a1"), picked)
    }
}
