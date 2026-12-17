package com.animo.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerTuningTest {

    private fun server(
        number: Int,
        reachable: Boolean = true,
        languages: List<LanguageRow> = listOf(LanguageRow("sub", "Sub")),
    ) = ServerRow(
        number = number,
        label = "Server $number",
        reachable = reachable,
        languages = languages,
    )

    @Test
    fun `usable servers drop unreachable and language-less rows`() {
        val tuning = PlayerTuning(
            servers = listOf(
                server(1),
                server(2, reachable = false, languages = listOf(LanguageRow("hi", "Hindi"))),
                server(3, languages = emptyList()),
                server(4, languages = listOf(LanguageRow("hi", "Hindi"), LanguageRow("en", "English"))),
            ),
        )

        assertEquals(listOf(1, 4), tuning.usableServers.map { it.number })
    }

    @Test
    fun `server usability needs both reachability and a language`() {
        assertTrue(server(1).isUsable)
        assertFalse(server(2, reachable = false).isUsable)
        assertFalse(server(3, languages = emptyList()).isUsable)
    }
}
