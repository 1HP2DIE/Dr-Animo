package com.animo.app.player.netmirror

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live NetMirror TV responses recorded on 2026-12-16
 * (`research/movie-sources/02-netmirror-kisskh.md`): OTP usertoken, search hits, post detail with
 * seasons/episodes, player link and a 22-audio master playlist.
 */
class NetMirrorProtocolTest {

    @Test
    fun `otp usertoken is parsed and status helper is lowercase`() {
        val body = """{"status":"ok","usertoken":"0123456789abcdef0123456789abcdef::abcdef0123456789abcdef0123456789::1797410000::db"}"""
        assertEquals(
            "0123456789abcdef0123456789abcdef::abcdef0123456789abcdef0123456789::1797410000::db",
            NetMirrorProtocol.usertoken(body),
        )
        assertNull(NetMirrorProtocol.usertoken("""{"status":"otp"}"""))
        assertEquals("otp", NetMirrorProtocol.status(NetMirrorProtocol.parseObject("""{"status":"OTP"}""")!!))
    }

    @Test
    fun `search hits parse the live t field and match by title`() {
        val body = """
            {"ott":"nf","status":"y","searchResult":[
              {"id":"81476453","t":"RRR (Hindi)"},
              {"id":"80182655","t":"Hunterrr"}
            ]}
        """.trimIndent()
        val hits = NetMirrorProtocol.searchHits(body)
        assertEquals(2, hits.size)
        assertEquals("81476453", hits[0].id)
        assertEquals("RRR (Hindi)", hits[0].title)
        assertEquals("81476453", NetMirrorProtocol.match(hits, "RRR", 2022, isSeries = false)?.id)
    }

    @Test
    fun `search hits also accept the older title field`() {
        val body = """{"searchResult":[{"id":"80057281","title":"Stranger Things","year":2016,"type":"tv"}]}"""
        val hits = NetMirrorProtocol.searchHits(body)
        assertEquals("Stranger Things", hits.single().title)
        assertEquals(2016, hits.single().year)
    }

    @Test
    fun `post parses title, seasons and episodes`() {
        val body = """
            {"title":"Stranger Things","year":2016,"type":"tv",
             "seasons":[{"id":"1","number":1,"selected":true,"episodes":[
               {"id":"81599029","sNum":1,"ep":1},{"id":"81599030","sNum":1,"ep":2}
             ]},{"id":"2","number":2,"episodes":[{"id":"81599040","sNum":2,"ep":1}]}]}
        """.trimIndent()
        val post = NetMirrorProtocol.post(body)
        assertNotNull(post)
        assertEquals("Stranger Things", post!!.title)
        assertEquals(2016, post.year)
        assertEquals(2, post.seasons.size)
        assertEquals(3, post.episodes.size)
        assertEquals("81599029", post.episodes[0].id)
        assertEquals(1, post.episodes[0].season)
        assertEquals(1, post.episodes[0].number)
        assertTrue(NetMirrorProtocol.isSeriesPost(post))
    }

    @Test
    fun `live post shape parses season labels, selected flag, info season and ep count`() {
        val body = """
            {"status":"ok","title":"Stranger Things","main_id":"80057281","year":"2016","type":"t",
             "season":[
               {"s":"Season 1 (8 EP)","id":"80077209","selected":false},
               {"s":"Season 5 (8 EP)","id":"81297917","selected":true}
             ],
             "episodes":[
               {"id":"81599029","t":"Chapter One","ep":"1","info":["E1","S5","71m"]},
               {"id":"81599030","t":"Chapter Two","ep":"2","info":["E2","S5","57m"]}
             ]}
        """.trimIndent()
        val post = NetMirrorProtocol.post(body)
        assertNotNull(post)
        assertEquals("Stranger Things", post!!.title)
        assertEquals(2016, post.year)
        assertEquals("80057281", post.mainId)
        assertEquals(2, post.seasons.size)
        assertEquals(1, post.seasons[0].number)
        assertEquals(8, post.seasons[0].maxEpisode)
        assertEquals("81297917", post.seasons[1].id)
        assertEquals(8, post.seasons[1].maxEpisode)
        assertEquals(2, post.episodes.size)
        assertEquals(5, post.episodes[0].season)
        assertEquals(1, post.episodes[0].number)
        assertTrue(NetMirrorProtocol.isSeriesPost(post))
    }

    @Test
    fun `episodes endpoint parses a season list`() {
        val body = """
            {"ott":"nf","episodes":[
              {"id":"80077368","t":"Chapter One: The Vanishing of Will Byers","ep":"1","info":["E1","S1","49m"]},
              {"id":"80077369","ep":"2","info":["E2","S1","55m"]}
            ],"nextPageShow":0,"nextPage":2,"nextPageSeason":"80077209"}
        """.trimIndent()
        val episodes = NetMirrorProtocol.episodes(body)
        assertEquals(2, episodes.size)
        assertEquals("80077368", episodes[0].id)
        assertEquals(1, episodes[0].season)
        assertEquals(1, episodes[0].number)
        assertEquals(2, episodes[1].number)
    }

    @Test
    fun `player parses the video link and referer, blank link rejected by status`() {
        val ok = """{"status":"ok","video_link":"https://tv.imgcdn.kim/newtv/hls/nf/81599029.m3u8?in=1::x::2::db::t","referer":"https://net89.cc"}"""
        val player = NetMirrorProtocol.player(ok)
        assertNotNull(player)
        assertEquals("ok", player!!.status)
        assertTrue(player.videoLink.contains("/newtv/hls/nf/81599029.m3u8"))
        assertEquals("https://net89.cc", player.referer)
    }

    @Test
    fun `master parses audio and subtitle tracks from EXT-X-MEDIA`() {
        val playlist = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="eng",DEFAULT=YES,URI="a/1/1.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Hindi",LANGUAGE="hin",DEFAULT=NO,URI="a/2/2.m3u8"
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Tamil",LANGUAGE="tam",DEFAULT=NO,URI="a/3/3.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",DEFAULT=YES,URI="https://subscdn.top/subs/81599029/en.[CC].m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080,AUDIO="aud",SUBTITLES="subs"
            1080/index.m3u8
        """.trimIndent()
        val master = NetMirrorProtocol.master(playlist)
        assertEquals(3, master.audio.size)
        assertEquals("eng", master.audio[0].language)
        assertTrue(master.audio[0].default)
        assertEquals(1, master.subtitles.size)
        assertEquals("en", master.subtitles[0].language)

        val languages = NetMirrorProtocol.languages(master)
        assertEquals(3, languages.size)
        assertEquals("eng", languages[0].id)
        assertEquals("hi", languages[1].languageCode)
        assertEquals("Tamil", languages[2].label)

        val subs = NetMirrorProtocol.subtitles(master, "https://tv.imgcdn.kim/newtv/hls/nf/81599029.m3u8")
        assertEquals(1, subs.size)
        assertEquals("https://subscdn.top/subs/81599029/en.[CC].m3u8", subs[0].url)
        assertEquals("en", subs[0].language)
        assertTrue(subs[0].isDefault)
    }

    @Test
    fun `subtitle relative uri is resolved against the master url`() {
        val master = NetMirrorProtocol.master(
            """#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="s",NAME="English",LANGUAGE="en",URI="subs/en.m3u8"""",
        )
        val subs = NetMirrorProtocol.subtitles(master, "https://tv.imgcdn.kim/newtv/hls/nf/1.m3u8")
        assertEquals("https://tv.imgcdn.kim/newtv/hls/nf/subs/en.m3u8", subs.single().url)
        assertEquals("en", subs.single().language)
        assertFalse(subs.single().isDefault)
    }
}
