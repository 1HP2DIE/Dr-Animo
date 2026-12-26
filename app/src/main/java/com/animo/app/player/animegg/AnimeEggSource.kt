package com.animo.app.player.animegg

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamAlternate
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
import com.animo.app.domain.repo.wantsDub
import com.animo.app.player.Media3Factory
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
 * Server 13, P0 anime fallback: AnimEgg.
 *
 * ```
 * GET {host}/search/auto/?q={title}     → JSON hits (name, url)
 * GET {host}{seriesPath}                → div.newmanga children reversed → episode links
 * GET {host}{episodePath}               → a[data-version=subbed|dubbed][data-id]
 * GET {host}/embed/{id}                 → var videoSources = [{file, label}, …]
 * GET {host}{file}  Referer: embed      → direct MP4 per quality
 * ```
 *
 * No crypto and an explicit sub/dub split per episode, so it is the second anime fallback after
 * ReAnime. The source is found by title (the site exposes no AniList/MAL ids); only an exact
 * normalised title match is accepted.
 */
class AnimeEggSource(
    private val client: OkHttpClient,
    private val host: () -> String = { ProviderVault.optionalUrl(ProviderKey.ARCHIVE_HOST).orEmpty() },
    private val userAgent: String = Media3Factory.DEFAULT_USER_AGENT,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.ANIMEGG

    private class Cached<T>(val atMs: Long, val value: T)

    /** `(episode page path, version → embed id)` per `(titles, episode)`. */
    private val episodes = ConcurrentHashMap<String, Cached<Pair<String, Map<String, String>>?>>()

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        val versions = runCatching { episode(request)?.second }.getOrNull().orEmpty()
        buildList {
            if ("subbed" in versions) {
                add(ServerLanguage(id = "sub", label = "Original (SUB)", audio = AudioTrack.SUB, languageCode = "ja"))
            }
            if ("dubbed" in versions) {
                add(ServerLanguage(id = "dub", label = "English (DUB)", audio = AudioTrack.DUB, languageCode = "en"))
            }
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            val dub = wantsDub(languageId, audio)
                ?: throw ResolveException.NotFound("that language is not on this server")
            val (episodePath, versions) = episode(request)
                ?: throw ResolveException.NotFound("title not on this server")
            val embedId = versions[if (dub) "dubbed" else "subbed"]
                ?: throw ResolveException.NotFound("no ${if (dub) "dub" else "sub"} for this episode")

            val base = base()
            val pageUrl = absolute(base, episodePath)
            val embedUrl = "$base/embed/$embedId"
            val embedHtml = get(embedUrl, referer = pageUrl)
            val sources = AnimeEggProtocol.sources(embedHtml)
            val best = sources.firstOrNull() ?: throw ResolveException.Dead("no files in the player")
            val fileBase = AnimeEggProtocol.baseUrl(embedHtml)?.trimEnd('/') ?: base

            log("animegg resolved ${best.label} for ep${request.episode.number}")
            Result.success(
                PlayableStream(
                    masterUrl = absolute(fileBase, best.path),
                    // The CDN answers 500 without the embed page as referer.
                    referer = embedUrl,
                    userAgent = userAgent,
                    audio = if (dub) AudioTrack.DUB else AudioTrack.SUB,
                    container = StreamContainer.PROGRESSIVE,
                    alternates = sources.map {
                        StreamAlternate(it.label, it.height, absolute(fileBase, it.path))
                    },
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("animegg resolve failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            Result.failure(mapError(error))
        }
    }

    /** `(episode page path, versions)`, or `null` when the title/episode is not there. */
    private suspend fun episode(request: SourceRequest): Pair<String, Map<String, String>>? {
        val titles = request.titles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (titles.isEmpty()) return null
        val key = titles.take(2).joinToString("|") + "#" + request.episode.number
        episodes[key]?.takeIf { now() - it.atMs < CACHE_TTL_MS }?.let { return it.value }

        val base = base()
        var hit: AnimeEggProtocol.Hit? = null
        for (title in titles.take(2)) {
            val url = "$base/search/auto/".toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("q", title)?.build()?.toString() ?: continue
            val body = runCatching { get(url, referer = "$base/") }.getOrNull() ?: continue
            hit = AnimeEggProtocol.match(AnimeEggProtocol.searchHits(body), titles)
            if (hit != null) break
        }

        val result = hit?.let { series ->
            val seriesPath = series.path
            val path = runCatching {
                AnimeEggProtocol.episodePath(get(absolute(base, seriesPath), referer = "$base/"), request.episode.number)
            }.getOrNull()
            path?.let {
                val versions = runCatching {
                    AnimeEggProtocol.versions(get(absolute(base, it), referer = absolute(base, seriesPath)))
                }.getOrDefault(emptyMap())
                it to versions
            }
        }
        if (episodes.size >= MAX_CACHE_ENTRIES && !episodes.containsKey(key)) {
            episodes.entries.sortedBy { it.value.atMs }
                .take(episodes.size / 3 + 1)
                .forEach { episodes.remove(it.key) }
        }
        episodes[key] = Cached(now(), result)
        return result
    }

    private fun base(): String = host().trimEnd('/').takeIf { it.startsWith("http") }
        ?: throw ResolveException.NotFound("server not configured")

    private fun absolute(base: String, path: String): String =
        if (path.startsWith("http")) path else base + (if (path.startsWith("/")) path else "/$path")

    private suspend fun get(url: String, referer: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Referer", referer)
            .get()
            .build()
        client.newCall(request).awaitResponse().use { response ->
            return when {
                response.isSuccessful -> response.body?.string().orEmpty()
                response.code == 404 || response.code == 410 ->
                    throw ResolveException.NotFound("HTTP ${response.code}")
                response.code == 403 -> throw ResolveException.Blocked("HTTP 403")
                else -> throw IOException("HTTP ${response.code}")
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
    }
}
