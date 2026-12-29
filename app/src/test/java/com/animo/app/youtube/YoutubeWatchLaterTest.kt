package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeWatchLaterTest {

    private fun video(id: String) = YoutubeVideo(id = id, title = id)

    private fun List<YoutubeVideo>.ids() = map { it.id }

    private fun toggle(items: List<YoutubeVideo>, id: String) =
        YoutubeWatchLater.toggle(items, video(id))

    @Test
    fun toggleAddsAndThenRemoves() {
        val added = toggle(emptyList(), "a")
        assertEquals(listOf("a"), added.ids())
        assertTrue(toggle(added, "a").isEmpty())
    }

    @Test
    fun aBlankIdIsIgnored() {
        assertTrue(toggle(emptyList(), "").isEmpty())
        val items = toggle(emptyList(), "a")
        assertEquals(items, toggle(items, ""))
    }

    @Test
    fun theNewestSaveComesFirst() {
        val items = toggle(toggle(toggle(emptyList(), "a"), "b"), "c")

        assertEquals(listOf("c", "b", "a"), items.ids())
    }

    @Test
    fun reSavingAnExistingVideoRemovesItInsteadOfDuplicating() {
        val items = toggle(toggle(emptyList(), "a"), "b")

        assertEquals(listOf("b"), toggle(items, "a").ids())
    }

    @Test
    fun theListIsCappedDroppingTheOldest() {
        var items = emptyList<YoutubeVideo>()
        repeat(YoutubeWatchLater.WatchLaterLimit + 5) { index ->
            items = toggle(items, "v$index")
        }

        assertEquals(YoutubeWatchLater.WatchLaterLimit, items.size)
        assertEquals("v${YoutubeWatchLater.WatchLaterLimit + 4}", items.first().id)
        assertEquals("v5", items.last().id)
    }

    @Test
    fun serializationRoundTrips() {
        val items = toggle(toggle(emptyList(), "a"), "b")
        val full = items.mapIndexed { index, item ->
            item.copy(channelId = "chan$index", durationSeconds = index)
        }

        assertEquals(full, YoutubeWatchLater.decode(YoutubeWatchLater.encode(full)))
    }

    @Test
    fun corruptOrBlankInputDecodesToEmpty() {
        assertTrue(YoutubeWatchLater.decode(null).isEmpty())
        assertTrue(YoutubeWatchLater.decode("  ").isEmpty())
        assertTrue(YoutubeWatchLater.decode("not json").isEmpty())
        assertTrue(YoutubeWatchLater.decode("{\"id\":\"a\"}").isEmpty())
        assertTrue(YoutubeWatchLater.decode("42").isEmpty())
    }

    @Test
    fun oneBadElementDoesNotCostTheWholeList() {
        val raw = """[
            {"id":"a","title":"A"},
            {"id":7},
            {"nonsense":1},
            {"id":"b","title":"B","futureField":true},
            {"id":"","title":"blank"}
        ]"""

        val items = YoutubeWatchLater.decode(raw)

        assertEquals(listOf("a", "b"), items.ids())
        assertFalse(YoutubeWatchLater.decode(raw).any { it.id.isBlank() })
    }

    @Test
    fun duplicatesKeepTheFirstCopy() {
        val raw = """[
            {"id":"a","title":"Newest"},
            {"id":"a","title":"Older"},
            {"id":"b","title":"B"}
        ]"""

        val items = YoutubeWatchLater.decode(raw)

        assertEquals(listOf("a", "b"), items.ids())
        assertEquals("Newest", items.first().title)
    }

    @Test
    fun removeDropsEveryGivenIdAndKeepsOrder() {
        val items = toggle(toggle(toggle(emptyList(), "a"), "b"), "c")

        assertEquals(listOf("c", "a"), YoutubeWatchLater.remove(items, setOf("b")).ids())
        assertEquals(listOf("a"), YoutubeWatchLater.remove(items, setOf("b", "c", "z")).ids())
        assertTrue(YoutubeWatchLater.remove(items, setOf("a", "b", "c")).isEmpty())
        assertEquals(items, YoutubeWatchLater.remove(items, emptySet()))
    }

    @Test
    fun theDecodeIsCappedToo() {
        val raw = (0 until YoutubeWatchLater.WatchLaterLimit + 10).joinToString(",", "[", "]") { index ->
            """{"id":"v$index","title":"v$index"}"""
        }

        assertEquals(YoutubeWatchLater.WatchLaterLimit, YoutubeWatchLater.decode(raw).size)
    }
}
