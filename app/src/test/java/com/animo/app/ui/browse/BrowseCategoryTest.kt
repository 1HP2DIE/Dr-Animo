package com.animo.app.ui.browse

import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Home category shortcuts map onto the exact local filters the viewer expects. */
class BrowseCategoryTest {

    @Test
    fun `anime preset shows anime only`() {
        assertEquals(Filters(kinds = setOf(ContentKind.ANIME)), BrowseCategory.ANIME.presetFilters())
    }

    @Test
    fun `dubbed en preset is English-dub anime from the original catalogue`() {
        val filters = BrowseCategory.DUBBED_EN.presetFilters()!!
        assertEquals(setOf(ContentKind.ANIME), filters.kinds)
        assertTrue(filters.hasDub)
        assertEquals(setOf("ja"), filters.languages)
        assertTrue(filters.providers.isEmpty())
    }

    @Test
    fun `hindi anime preset filters the Hindi catalogue`() {
        val filters = BrowseCategory.HINDI_ANIME.presetFilters()!!
        assertEquals(setOf(ContentKind.ANIME), filters.kinds)
        assertEquals(setOf(Providers.HINDI), filters.providers)
        assertFalse(filters.hasDub)
    }

    @Test
    fun `movies preset is every film and movies hi narrows to Hindi`() {
        assertEquals(Filters(kinds = setOf(ContentKind.MOVIE)), BrowseCategory.MOVIES.presetFilters())
        val hi = BrowseCategory.MOVIES_HI.presetFilters()!!
        assertEquals(setOf(ContentKind.MOVIE), hi.kinds)
        assertEquals(setOf("hi"), hi.languages)
        assertNull(hi.providers.ifEmpty { null })
    }

    @Test
    fun `dramas preset narrows to series drama titles`() {
        val filters = BrowseCategory.DRAMAS.presetFilters()!!
        assertEquals(setOf(ContentKind.SERIES), filters.kinds)
        assertEquals(setOf("Drama"), filters.genres)
        assertTrue(filters.providers.isEmpty())
        assertFalse(filters.hindiOnly)
    }

    @Test
    fun `categories tile has no preset and opens the filter sheet`() {
        assertNull(BrowseCategory.CATEGORIES.presetFilters())
        assertTrue(BrowseCategory.CATEGORIES.opensCategoriesSheet)
        assertFalse(BrowseCategory.ANIME.opensCategoriesSheet)
    }

    @Test
    fun `keys round-trip and unknown keys are ignored`() {
        BrowseCategory.entries.forEach { category ->
            assertEquals(category, BrowseCategory.fromKey(category.key))
        }
        assertNull(BrowseCategory.fromKey(null))
        assertNull(BrowseCategory.fromKey(""))
        assertNull(BrowseCategory.fromKey("not-a-category"))
    }
}
