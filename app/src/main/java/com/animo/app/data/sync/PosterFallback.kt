package com.animo.app.data.sync

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.player.fallback.awaitResponse
import com.animo.app.player.tmdb.TmdbWire
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Last-resort poster lookup for a catalogue row whose own image URL failed to load.
 *
 * Cinemeta's poster host answers 404 for some obscure titles even though the title has an IMDb page
 * with a poster. The keyless IMDb suggestion JSON already used by the TMDB-id bridge
 * (`research/TMDB_FREE.md`) carries an `i.imageUrl` per suggestion, so the same request that finds
 * a `tt` id can also recover a real poster.
 *
 * One request per title and only ever on an image error — never during sync. Results (including
 * "no poster") are cached in memory per IMDb id, so a card that retries does not re-ask.
 */
class PosterFallback(
    private val client: OkHttpClient,
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** Test seam; null = use OkHttp. */
    private val fetchText: (suspend (url: String) -> String?)? = null,
) {

    private val cache = ConcurrentHashMap<String, String>()

    /**
     * Resolves a poster URL for [imdbId] by querying IMDb's suggestion endpoint with [title].
     * Returns `null` when IMDb has no image for that title. Never throws.
     */
    suspend fun resolve(imdbId: String, title: String, year: Int? = null): String? {
        val id = imdbId.trim()
        val cleanTitle = title.trim()
        if (!id.startsWith("tt") || cleanTitle.isEmpty()) return null
        cache[id]?.let { return it.ifEmpty { null } }

        val outcome = try {
            withContext(dispatcher) { lookup(id, cleanTitle, year) }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("poster $id lookup failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            null
        }
        cache[id] = outcome.orEmpty()
        if (outcome != null) {
            log("poster $id resolved via imdb")
        } else {
            log("poster $id has no imdb image")
        }
        return outcome
    }

    private suspend fun lookup(id: String, title: String, year: Int?): String? {
        val queries = buildList {
            add(title)
            if (year != null) add("$title $year")
        }
        for (query in queries) {
            val body = fetch(SUGGEST + encode(query) + ".json") ?: continue
            val poster = TmdbWire.parseSuggestions(body)
                .firstOrNull { it.imdbId == id }
                ?.poster
            if (!poster.isNullOrBlank()) return poster
        }
        return null
    }

    private suspend fun fetch(url: String): String? {
        fetchText?.let { return it(url) }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            if (!it.isSuccessful) return null
            return it.body?.string()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        const val SUGGEST = "https://v3.sg.media-imdb.com/suggestion/x/"
    }
}
