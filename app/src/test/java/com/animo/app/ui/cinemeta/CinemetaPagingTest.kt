package com.animo.app.ui.cinemeta

import com.animo.app.data.local.FilterSql
import com.animo.app.domain.model.Anime
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers
import com.animo.app.domain.model.SortOrder
import com.animo.app.ui.flow.testAnime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Cinemeta browse page's paging window and the query it reuses from Browse. */
class CinemetaPagingTest {

    private fun rows(count: Int): List<Anime> = (0 until count).map { index ->
        testAnime(id = -2_100_000_001 - index)
    }

    @Test
    fun `first page asks for one visible slice plus one probe row`() {
        assertEquals(
            listOf(CinemetaSlice(limit = 61, offset = 0)),
            CinemetaPaging.slicesFor(pages = 1),
        )
    }

    @Test
    fun `next page grows the window from offset zero`() {
        assertEquals(
            listOf(CinemetaSlice(limit = 121, offset = 0)),
            CinemetaPaging.slicesFor(pages = 2),
        )
    }

    @Test
    fun `large windows are split into max-limit chunks in order`() {
        val pages = 17 // 1_020 visible + probe = 1_021 -> 1_000 + 21
        assertEquals(
            listOf(
                CinemetaSlice(limit = FilterSql.MAX_LIMIT, offset = 0),
                CinemetaSlice(limit = 21, offset = FilterSql.MAX_LIMIT),
            ),
            CinemetaPaging.slicesFor(pages),
        )
    }

    @Test
    fun `pages are clamped to the maximum`() {
        val slices = CinemetaPaging.slicesFor(pages = CinemetaPaging.MAX_PAGES + 5)
        assertEquals(
            listOf(
                CinemetaSlice(limit = 1_000, offset = 0),
                CinemetaSlice(limit = 1_000, offset = 1_000),
                CinemetaSlice(limit = 401, offset = 2_000),
            ),
            slices,
        )
        assertEquals(CinemetaPaging.slicesFor(1), CinemetaPaging.slicesFor(0))
    }

    @Test
    fun `probe row reports more and is trimmed from the page`() {
        val withProbe = CinemetaPaging.pageOf(rows(61), pages = 1)
        assertEquals(60, withProbe.items.size)
        assertTrue(withProbe.hasMore)

        val exactEnd = CinemetaPaging.pageOf(rows(60), pages = 1)
        assertEquals(60, exactEnd.items.size)
        assertFalse(exactEnd.hasMore)

        val short = CinemetaPaging.pageOf(rows(7), pages = 1)
        assertEquals(7, short.items.size)
        assertFalse(short.hasMore)
    }

    @Test
    fun `load more stops at the end and at the page cap`() {
        assertTrue(CinemetaPaging.canLoadMore(hasMore = true, pages = 1, loadInFlight = false))
        assertFalse(CinemetaPaging.canLoadMore(hasMore = false, pages = 1, loadInFlight = false))
        assertFalse(CinemetaPaging.canLoadMore(hasMore = true, pages = CinemetaPaging.MAX_PAGES, loadInFlight = false))
        assertFalse(CinemetaPaging.canLoadMore(hasMore = true, pages = 1, loadInFlight = true))
    }

    @Test
    fun `filters target the Cinemeta provider with an optional kind and newest-first order`() {
        val all = cinemetaFilters(null)
        assertEquals(Filters(providers = setOf(Providers.CINEMETA), sort = SortOrder.RECENT), all)

        val movies = cinemetaFilters(ContentKind.MOVIE)
        assertEquals(setOf(ContentKind.MOVIE), movies.kinds)
        assertEquals(setOf(Providers.CINEMETA), movies.providers)
        assertEquals(SortOrder.RECENT, movies.sort)
    }

    @Test
    fun `generic browse statement binds provider and kind and sorts newest first`() {
        val query = FilterSql.build(
            match = null,
            filters = cinemetaFilters(ContentKind.SERIES),
            limit = 61,
            offset = 0,
        )

        assertTrue(query.sql.contains("AND a.providerId IN (?)"))
        assertTrue(query.sql.contains("AND a.contentKind IN (?)"))
        assertTrue(
            query.sql.endsWith("ORDER BY a.updatedAtEpoch DESC, a.id DESC\nLIMIT ? OFFSET ?"),
        )
        assertEquals(
            listOf<Any?>(ContentKind.SERIES.name, Providers.CINEMETA, 61, 0),
            query.args,
        )
    }
}
