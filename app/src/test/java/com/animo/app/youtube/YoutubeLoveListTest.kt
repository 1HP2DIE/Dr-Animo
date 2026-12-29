package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeLoveListTest {

    private fun video(id: String) = YoutubeVideo(id = id, title = id)

    private fun List<YoutubeLovedItem>.ids() = map { it.video.id }

    private fun love(
        items: List<YoutubeLovedItem>,
        id: String,
        now: Long,
        music: Boolean = false,
    ) = YoutubeLoveList.toggle(items, video(id), music, now)

    @Test
    fun toggleAddsAndThenRemoves() {
        val added = love(emptyList(), "a", now = 1L)
        assertEquals(listOf("a"), added.ids())
        assertTrue(love(added, "a", now = 2L).isEmpty())
    }

    @Test
    fun removalGoesByIdWhateverTheMusicFlagSays() {
        val added = love(emptyList(), "song", now = 1L, music = true)

        assertTrue(love(added, "song", now = 2L, music = false).isEmpty())
    }

    @Test
    fun aBlankIdIsIgnored() {
        assertTrue(love(emptyList(), "", now = 1L).isEmpty())
    }

    @Test
    fun theNewestLoveComesFirst() {
        val items = love(love(love(emptyList(), "a", 1L), "b", 2L), "c", 3L)

        assertEquals(listOf("c", "b", "a"), items.ids())
    }

    @Test
    fun aBackwardsClockStillPutsTheNewLoveFirst() {
        val items = love(love(love(emptyList(), "a", 30L), "b", 20L), "c", 10L)

        assertEquals(listOf("c", "b", "a"), items.ids())
    }

    @Test
    fun theListIsCappedDroppingTheOldest() {
        var items = emptyList<YoutubeLovedItem>()
        repeat(YoutubeLoveList.LoveLimit + 5) { index ->
            items = love(items, "v$index", now = index.toLong())
        }

        assertEquals(YoutubeLoveList.LoveLimit, items.size)
        assertEquals("v${YoutubeLoveList.LoveLimit + 4}", items.first().video.id)
        assertEquals("v5", items.last().video.id)
    }

    @Test
    fun refreshMergesMetadataAndKeepsTheOrder() {
        val items = love(love(emptyList(), "a", 1L), "b", 2L)
        val fresher = YoutubeVideo(
            id = "a",
            title = "A full title",
            channelId = "chan",
            thumbnailUrl = "https://img/a.jpg",
            durationSeconds = 90,
        )

        val refreshed = YoutubeLoveList.refresh(items, fresher, music = true)

        assertEquals(listOf("b", "a"), refreshed.ids())
        assertEquals(fresher, refreshed.last().video)
        assertTrue(refreshed.last().music)
        assertFalse(refreshed.first().music)
        assertEquals(1L, refreshed.last().lovedAt)
    }

    @Test
    fun refreshNeverErasesStoredMetadataWithBlankFields() {
        val stored = YoutubeVideo(
            id = "a",
            title = "Stored title",
            channelId = "chan",
            channelName = "Channel",
            thumbnailUrl = "https://img/a.jpg",
            durationSeconds = 90,
            durationText = "1:30",
            viewsText = "10 views",
            publishedText = "today",
        )
        val items = listOf(YoutubeLovedItem(stored, music = false, lovedAt = 1L))

        val refreshed = YoutubeLoveList.refresh(
            items,
            YoutubeVideo(id = "a", title = ""),
            music = false,
        ).single()

        assertEquals("Stored title", refreshed.video.title)
        assertEquals(stored, refreshed.video)
    }

    @Test
    fun refreshIgnoresAVideoThatIsNotLovedAndABlankId() {
        val items = love(emptyList(), "a", 1L)

        assertEquals(items, YoutubeLoveList.refresh(items, video("b"), music = true))
        assertEquals(items, YoutubeLoveList.refresh(items, video(""), music = true))
        assertTrue(YoutubeLoveList.refresh(emptyList(), video("a"), music = true).isEmpty())
    }

    @Test
    fun filtersSplitVideosAndSongs() {
        val items = love(love(emptyList(), "clip", 1L), "song", 2L, music = true)

        assertEquals(listOf("song", "clip"), YoutubeLoveList.filter(items, YoutubeLoveFilter.ALL).ids())
        assertEquals(listOf("clip"), YoutubeLoveList.filter(items, YoutubeLoveFilter.VIDEOS).ids())
        assertEquals(listOf("song"), YoutubeLoveList.filter(items, YoutubeLoveFilter.MUSIC).ids())
    }

    @Test
    fun serializationRoundTripsAndToleratesBadData() {
        val items = love(love(emptyList(), "a", 1L), "b", 2L, music = true)

        assertEquals(items, YoutubeLoveList.decode(YoutubeLoveList.encode(items)))
        assertTrue(YoutubeLoveList.decode(null).isEmpty())
        assertTrue(YoutubeLoveList.decode("not json").isEmpty())
        assertFalse(YoutubeLoveList.read(null).unreadable)
        assertFalse(YoutubeLoveList.read("  ").unreadable)
    }

    @Test
    fun oneBadElementDoesNotCostTheWholeList() {
        val raw = """[
            {"video":{"id":"a","title":"A"},"music":false,"lovedAt":1},
            {"video":"broken"},
            {"nonsense":1},
            {"video":{"id":"b","title":"B"},"music":true,"lovedAt":2},
            {"video":{"id":"","title":"blank"}}
        ]"""

        val read = YoutubeLoveList.read(raw)

        assertFalse(read.unreadable)
        assertEquals(listOf("a", "b"), read.items.ids())
        assertTrue(read.items.last().music)
    }

    @Test
    fun unknownKeysAreIgnored() {
        val raw = """[
            {"video":{"id":"a","title":"A","futureField":7},"music":true,"lovedAt":1,"later":"x"},
            {"video":{"id":"b","title":"B"},"music":false,"lovedAt":2}
        ]"""

        val read = YoutubeLoveList.read(raw)

        assertFalse(read.unreadable)
        assertEquals(listOf("a", "b"), read.items.ids())
        assertTrue(read.items.first().music)
    }

    @Test
    fun aDocumentThatIsNotAJsonArrayIsFlaggedUnreadable() {
        listOf("not json", "[{\"video\":", "{\"video\":{\"id\":\"a\"}}", "42").forEach { raw ->
            val read = YoutubeLoveList.read(raw)

            assertTrue(raw, read.unreadable)
            assertTrue(raw, read.items.isEmpty())
        }
    }

    @Test
    fun theDecodeIsCappedToo() {
        val raw = (0 until YoutubeLoveList.LoveLimit + 10).joinToString(",", "[", "]") { index ->
            """{"video":{"id":"v$index","title":"v$index"},"music":false,"lovedAt":$index}"""
        }

        assertEquals(YoutubeLoveList.LoveLimit, YoutubeLoveList.decode(raw).size)
    }
}
