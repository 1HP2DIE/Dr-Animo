package com.animo.app.data.remote.provider.kisskh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures are trimmed live captures of the drama catalogue API (`List`, `Search`, `Drama/8714`),
 * so the parser is verified against the real wire shape:
 *
 *  - listing: `{"page","pageSize","totalCount","data":[{episodesCount,label,favoriteID,thumbnail,id,title}]}`
 *  - search: bare array of the same cards
 *  - detail: flat object with `country`, `status`, `type`, `releaseDate`, `episodes[]`, `description`
 */
class KisskhWireTest {

    private fun fixture(name: String): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("kisskh/$name")) { "missing fixture $name" }
            .bufferedReader()
            .use { it.readText() }

    @Test
    fun `parses a listing page with total count and card fields`() {
        val page = KisskhWire.parsePage(fixture("list_page.json"))

        assertEquals(1, page.page)
        assertEquals(3, page.cards.size)
        assertEquals(10_795, page.totalCount)
        assertEquals(3, page.pageSize)
        assertTrue(page.hasNext)
        assertFalse(page.isEmpty)

        val first = page.cards[0]
        assertEquals(9987, first.id)
        assertEquals("Ang Mutya ng Section E - The Muse of Section E", first.title)
        assertEquals(19, first.episodesCount)
        assertTrue(first.poster.startsWith("https://"))
    }

    @Test
    fun `parses a search response as a bare array and as a page wrapper`() {
        val cards = KisskhWire.parseSearch(fixture("search.json"))
        assertEquals(3, cards.size)
        assertEquals(11670, cards[0].id)
        assertEquals("Dangerous Queen", cards[0].title)

        val wrapped = KisskhWire.parseSearch(fixture("list_page.json"))
        assertEquals(3, wrapped.size)
        assertEquals(9987, wrapped[0].id)
    }

    @Test
    fun `parses a drama detail with country status type year and episodes`() {
        val detail = KisskhWire.parseDetail(fixture("drama_8714.json"))
        assertNotNull(detail)
        detail!!
        assertEquals(8714, detail.id)
        assertEquals("Queen of Tears", detail.title)
        assertEquals("South Korea", detail.country)
        assertEquals("Completed", detail.status)
        assertEquals("TVSeries", detail.type)
        assertEquals("2024-03-09T23:18:28", detail.releaseDate)
        assertEquals(2024, detail.year)
        assertEquals(18, detail.episodesCount)
        assertTrue(detail.description.startsWith("Baek Hyun Woo"))
        assertTrue(detail.poster.startsWith("https://"))

        assertEquals(3, detail.episodes.size)
        assertEquals(152947L, detail.episodes[0].id)
        assertEquals(16.2, detail.episodes[0].number, 0.0001)
        assertEquals(5, detail.episodes[0].sub)
        assertEquals(16.1, detail.episodes[1].number, 0.0001)
        assertEquals(16.0, detail.episodes[2].number, 0.0001)
    }

    @Test
    fun `malformed bodies degrade to empty or null`() {
        assertTrue(KisskhWire.parsePage("not json").cards.isEmpty())
        assertTrue(KisskhWire.parsePage("{}").cards.isEmpty())
        assertTrue(KisskhWire.parseSearch("not json").isEmpty())
        assertTrue(KisskhWire.parseSearch("{}").isEmpty())
        assertNull(KisskhWire.parseDetail("not json"))
        assertNull(KisskhWire.parseDetail("{}"))
        assertNull(KisskhWire.parseDetail("""{"id":0,"title":"broken"}"""))
    }

    @Test
    fun `a card with no id is skipped instead of producing a synthetic row`() {
        val page = KisskhWire.parsePage(
            """{"page":1,"pageSize":2,"totalCount":2,"data":[{"title":"No id"},{"id":7,"title":"Kept"}]}""",
        )
        assertEquals(1, page.cards.size)
        assertEquals(7, page.cards[0].id)
        assertFalse(page.hasNext)
    }

    @Test
    fun `a listing with no total metadata keeps the walk open until an empty page`() {
        val page = KisskhWire.parsePage("""{"data":[{"id":4,"title":"A"}]}""")
        assertTrue(page.cards.isNotEmpty())
        assertTrue(page.hasNext)
        assertFalse(KisskhWire.parsePage("""{"data":[]}""").hasNext)
    }
}
