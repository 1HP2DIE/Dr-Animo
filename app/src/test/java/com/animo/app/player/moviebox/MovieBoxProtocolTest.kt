package com.animo.app.player.moviebox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live MovieBox H5 BFF responses recorded on 2026-12-16
 * (`research/movie-sources/01-moviebox.md`): search items, `dubs[]`, play streams, captions.
 */
class MovieBoxProtocolTest {

    @Test
    fun `guest token is read from the x-user header`() {
        val header = """{"token":"eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjE4MDUxNzc3Nzh9.sig","userId":"3240998760012997512","userType":0,"appType":3}"""
        assertEquals("eyJhbGciOiJIUzI1NiJ9.eyJleHAiOjE4MDUxNzc3Nzh9.sig", MovieBoxProtocol.parseBearer(header))
        assertEquals("eyJhbGciOiJIUzI1NiJ9.payload.sig", MovieBoxProtocol.parseBearer("eyJhbGciOiJIUzI1NiJ9.payload.sig"))
        assertNull(MovieBoxProtocol.parseBearer(""))
        assertNull(MovieBoxProtocol.parseBearer("{}"))
    }

    @Test
    fun `search parses items with subject type and detail path`() {
        val body = """
            {"code":0,"message":"ok","data":{"pager":{"page":"1","perPage":20,"totalCount":107,"hasMore":true,"nextPage":"2"},
            "items":[
              {"subjectId":"8137378744555162280","subjectType":1,"title":"Fight Club [Hindi]","detailPath":"fight-club-hindi-sWQMJ5qh7H9","releaseDate":"1999-10-15","hasResource":true},
              {"subjectId":"7148079028095045304","subjectType":1,"title":"Fight Club","detailPath":"fight-club-ompnMNdh2w8","releaseDate":"1999-10-15"},
              {"subjectId":"","subjectType":1,"title":"Missing id","detailPath":"x"}
            ]}}
        """.trimIndent()
        val items = MovieBoxProtocol.parseSearch(body)
        assertEquals(2, items.size)
        assertEquals("8137378744555162280", items[0].subjectId)
        assertEquals(false, items[0].isSeries)
        assertEquals("fight-club-hindi-sWQMJ5qh7H9", items[0].detailPath)
        assertEquals("1999-10-15", items[0].releaseDate)
        assertEquals(true, items[0].hasResource)
        assertEquals("1999-10-15", items[1].releaseDate)
    }

    @Test
    fun `detail parses language dubs, season list and runtime`() {
        val body = """
            {"code":0,"message":"ok","data":{"subject":{
              "subjectId":"1414183037004383720","subjectType":2,"title":"Wednesday","releaseDate":"2022-11-23",
              "duration":8340,
              "dubs":[
                {"subjectId":"7148079028095045304","lanName":"Original Audio","lanCode":"en","original":true,"type":0,"detailPath":"fight-club-hindi-ompnMNdh2w8"},
                {"subjectId":"8137378744555162280","lanName":"Hindi dub","lanCode":"hi","original":false,"type":0,"detailPath":"fight-club-hindi-sWQMJ5qh7H9"},
                {"subjectId":"3038972533946173824","lanName":"Russian dub","lanCode":"ru","type":0,"detailPath":"fight-club-hindi-o0QtYEDwuC3"}
              ]},
              "resource":{"seasons":[{"se":1,"maxEp":8},{"se":2,"maxEp":8}]}}}
        """.trimIndent()
        val detail = MovieBoxProtocol.parseDetail(body)
        assertNotNull(detail)
        assertEquals("Wednesday", detail!!.title)
        assertEquals(3, detail.dubs.size)
        assertTrue(detail.dubs[0].original)
        assertEquals("hi", detail.dubs[1].lanCode)
        assertFalse(detail.dubs[1].original)
        assertEquals(2, detail.seasons.size)
        assertEquals(2, detail.seasons.last().number)
        assertEquals(8, detail.seasons.last().maxEpisode)
        assertEquals(8340L, detail.duration)
        // Missing/zero runtime degrades to null instead of throwing.
        val noDuration = MovieBoxProtocol.parseDetail(
            """{"code":0,"data":{"subject":{"subjectId":"1","title":"X","duration":0}}}""",
        )
        assertNull(noDuration?.duration)
    }

    @Test
    fun `play parses streams sorted fields and skips empty urls`() {
        val body = """
            {"code":0,"message":"ok","data":{"hasResource":true,
            "streams":[
              {"format":"MP4","id":"4383802450172593032","url":"https://bcdnxw.hakunaymatata.com/vegamovies/a.mp4?sign=aa&t=1","resolutions":360,"size":187896304,"duration":3568,"codecName":"h264","vipLocked":false},
              {"format":"MP4","id":"2611761291735844584","url":"https://bcdnxw.hakunaymatata.com/resource/b.mp4?sign=bb&t=2","resolutions":"1080","size":"2623337423","duration":3568,"codecName":"h264","vipLocked":true},
              {"format":"MP4","id":"blank","url":""}
            ],"hls":[],"dash":[]}}
        """.trimIndent()
        val play = MovieBoxProtocol.parsePlay(body)
        assertEquals(true, play.hasResource)
        assertEquals(2, play.streams.size)
        assertEquals(360, play.streams[0].resolution)
        assertEquals(187896304L, play.streams[0].size)
        assertEquals(1080, play.streams[1].resolution)
        assertEquals(2623337423L, play.streams[1].size)
        assertTrue(play.streams[1].vipLocked)
        assertFalse(play.streams[0].vipLocked)
        assertEquals("https://bcdnxw.hakunaymatata.com/vegamovies/a.mp4?sign=aa&t=1", play.streams[0].url)
    }

    @Test
    fun `play parses freeNum limited limitedCode and stream sign fields`() {
        // Live shape captured 2026-12-26 (promo-only answer, trimmed to the parsed fields).
        val body = """
            {"code":0,"message":"ok","data":{"streams":[{"format":"MP4","id":"1",
            "url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4",
            "resolutions":"","size":"824720","duration":23,"codecName":"h264",
            "signCookie":"CloudFront-Policy=abc; urlprefix=aHR0cHM6Ly9zYmNkbjIuaGFrdW5heW1hdGF0YS5jb20vZGFzaC9hYmMv",
            "signHeaderKey":"X-Sign","vipLocked":false}],
            "freeNum":0,"limited":false,"limitedCode":"","dash":[],"hls":[],"hasResource":true,
            "vipLocked":false,"codecPriority":["hevc","h264"],
            "playConfig":{"adFree":true,"maxResolution":10000},"shareUnlocked":false}}
        """.trimIndent()
        val play = MovieBoxProtocol.parsePlay(body)
        assertEquals(true, play.hasResource)
        assertEquals(0, play.freeNum)
        assertEquals(false, play.limited)
        assertEquals("", play.limitedCode)
        assertEquals(1, play.streams.size)
        val stream = play.streams[0]
        assertEquals("1", stream.id)
        assertEquals(23L, stream.duration)
        assertEquals(824720L, stream.size)
        assertEquals(0, stream.resolution)
        assertEquals("X-Sign", stream.signHeaderKey)
        assertTrue(stream.signCookie.contains("urlprefix="))
    }

    @Test
    fun `hls and dash entries default their format when missing`() {
        val body = """
            {"code":0,"data":{
            "streams":[],
            "hls":[{"id":"h1","url":"https://bcdnxw.hakunaymatata.com/hls/a.m3u8","resolutions":"720","size":507235496,"duration":3568}],
            "dash":[{"id":"d1","url":"https://bcdnxw.hakunaymatata.com/dash/a.mpd","resolutions":"1080","size":2623337423,"duration":3568}]}}
        """.trimIndent()
        val play = MovieBoxProtocol.parsePlay(body)
        assertEquals(listOf("HLS", "DASH"), play.streams.map { it.format })
        assertEquals(listOf("h1", "d1"), play.streams.map { it.id })
    }

    @Test
    fun `promo placeholder from live play answer is detected and dropped`() {
        // Exact 2026-12-26 `/subject/play` answer returned for every title/episode.
        val body = """
            {"code":0,"message":"ok","data":{"streams":[{"format":"MP4","id":"1",
            "url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4",
            "resolutions":"","size":"824720","duration":23,"codecName":"h264",
            "signCookie":"","signHeaderKey":"","vipLocked":false}],
            "freeNum":0,"limited":false,"limitedCode":"","dash":[],"hls":[],"hasResource":true,
            "vipLocked":false,"codecPriority":["hevc","h264"],
            "playConfig":{"adFree":true,"maxResolution":10000},"shareUnlocked":false}}
        """.trimIndent()
        val play = MovieBoxProtocol.parsePlay(body)
        assertEquals(1, play.streams.size)
        val promo = play.streams[0]
        assertTrue(MovieBoxProtocol.isPromoStream(promo, subjectDuration = 8340L))
        // Each promo signal alone is enough.
        assertTrue(MovieBoxProtocol.isPromoStream(promo.copy(id = "99"), 8340L)) // promo host/path
        assertTrue(MovieBoxProtocol.isPromoStream(promo.copy(url = "https://bcdnxw.hakunaymatata.com/a.mp4"), 8340L)) // id 1
        assertTrue(
            MovieBoxProtocol.isPromoStream(
                promo.copy(id = "42", url = "https://bcdnxw.hakunaymatata.com/a.mp4", size = 900_000_000),
                8340L,
            ),
        ) // ≤60 s with no resolution
        assertTrue(
            MovieBoxProtocol.isPromoStream(
                promo.copy(id = "42", url = "https://bcdnxw.hakunaymatata.com/a.mp4", duration = 8340, resolution = 1080),
                8340L,
            ),
        ) // <5 MB
        assertNull(MovieBoxProtocol.resolveStream(promo, 8340L))

        val source = MovieBoxSource()
        assertTrue(source.pickStreams(play, 8340L).isEmpty())
    }

    @Test
    fun `promo mixed with real streams picks the real one`() {
        val body = """
            {"code":0,"message":"ok","data":{"streams":[
              {"format":"MP4","id":"1","url":"https://macdn.aoneroom.com/other/2026/10/10/80da52722ee7de7a4303290af6783424.mp4","resolutions":"","size":"824720","duration":23,"codecName":"h264","signCookie":"","signHeaderKey":"","vipLocked":false},
              {"format":"MP4","id":"4383802450172593032","url":"https://bcdnxw.hakunaymatata.com/vegamovies/a.mp4?sign=aa&t=1","resolutions":360,"size":187896304,"duration":3568,"codecName":"h264","vipLocked":false},
              {"format":"MP4","id":"2611761291735844584","url":"https://bcdnxw.hakunaymatata.com/resource/b.mp4?sign=bb&t=2","resolutions":"1080","size":"2623337423","duration":3568,"codecName":"h264","vipLocked":false}
            ],"freeNum":4,"limited":false,"limitedCode":"","dash":[],"hls":[],"hasResource":true}}
        """.trimIndent()
        val play = MovieBoxProtocol.parsePlay(body)
        val picked = MovieBoxSource().pickStreams(play, 3568L)
        assertEquals(2, picked.size)
        assertEquals(listOf(1080, 360), picked.map { it.resolution })
        assertEquals("2611761291735844584", picked.first().id)
        assertFalse(picked.any { it.id == "1" })
    }

    @Test
    fun `signCookie urlprefix decodes to the real manifest path`() {
        val prefix = "https://sbcdn2.hakunaymatata.com/dash/abc123/"
        val encoded = java.util.Base64.getEncoder().encodeToString(prefix.toByteArray())
        assertEquals(
            "https://sbcdn2.hakunaymatata.com/dash/abc123",
            MovieBoxProtocol.decodeUrlPrefix("CloudFront-Policy=p; urlprefix=$encoded; CloudFront-Signature=s"),
        )
        // Percent-encoded padding and URL-safe alphabet both decode.
        val percent = java.net.URLEncoder.encode(encoded, "UTF-8")
        assertEquals(
            "https://sbcdn2.hakunaymatata.com/dash/abc123",
            MovieBoxProtocol.decodeUrlPrefix("urlprefix=$percent"),
        )
        val urlSafe = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("https://sbcdn2.hakunaymatata.com/hls/x/".toByteArray())
        assertEquals(
            "https://sbcdn2.hakunaymatata.com/hls/x",
            MovieBoxProtocol.decodeUrlPrefix("urlprefix=$urlSafe"),
        )
        assertNull(MovieBoxProtocol.decodeUrlPrefix(""))
        assertNull(MovieBoxProtocol.decodeUrlPrefix("CloudFront-Policy=p; CloudFront-Signature=s"))
        assertNull(MovieBoxProtocol.decodeUrlPrefix("urlprefix=not-base64!!!"))
        assertNull(MovieBoxProtocol.decodeUrlPrefix("urlPrefix=${java.util.Base64.getEncoder().encodeToString("ftp://x".toByteArray())}"))
    }

    @Test
    fun `dummy url with signCookie urlprefix resolves to a real manifest`() {
        val prefix = "https://sbcdn2.hakunaymatata.com/dash/abc123/"
        val encoded = java.util.Base64.getEncoder().encodeToString(prefix.toByteArray())
        val cookie = "CloudFront-Policy=p; urlprefix=$encoded; CloudFront-Signature=s"
        val dummy = MovieBoxStream(
            id = "42",
            format = "DASH",
            url = "https://macdn.aoneroom.com/other/2026/10/10/fake.mp4",
            resolution = 1080,
            size = 2623337423L,
            duration = 1427,
            codec = "h265",
            vipLocked = false,
            signCookie = cookie,
            signHeaderKey = "X-Sign",
        )
        val resolved = MovieBoxProtocol.resolveStream(dummy, subjectDuration = 1427)
        assertNotNull(resolved)
        assertEquals("https://sbcdn2.hakunaymatata.com/dash/abc123/index.mpd", resolved!!.url)
        val hls = MovieBoxProtocol.resolveStream(dummy.copy(format = "HLS"), 1427)
        assertEquals("https://sbcdn2.hakunaymatata.com/dash/abc123/index.m3u8", hls!!.url)
        // A stream already on a real CDN host keeps its original URL even with a signCookie.
        val real = dummy.copy(url = "https://bcdnxw.hakunaymatata.com/resource/a.mp4?sign=aa&t=1")
        assertEquals(real, MovieBoxProtocol.resolveStream(real, 1427))
    }

    @Test
    fun `player domain and captions parse`() {
        assertEquals("https://mzfi.me", MovieBoxProtocol.parseDomain("""{"code":0,"message":"ok","data":"https://mzfi.me/"}"""))
        val captions = MovieBoxProtocol.parseCaptions(
            """{"code":0,"data":{"captions":[{"id":"1","lan":"en","lanName":"English","url":"https://cacdn.hakunaymatata.com/subtitle/abc.srt?Policy=x"}]}}""",
        )
        assertEquals(1, captions.size)
        assertEquals("en", captions[0].lan)
        assertTrue(captions[0].url.contains("abc.srt"))
    }

    @Test
    fun `player referer has the movie and series shapes the CDN expects`() {
        val movie = MovieBoxProtocol.playerReferer(
            domain = "https://mzfi.me/",
            detailPath = "fight-club-hindi-sWQMJ5qh7H9",
            subjectId = "8137378744555162280",
            season = 0,
            episode = 0,
            isSeries = false,
        )
        assertEquals(
            "https://mzfi.me/spa/videoPlayPage/movies/fight-club-hindi-sWQMJ5qh7H9" +
                "?id=8137378744555162280&type=/movie/detail&detailSe=0&detailEp=0&lang=en",
            movie,
        )
        val series = MovieBoxProtocol.playerReferer(
            domain = "https://mzfi.me",
            detailPath = "wednesday-hindi-kIx7IplYsG1",
            subjectId = "1414183037004383720",
            season = 1,
            episode = 1,
            isSeries = true,
        )
        assertEquals(
            "https://mzfi.me/spa/videoPlayPage/tv/wednesday-hindi-kIx7IplYsG1" +
                "?id=1414183037004383720&type=/tv/detail&detailSe=1&detailEp=1&lang=en",
            series,
        )
    }

    @Test
    fun `srt converts to webvtt with dot timestamps`() {
        val srt = "\uFEFF1\r\n00:00:06,006 --> 00:00:09,010\r\nHello there\r\n\r\n2\r\n00:01:02,500 --> 00:01:04,000\r\nBye\r\n"
        val vtt = MovieBoxProtocol.srtToVtt(srt)
        assertTrue(vtt.startsWith("WEBVTT\n\n"))
        assertTrue(vtt.contains("00:00:06.006 --> 00:00:09.010"))
        assertTrue(vtt.contains("00:01:02.500 --> 00:01:04.000"))
        assertFalse(vtt.contains(','))
        // Already-VTT input is not double-headed.
        val again = MovieBoxProtocol.srtToVtt(vtt)
        assertTrue(again.startsWith("WEBVTT"))
        assertEquals(1, Regex("WEBVTT").findAll(again).count())
    }
}
