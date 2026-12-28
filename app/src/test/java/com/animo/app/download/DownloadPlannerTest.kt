package com.animo.app.download

import com.animo.app.domain.model.StreamServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * "Best server" for the download sheet.
 *
 * The sheet probes every server that has the chosen language; Auto must pick the one whose saved
 * rendition is best for the selected quality, not blindly the first server.
 */
class DownloadPlannerTest {

    private fun probe(
        server: StreamServer,
        vararg qualities: Pair<Int, Long>,
    ): Probe = Probe(
        source = LanguageSource(server, "id-${server.number}"),
        qualities = qualities.map { (height, bitrate) -> QualityOption("${height}p", height, bitrate) },
        subtitles = emptyList(),
        defaultSubtitle = null,
    )

    @Test
    fun `the server that can deliver the asked height wins over a lower-only server`() {
        val lowOnly = probe(StreamServer.PRIMARY, 480 to 900_000L)
        val full = probe(StreamServer.CASTLE, 1080 to 4_000_000L, 720 to 2_500_000L)

        assertEquals(StreamServer.CASTLE, DownloadPlanner.bestProbe(listOf(lowOnly, full), 720)?.source?.server)
    }

    @Test
    fun `highest picks the server with the tallest rendition`() {
        val hd = probe(StreamServer.PRIMARY, 720 to 2_500_000L)
        val fhd = probe(StreamServer.MOVIEBOX, 1080 to 4_000_000L)

        assertEquals(
            StreamServer.MOVIEBOX,
            DownloadPlanner.bestProbe(listOf(hd, fhd), Int.MAX_VALUE)?.source?.server,
        )
    }

    @Test
    fun `a faster encode of the same height beats a slower one`() {
        val slow = probe(StreamServer.PRIMARY, 720 to 1_200_000L)
        val fast = probe(StreamServer.CASTLE, 720 to 2_800_000L)

        assertEquals(StreamServer.CASTLE, DownloadPlanner.bestProbe(listOf(slow, fast), 720)?.source?.server)
    }

    @Test
    fun `identical renditions fall back to the lower server number`() {
        val seven = probe(StreamServer.MOVIEBOX, 720 to 2_000_000L)
        val two = probe(StreamServer.ALTERNATIVE, 720 to 2_000_000L)

        assertEquals(
            StreamServer.ALTERNATIVE,
            DownloadPlanner.bestProbe(listOf(seven, two), 720)?.source?.server,
        )
    }

    @Test
    fun `a server with no qualities is ignored and an empty list yields null`() {
        val empty = Probe(LanguageSource(StreamServer.PRIMARY, null), emptyList(), emptyList(), null)
        val real = probe(StreamServer.CASTLE, 480 to 800_000L)

        assertEquals(StreamServer.CASTLE, DownloadPlanner.bestProbe(listOf(empty, real), 720)?.source?.server)
        assertNull(DownloadPlanner.bestProbe(listOf(empty), 720))
        assertNull(DownloadPlanner.bestProbe(emptyList(), 720))
    }
}
