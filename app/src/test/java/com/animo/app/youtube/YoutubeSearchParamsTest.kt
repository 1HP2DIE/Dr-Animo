package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the search `params` protobuf encoder against real `sp=` values YouTube's search page ships
 * (videos-only `EgIQAQ==`, channels `EgIQAg==`, playlists `EgIQAw==`, today `EgQIAhAB`,
 * videos + this week `EgQIAxAB`, videos + 4K `EgQQAXAB`, videos + HD `EgQQASAB`,
 * videos + HD + 4K `EgYQASABcAE=`, sort by upload date + videos `CAISAhAB`).
 */
class YoutubeSearchParamsTest {

    @Test
    fun `default filters encode the existing videos-only filter`() {
        val filters = YoutubeSearchFilters()
        assertTrue(filters.isDefault)
        assertEquals(0, filters.filterCount)
        assertEquals(YoutubeClient.VIDEO_FILTER, filters.params())
        assertEquals("EgIQAQ%3D%3D", filters.params())
    }

    @Test
    fun `each result type encodes its anchor value`() {
        assertEquals("EgIQAQ%3D%3D", YoutubeSearchFilters(type = YoutubeSearchType.VIDEO).params())
        assertEquals(
            YoutubeClient.CHANNEL_FILTER,
            YoutubeSearchFilters(type = YoutubeSearchType.CHANNEL).params(),
        )
        assertEquals("EgIQAg%3D%3D", YoutubeSearchFilters(type = YoutubeSearchType.CHANNEL).params())
        assertEquals("EgIQAw%3D%3D", YoutubeSearchFilters(type = YoutubeSearchType.PLAYLIST).params())
        assertEquals("EgIQBA%3D%3D", YoutubeSearchFilters(type = YoutubeSearchType.MOVIE).params())
    }

    @Test
    fun `upload date windows encode sorted ascending with the video type`() {
        assertEquals("EgQIARAB", YoutubeSearchFilters(uploadDate = YoutubeUploadDate.LAST_HOUR).params())
        assertEquals("EgQIAhAB", YoutubeSearchFilters(uploadDate = YoutubeUploadDate.TODAY).params())
        assertEquals("EgQIAxAB", YoutubeSearchFilters(uploadDate = YoutubeUploadDate.LAST_WEEK).params())
        assertEquals("EgQIBBAB", YoutubeSearchFilters(uploadDate = YoutubeUploadDate.LAST_MONTH).params())
        assertEquals("EgQIBRAB", YoutubeSearchFilters(uploadDate = YoutubeUploadDate.LAST_YEAR).params())
    }

    @Test
    fun `duration buckets use the current youtube values 4 5 and 2`() {
        assertEquals("EgQQARgE", YoutubeSearchFilters(duration = YoutubeSearchDuration.SHORT).params())
        assertEquals("EgQQARgF", YoutubeSearchFilters(duration = YoutubeSearchDuration.MEDIUM).params())
        assertEquals("EgQQARgC", YoutubeSearchFilters(duration = YoutubeSearchDuration.LONG).params())
    }

    @Test
    fun `sort orders encode the prioritize field before the filters message`() {
        assertEquals("CAESAhAB", YoutubeSearchFilters(sort = YoutubeSearchSort.RATING).params())
        assertEquals("CAISAhAB", YoutubeSearchFilters(sort = YoutubeSearchSort.UPLOAD_DATE).params())
        assertEquals("CAMSAhAB", YoutubeSearchFilters(sort = YoutubeSearchSort.VIEW_COUNT).params())
    }

    @Test
    fun `each feature encodes its verified field number`() {
        assertEquals("EgQQAUAB", YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.LIVE)).params())
        assertEquals("EgQQAXAB", YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.FOUR_K)).params())
        assertEquals("EgQQASAB", YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.HD)).params())
        assertEquals(
            "EgQQASgB",
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.SUBTITLES)).params(),
        )
        assertEquals(
            "EgQQATAB",
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.CREATIVE_COMMONS)).params(),
        )
        assertEquals(
            "EgQQAXgB",
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.THREE_SIXTY)).params(),
        )
        assertEquals(
            "EgUQAcgBAQ%3D%3D",
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.HDR)).params(),
        )
        assertEquals(
            "EgUQAdABAQ%3D%3D",
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.VR180)).params(),
        )
    }

    @Test
    fun `features are encoded in ascending field order regardless of set order`() {
        val expected = "EgYQASABcAE%3D"
        assertEquals(
            expected,
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.HD, YoutubeSearchFeature.FOUR_K))
                .params(),
        )
        assertEquals(
            expected,
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.FOUR_K, YoutubeSearchFeature.HD))
                .params(),
        )

        val all = YoutubeSearchFilters(features = YoutubeSearchFeature.entries.toSet()).params()
        assertEquals("EhQQASABKAEwAUABcAF4AcgBAdABAQ%3D%3D", all)
    }

    @Test
    fun `combined filters encode sort upload date today 4k long duration`() {
        val filters = YoutubeSearchFilters(
            sort = YoutubeSearchSort.UPLOAD_DATE,
            uploadDate = YoutubeUploadDate.TODAY,
            duration = YoutubeSearchDuration.LONG,
            features = setOf(YoutubeSearchFeature.FOUR_K),
        )
        assertNotNull(filters.params())
        assertEquals("CAISCAgCEAEYAnAB", filters.params())
    }

    @Test
    fun `filter count and default flag track every non-default selection`() {
        val filters = YoutubeSearchFilters(
            sort = YoutubeSearchSort.VIEW_COUNT,
            uploadDate = YoutubeUploadDate.LAST_MONTH,
            type = YoutubeSearchType.PLAYLIST,
            duration = YoutubeSearchDuration.SHORT,
            features = setOf(YoutubeSearchFeature.HD, YoutubeSearchFeature.SUBTITLES),
        )
        assertFalse(filters.isDefault)
        assertEquals(6, filters.filterCount)

        assertFalse(YoutubeSearchFilters(type = YoutubeSearchType.CHANNEL).isDefault)
        assertEquals(1, YoutubeSearchFilters(type = YoutubeSearchType.CHANNEL).filterCount)
        assertEquals(1, YoutubeSearchFilters(sort = YoutubeSearchSort.RATING).filterCount)
        assertEquals(1, YoutubeSearchFilters(uploadDate = YoutubeUploadDate.TODAY).filterCount)
        assertEquals(1, YoutubeSearchFilters(duration = YoutubeSearchDuration.LONG).filterCount)
        assertEquals(
            1,
            YoutubeSearchFilters(features = setOf(YoutubeSearchFeature.HD)).filterCount,
        )
    }
}
