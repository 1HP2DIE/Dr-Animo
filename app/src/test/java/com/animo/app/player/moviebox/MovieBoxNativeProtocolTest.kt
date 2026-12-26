package com.animo.app.player.moviebox

import com.animo.app.domain.model.StreamContainer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror live responses recorded on 2026-12-26 (native mobile BFF `play-info/v2` and the
 * H5 placeholder clip; see `research/movie-sources/01-moviebox.md`).
 */
class MovieBoxNativeProtocolTest {

    private val realPlay = """
        {"code":0,"message":"ok","data":{"streams":[{"format":"DASH","id":"7623918964309382304",
        "url":"https://sbcdn7.hakunaymatata.com/low/480p/20277658/v1/1135636/index.mpd",
        "resolutions":"1080,720,480","size":"272970930","duration":3569,"codecName":"hevc",
        "signCookie":"Edge-Cache-Cookie=urlprefix=aHR0cHM6Ly9zYmNkbjcuaGFrdW5heW1hdGF0YS5jb20vbG93LzQ4MHAvMjAyNzc2NTgvdjEvMTEzNTYzNi8:sign=4ab5bdf48fd11281f5c4f35d457ba377:t=1798305886",
        "idType":""}],"title":"","displayResolutions":"480,720,1080","cdnThrottleLevel":0}}
    """.trimIndent()

    private val placeholderPlay = """
        {"code":0,"message":"ok","data":{"streams":[
          {"format":"MP4","id":"1","url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4",
           "resolutions":"","size":"824720","duration":23,"codecName":"h264","signCookie":"","vipLocked":false},
          {"format":"MP4","id":"2","url":"https://macdn.aoneroom.com/other/2026/10/10/same.mp4",
           "resolutions":"1080","size":"824720","duration":23,"codecName":"h264","signCookie":"","vipLocked":false}
        ],"title":""}}
    """.trimIndent()

    @Test
    fun `pathAndQuery sorts the query without percent-encoding`() {
        val pq = MovieBoxNativeProtocol.pathAndQuery(
            "/wefeed-mobile-bff/subject-api/play-info/v2",
            listOf("subjectId" to "1414183037004383720", "se" to "1", "ep" to "1"),
        )
        assertEquals(
            "/wefeed-mobile-bff/subject-api/play-info/v2?ep=1&se=1&subjectId=1414183037004383720",
            pq,
        )
        assertEquals("/path", MovieBoxNativeProtocol.pathAndQuery("/path", emptyList()))
    }

    @Test
    fun `get signature matches the verified gateway vector`() {
        val pq = MovieBoxNativeProtocol.pathAndQuery(
            "/wefeed-mobile-bff/subject-api/play-info/v2",
            listOf("subjectId" to "1414183037004383720", "se" to "1", "ep" to "1"),
        )
        val canonical = MovieBoxNativeProtocol.canonical("GET", pq, null, "1700000000000")
        assertEquals(
            "GET\napplication/json\napplication/json;charset=UTF-8\n\n1700000000000\n\n$pq",
            canonical,
        )
        assertEquals(
            "1700000000000|2|7w9AgVqwxf2dxzUB3H0Nmw==",
            MovieBoxNativeProtocol.signatureHeader(
                MovieBoxNativeProtocol.DEFAULT_SECRET,
                "GET",
                pq,
                null,
                "1700000000000",
            ),
        )
    }

    @Test
    fun `post signature includes body length and md5`() {
        val pq = "/wefeed-mobile-bff/user-api/visitor-login"
        val canonical = MovieBoxNativeProtocol.canonical("POST", pq, "{}", "1700000000000")
        assertTrue(canonical.contains("\n2\n1700000000000\n99914b932bd37a50b983c5e7c90ae93b\n"))
        assertEquals(
            "1700000000000|2|vZsrUzRkw+4REomXQUICEA==",
            MovieBoxNativeProtocol.signatureHeader(
                MovieBoxNativeProtocol.DEFAULT_SECRET,
                "POST",
                pq,
                "{}",
                "1700000000000",
            ),
        )
    }

    @Test
    fun `client token is md5 of the reversed timestamp`() {
        assertEquals("1700000000000,e41bb805cc23fdc5541917da93d608d5", MovieBoxNativeProtocol.clientToken("1700000000000"))
    }

    @Test
    fun `client info carries a 32-hex device id`() {
        val deviceId = "0123456789abcdef0123456789abcdef"
        val info = MovieBoxNativeProtocol.clientInfo(deviceId)
        assertTrue(info.contains("\"device_id\":\"$deviceId\""))
        assertTrue(info.contains("\"package_name\":\"com.community.oneroom\""))
        assertTrue(Regex("[0-9a-f]{32}").matches(MovieBoxNativeProtocol.newDeviceId()))
    }

    @Test
    fun `play-info v2 parses the real DASH stream and its sign cookie`() {
        val play = MovieBoxNativeProtocol.parsePlayInfoV2(realPlay)
        assertEquals(1, play.streams.size)
        val stream = play.streams.single()
        assertEquals("DASH", stream.format)
        assertEquals(3569L, stream.duration)
        assertEquals(272_970_930L, stream.size)
        assertEquals("hevc", stream.codec)
        assertEquals(1080, stream.maxResolution)
        assertFalse(stream.placeholder)
        assertTrue(stream.signCookie.startsWith("Edge-Cache-Cookie=urlprefix="))
    }

    @Test
    fun `urlPrefix decodes base64 and manifestUrl builds the index`() {
        val stream = MovieBoxNativeProtocol.parsePlayInfoV2(realPlay).streams.single()
        assertEquals(
            "https://sbcdn7.hakunaymatata.com/low/480p/20277658/v1/1135636/",
            MovieBoxNativeProtocol.urlPrefix(stream.signCookie),
        )
        assertEquals(
            "https://sbcdn7.hakunaymatata.com/low/480p/20277658/v1/1135636/index.mpd",
            MovieBoxNativeProtocol.manifestUrl(stream),
        )
        assertEquals(StreamContainer.DASH, MovieBoxNativeProtocol.containerOf(stream.format, stream.url))
        assertNull(MovieBoxNativeProtocol.urlPrefix(""))
        assertNull(MovieBoxNativeProtocol.urlPrefix("Edge-Cache-Cookie=sign=abc"))
    }

    @Test
    fun `placeholder play-info streams are flagged and cannot become a manifest`() {
        val play = MovieBoxNativeProtocol.parsePlayInfoV2(placeholderPlay)
        assertEquals(2, play.streams.size)
        assertTrue(play.streams.all { it.placeholder })
        assertNull(MovieBoxNativeProtocol.manifestUrl(play.streams[0]))
        assertTrue(MovieBoxPromo.isPlaceholderUrl("https://macdn.aoneroom.com/other/2026/10/10/x.mp4"))
        assertTrue(MovieBoxPromo.collapseToSingleUrl(listOf("https://x/a.mp4", "https://x/a.mp4")))
        assertFalse(MovieBoxPromo.collapseToSingleUrl(listOf("https://x/a.mp4", "https://x/b.mp4")))
    }

    @Test
    fun `runtime conflicts only when far outside tolerance`() {
        assertTrue(MovieBoxPromo.conflictsWithRuntime(23, 8340))
        assertFalse(MovieBoxPromo.conflictsWithRuntime(8349, 8340))
        assertFalse(MovieBoxPromo.conflictsWithRuntime(null, 8340))
        assertFalse(MovieBoxPromo.conflictsWithRuntime(23, null))
        assertFalse(MovieBoxPromo.conflictsWithRuntime(23, 0))
    }

    @Test
    fun `runtime parser handles seconds and human forms`() {
        assertEquals(8340L, MovieBoxNativeProtocol.parseRuntimeSeconds("8340"))
        assertEquals(8340L, MovieBoxNativeProtocol.parseRuntimeSeconds("2h 19m"))
        assertEquals(1380L, MovieBoxNativeProtocol.parseRuntimeSeconds("23m"))
        assertNull(MovieBoxNativeProtocol.parseRuntimeSeconds("0"))
        assertNull(MovieBoxNativeProtocol.parseRuntimeSeconds(""))
        assertNull(MovieBoxNativeProtocol.parseRuntimeSeconds(null))
    }

    @Test
    fun `resource v2 parses linked rows and skips blank links`() {
        val body = """
            {"code":0,"message":"ok","data":{"list":[
              {"resourceId":"11","title":"Fight Club","resourceLink":"https://bcdn.hakunaymatata.com/resource/h265/a.mp4?sign=x","resolution":480,"codecName":"h265","size":"1000","duration":8340,"se":"0","ep":"0","linkType":1,"requireMemberType":0},
              {"resourceId":"0","title":"Empty","resourceLink":"","resolution":1080,"size":"2000","duration":8340,"se":"0","ep":"0","requireMemberType":0}
            ]}}
        """.trimIndent()
        val rows = MovieBoxNativeProtocol.parseResourceV2(body)
        assertEquals(1, rows.size)
        assertEquals(480, rows[0].resolution)
        assertEquals("11", rows[0].id)
        assertFalse(rows[0].placeholder)
        assertFalse(rows[0].requiresMember)
    }

    @Test
    fun `search and subject parsers read the mobile BFF shape`() {
        val search = MovieBoxNativeProtocol.parseSearch(
            """{"code":0,"data":{"items":[{"subjectId":"7148079028095045304","subjectType":1,"title":"Fight Club","releaseDate":"1999-10-15","duration":"2h 19m","hasResource":true}]}}""",
        )
        assertEquals(1, search.size)
        assertEquals("Fight Club", search[0].title)
        assertEquals(false, search[0].isSeries)

        val subject = MovieBoxNativeProtocol.parseSubject(
            """{"code":0,"data":{"subjectId":"7148079028095045304","subjectType":1,"title":"Fight Club","releaseDate":"1999-10-15","duration":"2h 19m"}}""",
        )
        assertNotNull(subject)
        assertEquals(8340L, subject!!.runtimeSeconds)
    }
}
