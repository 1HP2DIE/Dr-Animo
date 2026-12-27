package com.animo.app.player.tmdb

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.data.remote.provider.cinemeta.CinemetaWire
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Descriptive metadata of one drama/movie title, resolved keylessly from IMDb + Cinemeta. */
data class TitleMeta(
    val imdbId: String,
    val isSeries: Boolean,
    val genres: List<String> = emptyList(),
    /** Production country as published (`"South Korea"`); empty when unknown. */
    val country: String = "",
    val description: String = "",
    val year: Int? = null,
    val tmdbId: Int? = null,
)

/** Outcome of one [TitleMetaResolver.resolve] call. */
sealed interface TitleMetaLookup {
    data class Found(val meta: TitleMeta) : TitleMetaLookup

    /** The services answered, but no candidate matched or the meta carried no usable fields. */
    data object NoMatch : TitleMetaLookup

    /** Every request failed (offline / timeout) — the caller should retry this row later. */
    data class Failed(val reason: String) : TitleMetaLookup
}

/**
 * Keyless title-metadata bridge (`research/TMDB_FREE.md`): IMDb suggestion JSON → best `tt` id →
 * Cinemeta meta → genres, production country, description, TMDB id.
 *
 * Used by the drama catalogues (MovieLink, KissKH), whose listings publish no genres and—for
 * KissKH—no country at all. Same endpoints the TMDB-id resolver already uses; only the fields read
 * from the Cinemeta answer differ. Never throws: every request has its own timeout and a transport
 * failure is reported as [TitleMetaLookup.Failed] so the backfill can leave the row for a retry.
 */
class TitleMetaResolver(
    private val client: OkHttpClient,
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val timeoutMs: Long = REQUEST_TIMEOUT_MS,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Test seam; `null` uses OkHttp. */
    private val fetchText: (suspend (url: String) -> String?)? = null,
) {

    suspend fun resolve(titles: List<String>, year: Int?, isSeries: Boolean?): TitleMetaLookup =
        try {
            withContext(dispatcher) { resolveUncached(titles, year, isSeries) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            TitleMetaLookup.Failed(error.javaClass.simpleName)
        }

    private suspend fun resolveUncached(
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
    ): TitleMetaLookup {
        val wanted = titles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty()) return TitleMetaLookup.NoMatch

        var answered = false
        val seen = HashSet<String>()
        for (title in wanted.take(MAX_TITLE_VARIANTS)) {
            val query = if (year != null) "$title $year" else title
            val body = fetch(IMDB_SUGGEST + encode(query) + ".json") ?: continue
            answered = true
            val candidates = TmdbWire.parseSuggestions(body).filter { seen.add(it.imdbId) }
            val ranked = TmdbWire.rankCandidates(candidates, wanted, year, isSeries)
            for (candidate in ranked.take(MAX_CANDIDATES)) {
                val series = candidate.isSeries ?: isSeries ?: false
                val kind = if (series) "series" else "movie"
                val metaBody = fetch("$CINEMETA_META$kind/${candidate.imdbId}.json") ?: continue
                answered = true
                val meta = CinemetaWire.parseMeta(metaBody) ?: continue
                if (meta.genres.isEmpty() && meta.country.isEmpty()) continue
                return TitleMetaLookup.Found(
                    TitleMeta(
                        imdbId = candidate.imdbId,
                        isSeries = series,
                        genres = meta.genres,
                        country = meta.country,
                        description = meta.description,
                        year = meta.year ?: candidate.year,
                        tmdbId = meta.tmdbId,
                    ),
                )
            }
        }
        return if (answered) {
            TitleMetaLookup.NoMatch
        } else {
            log("title meta unresolved (all requests failed): ${wanted.first().take(40)}")
            TitleMetaLookup.Failed("network")
        }
    }

    private suspend fun fetch(url: String): String? {
        val body = try {
            withTimeoutOrNull(timeoutMs) {
                val seam = fetchText
                if (seam != null) seam(url) else okhttpFetch(url)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            null
        }
        return body?.takeIf { it.isNotBlank() }
    }

    private suspend fun okhttpFetch(url: String): String? = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .build()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWith(Result.success(null))
                }

                override fun onResponse(call: Call, response: Response) {
                    val body = try {
                        response.use { if (it.isSuccessful) it.body?.string() else null }
                    } catch (error: Throwable) {
                        null
                    }
                    if (cont.isActive) cont.resumeWith(Result.success(body))
                }
            },
        )
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val REQUEST_TIMEOUT_MS = 7_000L
        const val MAX_TITLE_VARIANTS = 2
        const val MAX_CANDIDATES = 2
        const val IMDB_SUGGEST = "https://v3.sg.media-imdb.com/suggestion/x/"
        const val CINEMETA_META = "https://v3-cinemeta.strem.io/meta/"
    }
}
