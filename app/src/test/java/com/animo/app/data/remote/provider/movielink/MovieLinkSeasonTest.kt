package com.animo.app.data.remote.provider.movielink

import com.animo.app.player.StreamResolver
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The season of a MovieLink page.
 *
 * Measured 2026-12-28: every season is a separate page and the only season marker is in the page
 * title (`<title>` / `og:title`: "Beast Games (2026) S02 Hindi Download | MovieLinkBD") — the
 * `<h1>` is just "Beast Games (2026)" and the player shell labels entries "Episode 1".
 *
 * The episode title has to carry it: Castle, NetMirror and MovieBox read the season from
 * [com.animo.app.domain.model.Episode.title] via `FallbackMatch.seasonFromTitle`; with no season
 * there a row for an S03 episode resolved against season 1 of the fallback server.
 */
class MovieLinkSeasonTest {

    @Test
    fun `a series page reads its season from the page title`() {
        val detail = MovieLinkParser.detail(
            html(
                title = "Beast Games (2026) S02 Hindi Download | MovieLinkBD",
                ogTitle = "Beast Games (2026) S02 Hindi Download | MovieLinkBD",
                h1 = "Beast Games (2026)",
            ),
            "series/beast-games",
        )

        assertEquals("Beast Games", detail.title)
        assertEquals(2, detail.season)
    }

    @Test
    fun `a page title without a season marker yields no season`() {
        val detail = MovieLinkParser.detail(
            html(
                title = "Gopal Bhar (2018) Hindi Download | MovieLinkBD",
                ogTitle = null,
                h1 = "Gopal Bhar (2018)",
            ),
            "series/gopal-bhar",
        )

        assertNull(detail.season)
    }

    @Test
    fun `a film page never invents a season`() {
        val detail = MovieLinkParser.detail(
            html(
                title = "S2 Jawan (2023) Hindi Download | MovieLinkBD",
                ogTitle = null,
                h1 = "S2 Jawan (2023)",
            ),
            "movie/jawan-2023",
        )

        assertEquals(MovieLinkKind.MOVIE, detail.kind)
        assertNull(detail.season)
    }

    @Test
    fun `episode rows from a season page carry the season in their titles`() {
        val site = FakeSite(
            detail = html(
                title = "Beast Games (2026) S03 English Download | MovieLinkBD",
                ogTitle = "Beast Games (2026) S03 English Download | MovieLinkBD",
                h1 = "Beast Games (2026)",
                player = "/p/tokBeastSeason3",
            ),
            shell = """
                <script>window.__PD2 = {"master":"https://watch.movielink.tv/m/tokS3","episodes":[
                  {"label":"Episode 1","number":1,"num_end":1,"mp4":"https://fsl.movielink.tv/p/tokS3E1"},
                  {"label":"Episode 2","number":2,"num_end":2,"mp4":"https://fsl.movielink.tv/p/tokS3E2"},
                  {"label":"Episode 3","number":3,"num_end":3,"mp4":"https://fsl.movielink.tv/p/tokS3E3"}
                ]};</script>
            """.trimIndent(),
        )
        val provider = MovieLinkProvider(
            client = site.client(),
            indexHost = "https://mirror.example",
            resolverProvider = { NoopResolver },
            minIntervalMs = 0,
        )

        val rows = runBlocking { provider.episodes("series/beast-games-s03") }

        assertEquals(listOf(1, 2, 3), rows.map { it.number })
        assertEquals(
            listOf("S3 · Episode 1", "S3 · Episode 2", "S3 · Episode 3"),
            rows.map { it.title },
        )
        assertEquals(
            listOf(
                "https://mirror.example/p/tokBeastSeason3?ep=1",
                "https://mirror.example/p/tokBeastSeason3?ep=2",
                "https://mirror.example/p/tokBeastSeason3?ep=3",
            ),
            rows.map { it.subUrl },
        )
    }

    private fun html(
        title: String,
        ogTitle: String?,
        h1: String,
        player: String? = null,
    ): String = buildString {
        append("<html><head><title>").append(title).append("</title>")
        if (ogTitle != null) {
            append("<meta property=\"og:title\" content=\"").append(ogTitle).append("\">")
        }
        append("</head><body><h1>").append(h1).append("</h1>")
        if (player != null) {
            append("<iframe id=\"mlbdHdFrame\" src=\"").append(player).append("\"></iframe>")
        }
        append("</body></html>")
    }

    /** Answers the title page path and the player path; fails the test on any other request. */
    private class FakeSite(private val detail: String, private val shell: String) {
        fun client(): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val body = when {
                    path.startsWith("/series/") || path.startsWith("/movie/") -> detail
                    path.startsWith("/p/") -> shell
                    else -> error("unexpected request: $path")
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("fake")
                    .body(body.toResponseBody("text/html; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
    }

    private object NoopResolver : StreamResolver {
        override suspend fun resolve(
            embedUrl: String,
            audio: com.animo.app.domain.model.AudioTrack,
        ): Result<com.animo.app.domain.model.PlayableStream> =
            Result.failure(UnsupportedOperationException("not used"))
    }
}
