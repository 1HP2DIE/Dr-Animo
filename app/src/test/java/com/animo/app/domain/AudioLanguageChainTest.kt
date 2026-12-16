package com.animo.app.domain

import com.animo.app.domain.model.AudioLanguageChain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioLanguageChainTest {

    @Test
    fun `empty or missing storage means unset and leaves selection alone`() {
        assertEquals(emptyList<String>(), AudioLanguageChain.parse(null))
        assertEquals(emptyList<String>(), AudioLanguageChain.parse(""))
        assertNull(
            AudioLanguageChain.select(
                preferred = emptyList(),
                options = listOf("ja", "en"),
                languageOf = { it },
            ),
        )
    }

    @Test
    fun `parse and format preserve order and normalise aliases`() {
        val parsed = AudioLanguageChain.parse("hindi, English ,hin, ja, garbage, original")
        assertEquals(listOf("hi", "en", "ja", "original"), parsed)
        assertEquals("hi,en,ja,original", AudioLanguageChain.format(parsed))
        assertEquals("Original", AudioLanguageChain.label("orig"))
        assertEquals("Hindi", AudioLanguageChain.label("hin"))
    }

    @Test
    fun `select picks the first preferred language available`() {
        val available = listOf("ja", "eng", "hin")
        assertEquals(
            "hin",
            AudioLanguageChain.select(AudioLanguageChain.parse("hi,en"), available) { it },
        )
        assertEquals(
            "eng",
            AudioLanguageChain.select(AudioLanguageChain.parse("ta,en,hi"), available) { it },
        )
        assertEquals(
            "jpn",
            AudioLanguageChain.select(AudioLanguageChain.parse("ja,en"), listOf("jpn", "eng")) { it },
        )
    }

    @Test
    fun `unavailable preferences fall through to the original fallback`() {
        val available = listOf("jpn", "eng")
        assertNull(
            AudioLanguageChain.select(AudioLanguageChain.parse("hi,ta"), available) { it },
        )
        assertNull(
            AudioLanguageChain.select(AudioLanguageChain.parse("hi,original,en"), available) { it },
        )
    }

    @Test
    fun `tracks without a language never match`() {
        assertNull(
            AudioLanguageChain.select(
                preferred = listOf("en"),
                options = listOf<Pair<String, String?>>("a" to null, "b" to "und"),
                languageOf = { it.second?.takeIf { code -> code != "und" } },
            ),
        )
        assertEquals(
            "b",
            AudioLanguageChain.select(
                preferred = listOf("hin"),
                options = listOf<Pair<String, String?>>("a" to null, "b" to "hin"),
                languageOf = { it.second },
            )?.first,
        )
    }
}
