package com.animo.app.download

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Destination rules for downloads: a picked folder when saved, the shared Downloads folder otherwise.
 * The content-URI path cannot be written on the JVM, but parsing and the classic file path can.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DownloadFilesTest {

    @Test
    fun `blank or non-content preferences fall back to the Downloads folder`() {
        assertEquals(DownloadFolder.Downloads, DownloadFolders.parse(null))
        assertEquals(DownloadFolder.Downloads, DownloadFolders.parse(""))
        assertEquals(DownloadFolder.Downloads, DownloadFolders.parse("file:///sdcard/Movies"))
    }

    @Test
    fun `a picked tree URI is restored as the chosen folder`() {
        val saved = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        val parsed = DownloadFolders.parse(saved)
        assertTrue(parsed is DownloadFolder.Chosen)
        assertEquals(Uri.parse(saved), (parsed as DownloadFolder.Chosen).uri)
    }

    @Test
    fun `a content URI counts as finished while a missing plain file does not`() {
        val content = DownloadEntry(
            id = "1:SUB",
            animeId = 1,
            animeTitle = "Show",
            episodeId = 1,
            episodeNumber = 1,
            episodeTitle = "Ep 1",
            audio = "SUB",
            targetHeight = 720,
            status = DownloadStatus.DONE,
            filePath = "content://media/external/downloads/42",
        )
        assertTrue(content.isFinished)
        assertEquals(null, content.file)

        val missing = content.copy(filePath = "/definitely/not/here/E01.mp4")
        assertFalse(missing.isFinished)

        val real = File.createTempFile("animo-entry", ".mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            assertTrue(content.copy(filePath = real.absolutePath).isFinished)
            assertFalse(content.copy(status = DownloadStatus.RUNNING, filePath = real.absolutePath).isFinished)
        } finally {
            real.delete()
        }
    }

    @Test
    fun `playable urls keep content URIs and prefix plain files`() {
        assertEquals("content://media/external/downloads/42", DownloadFiles.playableUrl("content://media/external/downloads/42"))
        assertTrue(DownloadFiles.playableUrl("/tmp/ep.mp4").startsWith("file://"))
    }

    @Test
    fun `mime types follow the file name`() {
        assertEquals("video/x-matroska", DownloadFiles.mimeFor("E01 [SUB 1080p].mkv"))
        assertEquals("video/mp2t", DownloadFiles.mimeFor("E01.ts"))
        assertEquals("application/x-subrip", DownloadFiles.mimeFor("E01.srt"))
        assertEquals("video/mp4", DownloadFiles.mimeFor("E01.mp4"))
    }
}
