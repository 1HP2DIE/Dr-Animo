package com.animo.app.data.remote.provider.cinemeta

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.player.fallback.awaitResponse
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Keyless Cinemeta client (Stremio's official metadata addon) — the movie/TV catalogue source.
 *
 * ```
 * GET {base}/catalog/{movie|series}/{top|year|imdbRating}.json
 * GET {base}/catalog/{movie|series}/{top|year|imdbRating}/genre=Action&skip=100.json
 * GET {base}/catalog/{movie|series}/top/search=fight%20club.json
 * GET {base}/meta/{movie|series}/{tt…}.json
 * ```
 * No API key, no login, no cookie. Catalog pages hold 50 records; `skip` pages through the list.
 * `top`/`year`/`imdbRating` answer a 307 to `cinemeta-catalogs.strem.io`, which OkHttp follows.
 * Every record carries `moviedb_id` (the TMDB id the stream providers key on) and the meta
 * endpoint adds the full episode list (`videos[]`).
 *
 * Plain JVM (`okhttp3`, coroutines, no `android.*`), so the wire rules are unit-testable.
 */
class CinemetaClient(
    private val client: OkHttpClient,
    private val base: () -> String = { DEFAULT_BASE },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {

    /** One catalog page. [kind] is `movie`/`series`; [catalogId] is `top`/`year`/`imdbRating`. */
    suspend fun catalog(
        kind: String,
        catalogId: String,
        genre: String? = null,
        skip: Int = 0,
        search: String? = null,
    ): Result<CinemetaPage> = withContext(dispatcher) {
        val extras = buildList {
            if (!genre.isNullOrBlank()) add("genre=" + encode(genre))
            if (!search.isNullOrBlank()) add("search=" + encode(search))
            if (skip > 0) add("skip=$skip")
        }
        val suffix = if (extras.isEmpty()) "" else "/" + extras.joinToString("&")
        val url = "${base().trimEnd('/')}/catalog/$kind/$catalogId$suffix.json"
        runCatching {
            val body = fetch(url)
            CinemetaWire.parseCatalog(body)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log("cinemeta catalog $kind/$catalogId failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
        }
    }

    /** Full metadata for one title, including the episode list for a series. */
    suspend fun meta(kind: String, imdbId: String): Result<CinemetaMeta> = withContext(dispatcher) {
        val url = "${base().trimEnd('/')}/meta/$kind/${encode(imdbId)}.json"
        runCatching {
            val body = fetch(url)
            CinemetaWire.parseMeta(body) ?: throw IOException("Cinemeta meta is empty")
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log("cinemeta meta $kind/$imdbId failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
        }
    }

    private suspend fun fetch(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            if (!it.isSuccessful) throw IOException("Cinemeta HTTP ${it.code}")
            return it.body?.string().orEmpty()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        const val DEFAULT_BASE = "https://v3-cinemeta.strem.io"

        /** Catalog ids the addon publishes, in the order the syncer walks them. */
        val CATALOGS: List<Pair<String, String>> = listOf(
            "movie" to "top",
            "series" to "top",
            "movie" to "year",
            "series" to "year",
            "movie" to "imdbRating",
            "series" to "imdbRating",
        )

        /** Records per catalog page (measured: 50). */
        const val PAGE_SIZE = 50
    }
}
