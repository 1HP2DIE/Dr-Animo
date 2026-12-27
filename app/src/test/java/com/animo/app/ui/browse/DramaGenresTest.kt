package com.animo.app.ui.browse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Drama genre shortcuts are offered only when the live facet vocabulary holds them. */
class DramaGenresTest {

    @Test
    fun `shortcuts follow the preferred order and keep the catalogue's casing`() {
        val present = DramaGenres.present(listOf("action", "Drama", "Romance", "Thriller", "Crunchyroll"))
        assertEquals(listOf("Romance", "Thriller", "action"), present)
    }

    @Test
    fun `absent genres are never offered`() {
        assertTrue(DramaGenres.present(emptyList()).isEmpty())
        assertTrue(DramaGenres.present(listOf("Animation", "Unknown")).isEmpty())
    }

    @Test
    fun `every shortcut is part of the catalogue genre vocabulary`() {
        val fiction = com.animo.app.data.local.KnownGenres
        DramaGenres.SHORTCUTS.forEach { genre ->
            assertTrue("$genre must be in KnownGenres", genre.lowercase() in fiction)
        }
    }
}
