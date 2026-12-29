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
}
