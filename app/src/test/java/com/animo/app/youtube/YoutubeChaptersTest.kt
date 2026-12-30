package com.animo.app.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Chapters from the player response: markers map, description panel, dedupe and ordering. */
class YoutubeChaptersTest {

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `chapters parse from multi markers map sorted by start with runs joined`() {
        val root = obj(
            """
            {
              "playabilityStatus":{"status":"OK"},
              "videoDetails":{"videoId":"abc","title":"T","author":"A","lengthSeconds":"120"},
              "playerOverlay":{"playerOverlayRenderer":{"decoratedPlayerBarRenderer":{"decoratedPlayerBarRenderer":{"playerBar":{"multiMarkersPlayerBarRenderer":{"markersMap":[
                {"key":"DESCRIPTION_CHAPTERS","value":{"chapters":[
                  {"chapterRenderer":{"title":{"simpleText":"Part 2"},"timeRangeStartMillis":60000}},
                  {"chapterRenderer":{"title":{"simpleText":"Intro"},"timeRangeStartMillis":0}},
                  {"chapterRenderer":{"title":{"runs":[{"text":"Part "},{"text":"One"}]},"timeRangeStartMillis":30000}},
                  {"chapterRenderer":{"timeRangeStartMillis":90000}},
                  {"chapterRenderer":{"title":{"simpleText":"Neg"},"timeRangeStartMillis":-1}}
                ]}}
              ]}}}}}}
            }
            """.trimIndent(),
        )

        val chapters = YoutubeParsers.parsePlayer(root, fallbackVideoId = "abc").chapters

        assertEquals(
            listOf(
                YoutubeChapter(0L, "Intro"),
                YoutubeChapter(30_000L, "Part One"),
                YoutubeChapter(60_000L, "Part 2"),
            ),
            chapters,
        )
    }

    @Test
    fun `chapters also read from description macro markers and dedupe start times`() {
        val root = obj(
            """
            {
              "playabilityStatus":{"status":"OK"},
              "videoDetails":{"videoId":"abc","title":"T","author":"A"},
              "engagementPanels":[{"engagementPanelSectionListRenderer":{"content":{"macroMarkersListRenderer":{"contents":[
                {"macroMarkersListItemRenderer":{"title":{"simpleText":"Intro"},"timeRangeStartMillis":0}},
                {"macroMarkersListItemRenderer":{"title":{"simpleText":"Main"},"timeRangeStartMillis":45000}}
              ]}}}}],
              "playerOverlay":{"playerOverlayRenderer":{"chapteredPlayerBarRenderer":{"chapters":[
                {"chapterRenderer":{"title":{"simpleText":"Intro"},"timeRangeStartMillis":0}}
              ]}}}
            }
            """.trimIndent(),
        )

        val chapters = YoutubeParsers.parsePlayer(root, fallbackVideoId = "abc").chapters

        assertEquals(
            listOf(YoutubeChapter(0L, "Intro"), YoutubeChapter(45_000L, "Main")),
            chapters,
        )
    }

    @Test
    fun `watch page chapter rows read start from timeDescription or onTap`() {
        val root = obj(
            """
            {
              "engagementPanels":[{"engagementPanelSectionListRenderer":{"content":{"macroMarkersListRenderer":{"contents":[
                {"macroMarkersListItemRenderer":{"title":{"simpleText":"Evening glow"},"timeDescription":{"simpleText":"0:00"}}},
                {"macroMarkersListItemRenderer":{"title":{"simpleText":"Midnight rain"},"timeDescription":{"simpleText":"1:02:03"}}},
                {"macroMarkersListItemRenderer":{"title":{"simpleText":"Sunrise"},"onTap":{"watchEndpoint":{"startTimeSeconds":90}}}}
              ]}}}}]
            }
            """.trimIndent(),
        )

        val chapters = YoutubeParsers.parseChapters(root)

        assertEquals(
            listOf(
                YoutubeChapter(0L, "Evening glow"),
                YoutubeChapter(90_000L, "Sunrise"),
                YoutubeChapter(3_723_000L, "Midnight rain"),
            ),
            chapters,
        )
    }

    @Test
    fun `no chapter markers means an empty list`() {
        val root = obj(
            """
            {"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"abc","title":"T","author":"A"}}
            """.trimIndent(),
        )

        assertTrue(YoutubeParsers.parsePlayer(root, fallbackVideoId = "abc").chapters.isEmpty())
    }
}
