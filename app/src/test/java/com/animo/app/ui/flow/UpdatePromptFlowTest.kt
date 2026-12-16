package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animo.app.data.update.LatestRelease
import com.animo.app.ui.changelog.Change
import com.animo.app.ui.changelog.ChangeKind
import com.animo.app.ui.changelog.Release
import com.animo.app.ui.theme.AnimoTheme
import com.animo.app.ui.update.UpdatePromptContent
import com.animo.app.ui.update.UpdateUiState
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
class UpdatePromptFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private val latest = LatestRelease(
        version = "1.13.0",
        versionCode = 130,
        date = "16 Dec 2026",
        headline = "Latest only headline",
        apkUrl = "https://example.invalid/app.apk",
        sizeBytes = 12L * 1024L * 1024L,
    )

    private val release = Release(
        version = "1.13.0",
        date = "16 Dec 2026",
        headline = "Release notes headline",
        changes = listOf(
            Change(ChangeKind.NEW, "A brand new feature"),
            Change(ChangeKind.FIXED, "A crash is gone"),
        ),
    )

    private fun state(
        releases: List<Release> = listOf(release),
    ) = UpdateUiState(
        visible = true,
        latest = latest,
        releases = releases,
        currentVersion = "1.12.0",
        currentVersionCode = 120,
    )

    private fun setContent(
        state: UpdateUiState = state(),
        onDismiss: () -> Unit = {},
        onDownload: () -> Unit = {},
    ) {
        compose.setContent {
            AnimoTheme {
                UpdatePromptContent(
                    state = state,
                    latest = latest,
                    onDismiss = onDismiss,
                    onDownload = onDownload,
                )
            }
        }
    }

    @Test
    fun `update prompt shows headline changelog version date size and current version`() {
        setContent()

        compose.onNodeWithText("Update available").assertIsDisplayed()
        compose.onNodeWithText("Version 1.13.0 · 16 Dec 2026 · 12.0 MB").assertIsDisplayed()
        compose.onNodeWithText("Release notes headline").assertIsDisplayed()
        compose.onNodeWithText("A brand new feature").assertIsDisplayed()
        compose.onNodeWithText("A crash is gone").assertIsDisplayed()
        compose.onNodeWithText("You are on 1.12.0.").assertIsDisplayed()
        compose.onNodeWithText("Download APK").assertIsDisplayed()
        compose.onNodeWithText("Later").assertIsDisplayed()
    }

    @Test
    fun `Download APK and Later invoke their callbacks`() {
        var downloads = 0
        var dismissals = 0
        setContent(onDismiss = { dismissals++ }, onDownload = { downloads++ })

        compose.onNodeWithText("Download APK").performClick()
        compose.onNodeWithText("Later").performClick()

        assertEquals(1, downloads)
        assertEquals(1, dismissals)
    }

    @Test
    fun `without release notes the latest headline is shown`() {
        setContent(state(releases = emptyList()))

        compose.onNodeWithText("Latest only headline").assertIsDisplayed()
        compose.onNodeWithText("You are on 1.12.0.").assertIsDisplayed()
    }
}
