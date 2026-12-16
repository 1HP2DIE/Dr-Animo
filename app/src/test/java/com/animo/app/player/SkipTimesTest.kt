package com.animo.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipTimesTest {

    @Test
    fun `opening ending and recap are parsed as three marker types`() {
        val body = """{"found":true,"results":[
            {"interval":{"startTime":0,"endTime":96.252},"skipType":"op"},
            {"interval":{"startTime":10,"endTime":35.5},"skipType":"recap"},
            {"interval":{"startTime":1330.583,"endTime":1421.21},"skipType":"ed"}]}"""
        val markers = SkipTimes.parse(body)!!
        assertEquals(0L until 96_252L, markers.intro)
        assertEquals(1_330_583L until 1_421_210L, markers.outro)
        assertEquals(10_000L until 35_500L, markers.recap)
    }

    @Test
    fun `recap alone is a valid answer`() {
        val markers = SkipTimes.parse(
            """{"found":true,"results":[{"interval":{"startTime":12.5,"endTime":40.0},"skipType":"recap"}]}""",
        )!!
        assertNull(markers.intro)
        assertNull(markers.outro)
        assertEquals(12_500L until 40_000L, markers.recap)
    }

    @Test
    fun `duplicate or unknown marker types are ignored gracefully`() {
        val body = """{"found":true,"results":[
            {"interval":{"startTime":0,"endTime":10},"skipType":"recap"},
            {"interval":{"startTime":20,"endTime":30},"skipType":"recap"},
            {"interval":{"startTime":40,"endTime":50},"skipType":"mixed-op"},
            {"interval":{"startTime":60,"endTime":60},"skipType":"op"},
            {"skipType":"ed"}]}"""
        val markers = SkipTimes.parse(body)!!
        assertEquals(0L until 10_000L, markers.recap)
        assertNull(markers.intro)
        assertNull(markers.outro)
    }

    @Test
    fun `not found and malformed bodies return null`() {
        assertNull(SkipTimes.parse("""{"found":false,"results":[]}"""))
        assertNull(SkipTimes.parse("not json"))
        assertNull(SkipTimes.parse("""{"found":true}"""))
        assertNull(
            SkipTimes.parse(
                """{"found":true,"results":[{"interval":{"startTime":5,"endTime":1},"skipType":"recap"}]}""",
            ),
        )
    }

    @Test
    fun `megaplay parser reads a source recap marker too`() {
        val json = """{"intro":{"start":0,"end":90},"recap":{"start":5,"end":20},"outro":{"start":1330,"end":1420}}"""
        assertEquals(5_000L until 20_000L, MegaplayParser.markerMs(json, "recap"))
        assertNull(MegaplayParser.markerMs(json, "missing"))
    }
}
