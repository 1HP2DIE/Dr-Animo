package com.animo.app.player.fallback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for the Castle/NetMirror/MovieBox title matcher: a provider row that is only a
 * truncated prefix of the wanted title ("The Great" for "The Great Mouse Detective") must not be
 * accepted and play the wrong film.
 */
class FallbackMatchTest {

    @Test
    fun `truncated provider titles do not match the wanted title`() {
        val wanted = "The Great Mouse Detective"
        assertEquals(Int.MIN_VALUE, FallbackMatch.scoreTitle("The Great", wanted))
        assertEquals(Int.MIN_VALUE, FallbackMatch.scoreTitle("Mouse", wanted))
        assertEquals(Int.MIN_VALUE, FallbackMatch.scoreTitle("The Pet Detective", wanted))
        assertEquals(Int.MIN_VALUE, FallbackMatch.scoreTitle("The Ghost Detective", wanted))
        assertEquals(Int.MIN_VALUE, FallbackMatch.scoreTitle("The Great Flood", wanted))
    }

    @Test
    fun `decorated provider titles still match`() {
        assertTrue(FallbackMatch.scoreTitle("The Great Mouse Detective (1986)", "The Great Mouse Detective") >= 60)
        assertTrue(FallbackMatch.scoreTitle("Fight Club [Hindi]", "Fight Club") >= 60)
        assertTrue(FallbackMatch.scoreTitle("Shang-Chi and the Legend of the Ten Rings", "Shang-Chi") >= 60)
        assertEquals(100, FallbackMatch.scoreTitle("Fight Club", "Fight Club"))
    }

    @Test
    fun `year and shape tie-breakers pick the right row`() {
        // exact title 100 + matching year 30 + matching movie/series shape 15
        assertEquals(
            145,
            FallbackMatch.score(
                "Fight Club", "Fight Club", 1999, 1999,
                candidateIsSeries = false, wantedIsSeries = false,
            ),
        )
        assertTrue(
            FallbackMatch.score("Wednesday", "Wednesday", 2022, 2022, true, true) >
                FallbackMatch.score("Wednesday", "Wednesday", 2022, 2022, false, true),
        )
    }
}
