package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.ProviderServer
import com.animo.app.domain.model.SyncMode
import com.animo.app.ui.providers.ProviderRow
import com.animo.app.ui.providers.ProvidersScreenContent
import com.animo.app.ui.providers.ProvidersUiState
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
class ProvidersScreenFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private val animeRow = ProviderRow(
        id = "anikoto",
        displayName = "Anime Source",
        summary = "The main catalogue: airing and finished anime.",
        languages = listOf("ja"),
        kinds = listOf(ContentKind.ANIME),
        count = 9_404,
        syncMode = SyncMode.AUTO,
        serversByKind = mapOf(
            ContentKind.ANIME to listOf(
                ProviderServer("megaplay", "Primary"),
                ProviderServer("mirror", "Mirror"),
            ),
        ),
    )

    private fun setProviders(
        state: ProvidersUiState,
        onBack: () -> Unit = {},
        onSyncModeChange: (String, SyncMode) -> Unit = { _, _ -> },
        onSync: (String) -> Unit = {},
    ) {
        compose.setContent {
            AnimoTheme {
                ProvidersScreenContent(
                    state = state,
                    onBack = onBack,
                    onSyncModeChange = onSyncModeChange,
                    onSync = onSync,
                )
            }
        }
    }

    @Test
    fun `provider card shows its name summary count kinds language and servers`() {
        setProviders(ProvidersUiState(rows = listOf(animeRow)))

        compose.onNodeWithText("Providers").assertIsDisplayed()
        compose.onNodeWithText("Anime Source").assertIsDisplayed()
        compose.onNodeWithText("The main catalogue: airing and finished anime.").assertIsDisplayed()
        compose.onNodeWithText("9,404 titles").assertIsDisplayed()
        compose.onNodeWithText("Japanese").assertIsDisplayed()
        compose.onNodeWithText("Primary").assertIsDisplayed()
        compose.onNodeWithText("Mirror").assertIsDisplayed()
        compose.onNodeWithText("Auto").assertIsDisplayed()
        compose.onNodeWithText("Manual").assertIsDisplayed()
        compose.onNodeWithText("Off").assertIsDisplayed()
        compose.onNodeWithText("Sync now").assertIsEnabled()
    }

    @Test
    fun `a single title reads as 1 title not 1 titles and unknown count reads as a dash`() {
        val single = animeRow.copy(id = "hindi", displayName = "Hindi", count = 1)
        val unknown = animeRow.copy(id = "movielink", displayName = "Movies & Series", count = null)
        setProviders(ProvidersUiState(rows = listOf(single, unknown)))

        compose.onNodeWithText("1 title").assertIsDisplayed()
        compose.onNodeWithText("—").assertIsDisplayed()
    }

    @Test
    fun `tapping a sync mode reports that mode for the provider`() {
        val changes = mutableListOf<Pair<String, SyncMode>>()
        setProviders(
            ProvidersUiState(rows = listOf(animeRow)),
            onSyncModeChange = { id, mode -> changes += id to mode },
        )

        compose.onNodeWithText("Off").performClick()
        compose.onNodeWithText("Manual").performClick()

        assertEquals(
            listOf("anikoto" to SyncMode.OFF, "anikoto" to SyncMode.MANUAL),
            changes,
        )
    }

    @Test
    fun `tapping Sync now starts that provider only`() {
        val synced = mutableListOf<String>()
        setProviders(
            ProvidersUiState(rows = listOf(animeRow)),
            onSync = { id -> synced += id },
        )

        compose.onNodeWithText("Sync now").performClick()

        assertEquals(listOf("anikoto"), synced)
    }

    @Test
    fun `a syncing provider shows Syncing with progress and disables its button`() {
        setProviders(
            ProvidersUiState(
                rows = listOf(
                    animeRow.copy(syncing = true, done = 3, total = 12),
                ),
            ),
        )

        compose.onNodeWithText("Syncing…").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("3 / 12").assertIsDisplayed()
    }

    @Test
    fun `a provider failure message and the unavailable note are shown`() {
        setProviders(
            ProvidersUiState(
                rows = listOf(animeRow.copy(message = "Sync is off for this provider. Pick Manual or Auto to sync.")),
                unavailable = true,
            ),
        )

        compose.onNodeWithText("Sync settings are unavailable in this build. Counts are not shown.")
            .assertIsDisplayed()
        compose.onNodeWithText("Sync is off for this provider. Pick Manual or Auto to sync.")
            .assertIsDisplayed()
    }

    @Test
    fun `back arrow returns to the previous screen`() {
        var backs = 0
        setProviders(ProvidersUiState(rows = listOf(animeRow)), onBack = { backs++ })

        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(1, backs)
    }
}
