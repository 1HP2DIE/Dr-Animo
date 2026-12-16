package com.animo.app.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadPresentationTest {

    @Test
    fun `quality cards use the actual variant height and a readable tier`() {
        assertEquals("1080p", DownloadPresentation.title("ignored label", 1080))
        assertEquals("720p", DownloadPresentation.title("ignored label", 720))
        assertEquals("480p", DownloadPresentation.title("ignored label", 480))
        assertEquals("Original", DownloadPresentation.title("Original", 0))

        assertEquals(DownloadQualityTier.FULL_HD, DownloadPresentation.tier(1080))
        assertEquals(DownloadQualityTier.HD, DownloadPresentation.tier(720))
        assertEquals(DownloadQualityTier.SD, DownloadPresentation.tier(480))
        assertEquals(DownloadQualityTier.LOW, DownloadPresentation.tier(360))
        assertEquals(DownloadQualityTier.ORIGINAL, DownloadPresentation.tier(0))

        val card = DownloadPresentation.card("1080p", 1080)
        assertEquals("1080p", card.title)
        assertEquals(1080, card.height)
        assertEquals(DownloadQualityTier.FULL_HD, card.tier)
    }

    @Test
    fun `bitrate is shown in one-decimal Mbps only when the variant reports it`() {
        assertEquals("5.0", DownloadPresentation.bitrateMbps(5_000_000L))
        assertEquals("3.5", DownloadPresentation.bitrateMbps(3_500_000L))
        assertEquals("0.8", DownloadPresentation.bitrateMbps(800_000L))
        assertNull(DownloadPresentation.bitrateMbps(0L))
        assertNull(DownloadPresentation.bitrateMbps(-1L))
    }
}
