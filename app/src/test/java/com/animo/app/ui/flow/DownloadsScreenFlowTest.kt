package com.animo.app.ui.flow

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.animo.app.download.DownloadEntry
import com.animo.app.download.DownloadStatus
import com.animo.app.ui.downloads.DownloadsScreenContent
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
class DownloadsScreenFlowTest {

    @get:Rule
    val compose = createComposeRule()

    private val mb = 1024L * 1024L

    private fun entry(
        id: String = "1001:SUB",
        animeTitle: String = "Frieren",
        episodeNumber: Int = 1,
        episodeTitle: String = "The Journey's End",
        status: DownloadStatus = DownloadStatus.DONE,
        server: Int? = 2,
        qualityLabel: String = "720p",
        bytesDone: Long = 0L,
        bytesTotal: Long = 0L,
        progress: Float = 0f,
        speedBps: Long = 0L,
        error: String? = null,
        note: String? = null,
        createdAtMs: Long = 1_000L,
    ) = DownloadEntry(
        id = id,
        animeId = 1,
        animeTitle = animeTitle,
        episodeId = 1_001L,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        audio = "SUB",
        server = server,
        languageLabel = "",
        targetHeight = 720,
        qualityLabel = qualityLabel,
        status = status,
        bytesDone = bytesDone,
        bytesTotal = bytesTotal,
        progress = progress,
        speedBps = speedBps,
        error = error,
        note = note,
        createdAtMs = createdAtMs,
    )

    private fun setContent(
        entries: List<DownloadEntry>,
        onBack: () -> Unit = {},
        onPlay: (DownloadEntry) -> Unit = {},
        onOpenWith: (DownloadEntry) -> Unit = {},
        onRetry: (DownloadEntry) -> Unit = {},
        onChangeServer: (DownloadEntry) -> Unit = {},
        onDelete: (DownloadEntry) -> Unit = {},
    ) {
        compose.setContent {
            AnimoTheme {
                DownloadsScreenContent(
                    entries = entries,
                    onBack = onBack,
                    onPlay = onPlay,
                    onOpenWith = onOpenWith,
                    onRetry = onRetry,
                    onChangeServer = onChangeServer,
                    onDelete = onDelete,
                )
            }
        }
    }

    @Test
    fun `empty downloads list shows the empty state and back arrow works`() {
        var backs = 0
        setContent(entries = emptyList(), onBack = { backs++ })

        compose.onNodeWithText("Downloads").assertIsDisplayed()
        compose.onNodeWithText("No downloads yet").assertIsDisplayed()
        compose.onNodeWithText("Download an episode, or a YouTube video or song, to watch it offline").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(1, backs)
    }

    @Test
    fun `finished download shows its details and Play Open with and Delete call back`() {
        val done = entry(bytesTotal = 120L * mb, progress = 1f)
        val played = mutableListOf<DownloadEntry>()
        val opened = mutableListOf<DownloadEntry>()
        val deleted = mutableListOf<DownloadEntry>()
        setContent(
            entries = listOf(done),
            onPlay = { played += it },
            onOpenWith = { opened += it },
            onDelete = { deleted += it },
        )

        compose.onNodeWithText("Frieren").assertIsDisplayed()
        compose.onNodeWithText("The Journey's End").assertIsDisplayed()
        compose.onNodeWithText("S1 · E1").assertIsDisplayed()
        compose.onNodeWithText("SUB").assertIsDisplayed()
        compose.onNodeWithText("S2").assertIsDisplayed()
        compose.onNodeWithText("720p").assertIsDisplayed()
        compose.onNodeWithText("120 MB").assertIsDisplayed()

        compose.onNodeWithContentDescription("Play").performClick()
        compose.onNodeWithContentDescription("Open with…").performClick()
        compose.onNodeWithContentDescription("Delete").performClick()

        assertEquals(listOf(done), played)
        assertEquals(listOf(done), opened)
        assertEquals(listOf(done), deleted)
    }

    @Test
    fun `running download shows percent size speed time left and cancel and change server`() {
        val running = entry(
            id = "1002:SUB",
            animeTitle = "One Piece",
            episodeNumber = 5,
            episodeTitle = "Romance Dawn",
            status = DownloadStatus.RUNNING,
            server = 1,
            qualityLabel = "480p",
            bytesDone = 50L * mb,
            bytesTotal = 100L * mb,
            progress = 0.5f,
            speedBps = 1L * mb,
            createdAtMs = 2_000L,
        )
        val changed = mutableListOf<DownloadEntry>()
        val cancelled = mutableListOf<DownloadEntry>()
        setContent(
            entries = listOf(running),
            onChangeServer = { changed += it },
            onDelete = { cancelled += it },
        )

        compose.onNodeWithText("One Piece").assertIsDisplayed()
        compose.onNodeWithText("S1 · E5").assertIsDisplayed()
        compose.onNodeWithText("50%").assertIsDisplayed()
        compose.onNodeWithText("50 MB / 100 MB").assertIsDisplayed()
        compose.onNodeWithText("1.0 MB/s").assertIsDisplayed()
        compose.onNodeWithText("50 s left").assertIsDisplayed()

        compose.onNodeWithContentDescription("Change server").performClick()
        compose.onNodeWithContentDescription("Cancel").performClick()

        assertEquals(listOf(running), changed)
        assertEquals(listOf(running), cancelled)
    }

    @Test
    fun `failed download shows error and note and retry change server delete call back`() {
        val failed = entry(
            id = "1003:SUB",
            status = DownloadStatus.FAILED,
            error = "Network lost",
            note = "Server 4 failed · switched to Server 1",
            createdAtMs = 3_000L,
        )
        val retried = mutableListOf<DownloadEntry>()
        val changed = mutableListOf<DownloadEntry>()
        val deleted = mutableListOf<DownloadEntry>()
        setContent(
            entries = listOf(failed),
            onRetry = { retried += it },
            onChangeServer = { changed += it },
            onDelete = { deleted += it },
        )

        compose.onNodeWithText("Frieren").assertIsDisplayed()
        compose.onNodeWithText("S1 · E1").assertIsDisplayed()
        compose.onNodeWithText("Network lost").assertIsDisplayed()
        compose.onNodeWithText("Server 4 failed · switched to Server 1").assertIsDisplayed()

        compose.onNodeWithContentDescription("Retry").performClick()
        compose.onNodeWithContentDescription("Change server").performClick()
        compose.onNodeWithContentDescription("Delete").performClick()

        assertEquals(listOf(failed), retried)
        assertEquals(listOf(failed), changed)
        assertEquals(listOf(failed), deleted)
    }

    @Test
    fun `downloads are grouped season wise and each card shows its own episode name`() {
        val seasonOne = entry(
            id = "2001:SUB",
            animeTitle = "Blue Box",
            episodeNumber = 5,
            episodeTitle = "Episode 5",
            server = 3,
            createdAtMs = 1_000L,
        )
        val seasonTwo = entry(
            id = "2002:SUB",
            animeTitle = "Blue Box Season 2",
            episodeNumber = 5,
            episodeTitle = "S2 · Ep 5 · The Final Match",
            server = 3,
            createdAtMs = 2_000L,
        )
        val cinemeta = entry(
            id = "2003:SUB",
            animeTitle = "Blue Box",
            episodeNumber = 9,
            episodeTitle = "S1 · Ep 9 · Komaro and the Zoo / Arisu in No-Bra-Land",
            server = 3,
            createdAtMs = 3_000L,
        )
        setContent(entries = listOf(seasonOne, seasonTwo, cinemeta))

        assertEquals(2, compose.onAllNodesWithText("Blue Box").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("Blue Box")[0].assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithText("S1").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("S2").fetchSemanticsNodes().size)

        compose.onNodeWithText("Episode 5").assertIsDisplayed()
        compose.onNodeWithText("The Final Match").assertIsDisplayed()
        compose.onNodeWithText("Komaro and the Zoo / Arisu in No-Bra-Land").assertIsDisplayed()
        compose.onNodeWithText("S1 · E5").assertIsDisplayed()
        compose.onNodeWithText("S1 · E9").assertIsDisplayed()
        compose.onNodeWithText("S2 · E5").assertIsDisplayed()
    }
}
