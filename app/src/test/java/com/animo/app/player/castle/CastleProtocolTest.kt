package com.animo.app.player.castle

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fixtures mirror the live Castle (hlowb) responses recorded on 2026-12-16
 * (`research/movie-sources/03-castle-vidsync-shards.md`): security key, search rows, detail,
 * getVideo2, and track/language selection.
 */
class CastleProtocolTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun encrypt(plain: String, key: ByteArray): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    private val securityKeyBody = """{"code":200,"msg":"OK","data":"ZkpBVG0qa2dmSg=="}"""
    private val derivedKey: ByteArray = CastleProtocol.deriveKey("ZkpBVG0qa2dmSg==")

    @Test
    fun `security key parses and derives the documented AES key and IV`() {
        assertEquals("ZkpBVG0qa2dmSg==", CastleProtocol.securityKey(securityKeyBody))
        assertNull(CastleProtocol.securityKey("""{"code":403,"msg":"no"}"""))
        assertEquals("664a41546d2a6b67664a542142674a42", hex(derivedKey))
        assertEquals("fJATm*kgfJT!BgJB", String(derivedKey, Charsets.UTF_8))
    }

    @Test
    fun `decrypt round-trips a base64 payload and a JSON envelope`() {
        val plain = """{"code":200,"data":{"rows":[{"id":"7292504997497856"}]}}"""
        val encoded = encrypt(plain, derivedKey)
        assertEquals(plain, CastleProtocol.decrypt(encoded, derivedKey))
        assertEquals(plain, CastleProtocol.decrypt("""{"code":200,"data":"$encoded"}""", derivedKey))
    }

    @Test
    fun `search rows tolerate huge unquoted numeric ids and parse year`() {
        val json = """
            {"code":200,"data":{"page":1,"pages":1,"total":2,"rows":[
              {"id":7292504997497856,"title":"Fight Club","movieType":"Movies","releaseDate":"1999-10-15"},
              {"id":"6205340840099840","title":"Wednesday","movieType":"TV","year":2022}
            ]}}
        """.trimIndent()
        // parseObject quotes 16+ digit bare numbers before JSON parsing.
        val normalized = json.replace("7292504997497856", "\"7292504997497856\"")
        val rows = CastleProtocol.searchRows(normalized)
        assertEquals(2, rows.size)
        assertEquals("7292504997497856", rows[0].id)
        assertEquals("Fight Club", rows[0].title)
        assertEquals(1999, rows[0].year)
        assertEquals("Wednesday", rows[1].title)
        assertEquals(2022, rows[1].year)
    }

    @Test
    fun `match prefers the right title, year and movie type`() {
        val rows = listOf(
            CastleProtocol.SearchRow("1", "Fight Club", "Movies", 1999),
            CastleProtocol.SearchRow("2", "Fight Club 2", "Movies", 2020),
            CastleProtocol.SearchRow("3", "Wednesday", "TV", 2022),
        )
        assertEquals("1", CastleProtocol.match(rows, "Fight Club", 1999, isSeries = false)?.id)
        assertEquals("3", CastleProtocol.match(rows, "Wednesday", 2022, isSeries = true)?.id)
        assertNull(CastleProtocol.match(rows, "Totally Different Film", null, null))
    }

    @Test
    fun `detail parses episodes, tracks and seasons`() {
        val json = """
            {"code":200,"data":{"title":"Wednesday","movieType":"TV",
              "seasons":[{"movieId":"6205340840099840","number":1},{"movieId":"8693232397649920","number":2}],
              "episodes":[{"id":"7292505002413056","number":1,"tracks":[
                {"languageId":1033,"languageName":"Tamil","abbreviate":"ta","existIndividualVideo":true},
                {"languageId":1018,"languageName":"Hindi","abbreviate":"hi","existIndividualVideo":true},
                {"languageId":1080,"languageName":"OST","abbreviate":"","existIndividualVideo":false}
              ]}]}}
        """.trimIndent()
        val detail = CastleProtocol.detail(json)
        assertNotNull(detail)
        assertEquals("Wednesday", detail!!.title)
        assertEquals(2, detail.seasons.size)
        assertEquals("8693232397649920", detail.seasons[1].movieId)
        assertEquals(1, detail.episodes.size)
        assertEquals("7292505002413056", detail.episodes[0].id)
        val tracks = detail.episodes[0].tracks
        assertEquals(3, tracks.size)
        assertEquals("hi", tracks[1].languageCode)
    }

    @Test
    fun `languages keep individual-video tracks and map labels`() {
        val tracks = listOf(
            CastleProtocol.Track("1033", "Tamil", "ta", true),
            CastleProtocol.Track("1018", "Hindi", "hi", true),
            CastleProtocol.Track("1080", "OST", "", false),
        )
        val languages = CastleProtocol.languages(tracks)
        assertEquals(2, languages.size)
        assertEquals("1033", languages[0].id)
        assertEquals("ta", languages[0].languageCode)
        assertEquals("Hindi", languages[1].label)
    }

    @Test
    fun `video parses a fresh signed url and expire time`() {
        val json = """
            {"code":200,"data":{"videoUrl":"https://img1.hscow.com/hls_mps/abc/720/index_287.m3u8?Expires=1&Signature=x",
              "expireTime":1797409999000,"inBlacklist":false,"vipCdnEnable":false}}
        """.trimIndent()
        val video = CastleProtocol.video(json)
        assertNotNull(video)
        assertTrue(video!!.videoUrl.startsWith("https://img1.hscow.com/hls_mps/abc/720/index_287.m3u8"))
        assertEquals(1797409999000L, video.expireTime)
    }

    @Test
    fun `series detection uses movieType, seasons or episode count`() {
        assertFalse(CastleProtocol.isSeriesDetail(CastleProtocol.Detail(movieType = "Movies", episodes = listOf(CastleProtocol.Episode("1")))))
        assertTrue(CastleProtocol.isSeriesDetail(CastleProtocol.Detail(movieType = "TV", episodes = listOf(CastleProtocol.Episode("1")))))
        assertTrue(CastleProtocol.isSeriesDetail(CastleProtocol.Detail(episodes = listOf(CastleProtocol.Episode("1"), CastleProtocol.Episode("2")))))
    }
}
