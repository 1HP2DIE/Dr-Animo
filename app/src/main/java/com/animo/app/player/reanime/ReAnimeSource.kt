package com.animo.app.player.reanime

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.player.Media3Factory
import com.animo.app.player.MirrorStreamSource
import com.animo.app.player.ResolveException
import com.animo.app.player.fallback.awaitResponse
import com.animo.app.provider.ProviderKey
import com.animo.app.provider.ProviderVault
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 12, P0 anime fallback: ReAnime.
 *
 * ```
 * GET {base}/api/v1/search?limit=20&typeahead=1&q={title}   → results[].anilist_id
 * GET {base}/api/flix/{anilistId}/{episode}                 → servers[] (sub/dub)   [MirrorProtocol]
 * GET https://flixcloud.cc/d/{aid}/__data.json → ticket → progress → signed file   [MirrorProtocol]
 * ```
 *
 * ReAnime is Server 3's backend, so the file half is delegated to [MirrorStreamSource] unchanged.
 * What this source adds is the join the catalogue row often lacks: when `anime.ani_id` is blank, the
 * AniList id is discovered from the title through the search endpoint and cached per title. A row
 * that already carries an AniList id skips the search entirely.
 */
class ReAnimeSource(
    private val client: OkHttpClient,
    private val api: () -> String = { ProviderVault.optionalUrl(ProviderKey.MIRROR_API).orEmpty() },
    private val player: () -> String = { ProviderVault.optionalUrl(ProviderKey.MIRROR_PLAYER).orEmpty() },
    private val userAgent: String = Media3Factory.DEFAULT_USER_AGENT,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.REANIME

    private val flix = MirrorStreamSource(client, api, player, userAgent, now, Dispatchers.IO)

    private class Cached(val atMs: Long, val anilistId: String?)

    private val ids = ConcurrentHashMap<String, Cached>()

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val anilist = anilistFor(request) ?: return@withContext emptyList()
            flix.languages(request.copy(anilistId = anilist))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("reanime languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            val anilist = anilistFor(request)
                ?: throw ResolveException.NotFound("title not found by name")
            flix.resolve(request.copy(anilistId = anilist), audio, languageId)
                .onFailure { log("reanime resolve failed: ${it.message.orEmpty()}") }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(mapError(error))
        }
    }

    /**
     * AniList id for the row: the row's own id when numeric, else the best title hit from search.
     * `null` is a normal outcome (unknown title, search down), never an exception.
     */
    private suspend fun anilistFor(request: SourceRequest): String? {
        val own = request.anilistId?.trim()?.takeIf { NUMERIC.matches(it) }
        if (own != null) return own

        val titles = request.titles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (titles.isEmpty()) return null

        val key = titles.take(2).joinToString("|") + "#" + (request.year ?: "")
        ids[key]?.takeIf { now() - it.atMs < CACHE_TTL_MS }?.let { return it.anilistId }

        val base = api().trimEnd('/').takeIf { it.startsWith("http") } ?: return null
        var found: String? = null
        for (title in titles.take(2)) {
            val url = base.toHttpUrlOrNull()?.newBuilder()
                ?.addPathSegments("api/v1/search")
                ?.addQueryParameter("limit", "20")
                ?.addQueryParameter("typeahead", "1")
                ?.addQueryParameter("q", title)
                ?.build()?.toString() ?: continue
            val body = runCatching { get(url, referer = "$base/") }.getOrNull() ?: continue
            val hit = ReAnimeProtocol.pick(
                hits = ReAnimeProtocol.searchHits(body),
                titles = titles,
                year = request.year,
            )
            if (hit?.anilistId != null) {
                found = hit.anilistId.toString()
                break
            }
        }

        if (ids.size >= MAX_CACHE_ENTRIES && !ids.containsKey(key)) {
            ids.entries.sortedBy { it.value.atMs }.take(ids.size / 3 + 1).forEach { ids.remove(it.key) }
        }
        ids[key] = Cached(now(), found)
        return found
    }

    private suspend fun get(url: String, referer: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Referer", referer)
            .get()
            .build()
        client.newCall(request).awaitResponse().use { response ->
            return when {
                response.isSuccessful -> response.body?.string().orEmpty()
                response.code == 404 || response.code == 410 ->
                    throw ResolveException.NotFound("search HTTP ${response.code}")
                response.code == 403 -> throw ResolveException.Blocked("search HTTP 403")
                else -> throw IOException("search HTTP ${response.code}")
            }
        }
    }

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L
        const val MAX_CACHE_ENTRIES = 64
        val NUMERIC = Regex("""\d+""")
    }
}
