package com.animo.app.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeIgnoredTest {

    private fun videos(vararg ids: String) = ids.map { YoutubeVideo(id = it, title = it) }

    private fun List<YoutubeVideo>.ids() = map { it.id }

    @Test
    fun addPrependsAndDropsAnOlderCopy() {
        val items = YoutubeIgnored.add(YoutubeIgnored.add(emptyList(), "a"), "b")

        assertEquals(listOf("b", "a"), items)
        assertEquals(listOf("a", "b"), YoutubeIgnored.add(items, "a"))
    }

    @Test
    fun addIgnoresABlankIdAndTrims() {
        assertEquals(emptyList<String>(), YoutubeIgnored.add(emptyList(), "   "))
        assertEquals(listOf("a"), YoutubeIgnored.add(listOf("a"), " "))
        assertEquals(listOf("a"), YoutubeIgnored.add(emptyList(), " a "))
    }

    @Test
    fun theListIsCappedDroppingTheOldest() {
        var items = emptyList<String>()
        repeat(YoutubeIgnored.IgnoredLimit + 5) { index ->
            items = YoutubeIgnored.add(items, "v$index")
        }

        assertEquals(YoutubeIgnored.IgnoredLimit, items.size)
        assertEquals("v${YoutubeIgnored.IgnoredLimit + 4}", items.first())
        assertEquals("v5", items.last())
    }

    @Test
    fun serializationRoundTripsAndToleratesBadData() {
        val items = listOf("b", "a")

        assertEquals(items, YoutubeIgnored.decode(YoutubeIgnored.encode(items)))
        assertTrue(YoutubeIgnored.decode(null).isEmpty())
        assertTrue(YoutubeIgnored.decode("  ").isEmpty())
        assertTrue(YoutubeIgnored.decode("not json").isEmpty())
        assertTrue(YoutubeIgnored.decode("{\"id\":\"a\"}").isEmpty())
    }

    @Test
    fun oneBadElementDoesNotCostTheWholeList() {
        val raw = """["a", 7, null, "", "  ", "b", "a", {"x":1}]"""

        assertEquals(listOf("a", "b"), YoutubeIgnored.decode(raw))
    }

    @Test
    fun theDecodeIsCappedToo() {
        val raw = (0 until YoutubeIgnored.IgnoredLimit + 10).joinToString(",", "[", "]") { index ->
            "\"v$index\""
        }

        assertEquals(YoutubeIgnored.IgnoredLimit, YoutubeIgnored.decode(raw).size)
    }

    @Test
    fun filterDropsIgnoredIdsAndKeepsOrder() {
        val list = videos("a", "b", "c")

        assertEquals(listOf("a", "c"), YoutubeIgnored.filter(list, setOf("b")).ids())
        assertEquals(listOf("b", "c"), YoutubeIgnored.filter(videos("b", "c"), setOf("a")).ids())
        assertEquals(listOf("a", "b", "c"), YoutubeIgnored.filter(list, emptySet()).ids())
        assertTrue(YoutubeIgnored.filter(list, setOf("a", "b", "c")).isEmpty())
    }

    @Test
    fun addChannelPrependsTrimsAndIgnoresBlank() {
        val empty = emptySet<String>()

        assertEquals(setOf("chan"), YoutubeIgnored.addChannel(empty, " chan "))
        assertEquals(empty, YoutubeIgnored.addChannel(empty, "   "))
        assertEquals(empty, YoutubeIgnored.addChannel(empty, ""))
        assertEquals(
            listOf("b", "a"),
            YoutubeIgnored.addChannel(setOf("a"), "b").toList(),
        )
        assertEquals(
            listOf("a", "b"),
            YoutubeIgnored.addChannel(setOf("b", "a"), "a").toList(),
        )
    }

    @Test
    fun theChannelSetIsCappedKeepingTheNewest() {
        var ids = emptySet<String>()
        repeat(YoutubeIgnored.IgnoredChannelLimit + 5) { index ->
            ids = YoutubeIgnored.addChannel(ids, "c$index")
        }

        assertEquals(YoutubeIgnored.IgnoredChannelLimit, ids.size)
        assertTrue("c${YoutubeIgnored.IgnoredChannelLimit + 4}" in ids)
        assertTrue("c0" !in ids)
        assertTrue("c4" !in ids)
    }

    @Test
    fun removeVideoAndRemoveChannelDropOnlyTheGivenId() {
        assertEquals(setOf("a"), YoutubeIgnored.removeVideo(setOf("a", "b"), "b"))
        assertEquals(setOf("a", "b"), YoutubeIgnored.removeVideo(setOf("a", "b"), "z"))
        assertEquals(setOf("a", "b"), YoutubeIgnored.removeVideo(setOf("a", "b"), "  "))
        assertEquals(setOf("a"), YoutubeIgnored.removeChannel(setOf("a", "b"), " b "))
        assertEquals(emptySet<String>(), YoutubeIgnored.removeChannel(setOf("a"), "a"))
    }

    @Test
    fun channelSetSerializationRoundTripsAndToleratesBadData() {
        val ids = setOf("b", "a")

        assertEquals(ids, YoutubeIgnored.decodeSet(YoutubeIgnored.encode(ids)))
        assertTrue(YoutubeIgnored.decodeSet(null).isEmpty())
        assertTrue(YoutubeIgnored.decodeSet("not json").isEmpty())
        assertEquals(
            setOf("a", "b"),
            YoutubeIgnored.decodeSet("""["a", 7, "", "b", "a"]"""),
        )
    }

    @Test
    fun filterByChannelDropsVideosOfIgnoredChannels() {
        val list = listOf(
            YoutubeVideo(id = "a", title = "a", channelId = "c1"),
            YoutubeVideo(id = "b", title = "b", channelId = "c2"),
            YoutubeVideo(id = "c", title = "c", channelId = null),
            YoutubeVideo(id = "d", title = "d", channelId = "c1"),
        )

        assertEquals(
            listOf("b", "c"),
            YoutubeIgnored.filter(list, emptySet(), setOf("c1")).ids(),
        )
        assertEquals(
            listOf("b", "c"),
            YoutubeIgnored.filter(list, setOf("a"), setOf("c1")).ids(),
        )
        assertEquals(
            listOf("a", "b", "c", "d"),
            YoutubeIgnored.filter(list, emptySet(), emptySet()).ids(),
        )
        assertTrue(YoutubeIgnored.filter(list, setOf("b", "c"), setOf("c1")).isEmpty())
    }
}
