package com.animo.app.player.tmdb

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.TmdbRef
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.fallback.FallbackMatch
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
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

/**
 * Keyless resolver from a catalogue row to a TMDB id, for providers (VidZee/VidNest) that key on
 * TMDB ids and cannot be used without one.
 *
 * Chain, per `research/TMDB_FREE.md` (live-verified 2026-12-17):
 * 1. AniList id → `api.ani.zip/mappings` (`themoviedb_id`, `imdb_id`, `type`).
 * 2. Title (+ year) → IMDb suggestion JSON → best-scored `tt` id → Cinemeta meta → `moviedb_id`.
 * 3. Title → Wikidata `wbsearchentities` → QID → SPARQL claims (P345/P4947/P4983).
 *
 * Never throws: every request has its own timeout and every failure degrades to `null` (or the
 * next rung). Resolved ids are cached in memory for [cacheTtlMs].
 */
class TmdbResolver(
    private val client: OkHttpClient,
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val cacheTtlMs: Long = 24 * 60 * 60 * 1000L,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    // Optional test seam; null = use OkHttp.
    private val fetchText: (suspend (url: String) -> String?)? = null,
) {

    /** Resolve from a [SourceRequest] (titles, year, isSeries, anilistId). */
    suspend fun resolve(request: SourceRequest): TmdbRef? =
        resolve(request.titles, request.year, request.isSeries, request.anilistId)

    /** Same, explicit params. */
    suspend fun resolve(
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
        anilistId: String? = null,
    ): TmdbRef? {
        val cleanTitles = titles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanAnilist = anilistId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitles.isEmpty() && cleanAnilist == null) return null

        val key = cacheKey(cleanTitles, year, isSeries, cleanAnilist)
        cacheGet(key)?.let { ref ->
            log("tmdb ${describe(cleanTitles, year, cleanAnilist)} -> ${format(ref)} cached")
            return ref
        }

        val outcome = try {
            withContext(dispatcher) { resolveUncached(cleanTitles, year, isSeries, cleanAnilist) }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log("tmdb ${describe(cleanTitles, year, cleanAnilist)} -> unresolved (${t.message ?: t.javaClass.simpleName})")
            return null
        }

        val ref = outcome.ref
        if (ref != null) {
            cachePut(key, ref)
            log("tmdb ${describe(cleanTitles, year, cleanAnilist)} -> ${format(ref)} via ${outcome.source}")
        } else {
            log("tmdb ${describe(cleanTitles, year, cleanAnilist)} -> unresolved")
        }
        return ref
    }

    /**
     * AniList id → TMDB/IMDb mapping straight from `api.ani.zip/mappings`, validated against the
     * row's own ids.
     *
     * The upstream `ani_id` mixes MAL and AniList id spaces on some rows, so a mapping whose echoed
     * `anilist_id` disagrees, or whose `mal_id` disagrees with the row's known MAL id, is rejected
     * rather than written onto the wrong title. Returns `null` on any miss; never throws.
     */
    suspend fun resolveAnilist(anilistId: String, malId: String? = null): TmdbRef? {
        val clean = anilistId.trim()
        if (!NUMERIC.matches(clean)) return null
        val requested = clean.toIntOrNull() ?: return null
        val wantedMal = malId?.trim()?.toIntOrNull()
        return try {
            withContext(dispatcher) {
                val body = fetch(ANI_ZIP + clean) ?: return@withContext null
                val mapping = TmdbWire.parseAniZipMapping(body) ?: return@withContext null
                if (mapping.anilistId != null && mapping.anilistId != requested) return@withContext null
                if (wantedMal != null && mapping.malId != null && mapping.malId != wantedMal) {
                    return@withContext null
                }
                // AniList rows are overwhelmingly shows, so an untyped mapping defaults to series.
                val series = mapping.isSeries ?: true
                val tmdbId = mapping.tmdbId
                    ?: mapping.imdbId?.let { cinemeta(it, series) }
                    ?: return@withContext null
                TmdbRef(id = tmdbId, isSeries = series, imdbId = mapping.imdbId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            log("tmdb anilist=$clean -> unresolved (${t.message ?: t.javaClass.simpleName})")
            null
        }
    }

    private data class Outcome(val ref: TmdbRef?, val source: String)

    private suspend fun resolveUncached(
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
        anilistId: String?,
    ): Outcome {
        if (anilistId != null && NUMERIC.matches(anilistId)) {
            aniZip(anilistId, isSeries)?.let { return Outcome(it, "anizip") }
        }
        if (titles.isNotEmpty()) {
            imdbChain(titles, year, isSeries)?.let { return Outcome(it, "imdb") }
            wikidataChain(titles, isSeries)?.let { return Outcome(it, "wikidata") }
        }
        return Outcome(null, "none")
    }

    private suspend fun aniZip(anilistId: String, wantedIsSeries: Boolean?): TmdbRef? {
        val body = fetch(ANI_ZIP + anilistId) ?: return null
        val mapping = TmdbWire.parseAniZipMapping(body) ?: return null
        // AniList rows are overwhelmingly shows, so an untyped mapping defaults to series.
        val series = mapping.isSeries ?: wantedIsSeries ?: true
        mapping.tmdbId?.let { return TmdbRef(id = it, isSeries = series, imdbId = mapping.imdbId) }
        // Mapping carried only an IMDb id; Cinemeta can still turn that into a TMDB id.
        val imdbId = mapping.imdbId ?: return null
        val tmdbId = cinemeta(imdbId, series) ?: return null
        return TmdbRef(id = tmdbId, isSeries = series, imdbId = imdbId)
    }

    private suspend fun imdbChain(titles: List<String>, year: Int?, isSeries: Boolean?): TmdbRef? {
        val seen = HashSet<String>()
        for (title in titles) {
            val query = if (year != null) "$title $year" else title
            val body = fetch(IMDB_SUGGEST + encode(query) + ".json") ?: continue
            // Seen is marked before scoring so a candidate whose Cinemeta stub failed on one query
            // is not retried on the next title variant; other candidates of the next query still are.
            val candidates = TmdbWire.parseSuggestions(body).filter { seen.add(it.imdbId) }
            val ranked = TmdbWire.rankCandidates(candidates, titles, year, isSeries)
            for (candidate in ranked) {
                val series = candidate.isSeries ?: isSeries ?: false
                val tmdbId = cinemeta(candidate.imdbId, series) ?: continue
                return TmdbRef(id = tmdbId, isSeries = series, imdbId = candidate.imdbId)
            }
        }
        return null
    }

    private suspend fun cinemeta(imdbId: String, isSeries: Boolean): Int? {
        val kind = if (isSeries) "series" else "movie"
        val body = fetch("$CINEMETA_META$kind/$imdbId.json") ?: return null
        return TmdbWire.parseCinemetaTmdbId(body)
    }

    private suspend fun wikidataChain(titles: List<String>, isSeries: Boolean?): TmdbRef? {
        val title = titles.firstOrNull() ?: return null
        val searchUrl =
            "$WIKIDATA_API?action=wbsearchentities&search=${encode(title)}&language=en&format=json&limit=5"
        val searchBody = fetch(searchUrl) ?: return null
        val entity = pickWikidataEntity(TmdbWire.parseWikidataSearch(searchBody), titles) ?: return null
        val query = "SELECT ?imdb ?movie ?tv WHERE { VALUES ?item { wd:${entity.qid} } " +
            "OPTIONAL { ?item wdt:P345 ?imdb } OPTIONAL { ?item wdt:P4947 ?movie } " +
            "OPTIONAL { ?item wdt:P4983 ?tv } } LIMIT 1"
        val sparqlUrl = "$WIKIDATA_SPARQL?query=${encode(query)}&format=json"
        val claimsBody = fetch(sparqlUrl) ?: return null
        val claims = TmdbWire.parseWikidataClaims(claimsBody) ?: return null
        // Only accept the TMDB half matching the requested kind: the other half belongs to a
        // different title that merely shares the Wikidata entity's IMDb id.
        val picked = when (isSeries) {
            true -> claims.tvTmdbId?.let { it to true }
            false -> claims.movieTmdbId?.let { it to false }
            null -> claims.movieTmdbId?.let { it to false } ?: claims.tvTmdbId?.let { it to true }
        } ?: return null
        return TmdbRef(id = picked.first, isSeries = picked.second, imdbId = claims.imdbId)
    }

    private fun pickWikidataEntity(
        entities: List<TmdbWire.WikidataEntity>,
        titles: List<String>,
    ): TmdbWire.WikidataEntity? =
        entities.mapNotNull { entity ->
            val score = titles.maxOfOrNull { FallbackMatch.scoreTitle(entity.label, it) }
                ?: Int.MIN_VALUE
            if (FallbackMatch.isAcceptable(score)) entity to score else null
        }.maxByOrNull { it.second }?.first

    private suspend fun fetch(url: String): String? {
        val seam = fetchText
        val body = try {
            withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
                if (seam != null) seam(url) else okhttpFetch(url)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            null
        }
        return body?.takeIf { it.isNotBlank() }
    }

    private suspend fun okhttpFetch(url: String): String? = suspendCancellableCoroutine { cont ->
        val request = Request.Builder()
            .url(url)
            // Wikimedia answers 429 to a browser-looking UA; it wants a descriptive bot UA.
            .header("User-Agent", if (isWikidata(url)) WIKIDATA_UA else userAgent)
            .header("Accept", "application/json")
            .build()
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWith(Result.success(null))
            }

            override fun onResponse(call: Call, response: Response) {
                val body = runCatching {
                    response.use { if (it.isSuccessful) it.body?.string() else null }
                }.getOrNull()
                if (cont.isActive) cont.resumeWith(Result.success(body))
            }
        })
    }

    private fun isWikidata(url: String): Boolean =
        url.startsWith("https://www.wikidata.org/") || url.startsWith("https://query.wikidata.org/")

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private data class CacheEntry(val ref: TmdbRef, val storedAt: Long, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private fun cacheKey(
        titles: List<String>,
        year: Int?,
        isSeries: Boolean?,
        anilistId: String?,
    ): String {
        val kind = when (isSeries) {
            true -> "tv"
            false -> "movie"
            null -> "any"
        }
        val title = FallbackMatch.normalizeTitle(titles.firstOrNull().orEmpty())
        return "$kind|$title|${year ?: ""}|${anilistId ?: ""}"
    }

    private fun cacheGet(key: String): TmdbRef? {
        val entry = cache[key] ?: return null
        if (clock() >= entry.expiresAt) {
            cache.remove(key, entry)
            return null
        }
        return entry.ref
    }

    private fun cachePut(key: String, ref: TmdbRef) {
        val now = clock()
        synchronized(cache) {
            if (cache.size >= MAX_CACHE_ENTRIES && !cache.containsKey(key)) {
                val oldest = cache.entries.minByOrNull { it.value.storedAt }?.key
                if (oldest != null) cache.remove(oldest)
            }
            cache[key] = CacheEntry(ref = ref, storedAt = now, expiresAt = now + cacheTtlMs)
        }
    }

    private fun describe(titles: List<String>, year: Int?, anilistId: String?): String = buildString {
        append('"').append(titles.firstOrNull()?.takeIf { it.isNotBlank() } ?: "(no title)").append('"')
        if (year != null) append(" (").append(year).append(')')
        if (anilistId != null) append(" anilist=").append(anilistId)
    }

    private fun format(ref: TmdbRef): String = buildString {
        append(if (ref.isSeries) "tv" else "movie").append(' ').append(ref.id)
        if (ref.imdbId != null) append(" imdb=").append(ref.imdbId)
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 7_000L
        const val MAX_CACHE_ENTRIES = 128
        const val WIKIDATA_UA = "DrAnimo/1.0 (https://github.com/1HP2DIE/Dr-Animo)"
        const val IMDB_SUGGEST = "https://v3.sg.media-imdb.com/suggestion/x/"
        const val CINEMETA_META = "https://v3-cinemeta.strem.io/meta/"
        const val ANI_ZIP = "https://api.ani.zip/mappings?anilist_id="
        const val WIKIDATA_API = "https://www.wikidata.org/w/api.php"
        const val WIKIDATA_SPARQL = "https://query.wikidata.org/sparql"
        val NUMERIC = Regex("""\d+""")
    }
}
