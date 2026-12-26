package com.animo.app.player.anizone

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.model.StreamSubtitle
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
 * Server 14, P1 anime fallback: AniZone.
 *
 * ```
 * GET {host}/anime?search={title}       → search hits (slug, titles, start_year)
 * GET {host}/anime/{slug}/{episode}     → vidstackPlayer(JSON.parse('{src, subtitles, …}'))
 * GET {src}                             → HLS master with every audio language in one file
 * ```
 *
 * AniZone is a multi-audio single stream: the episode carries no sub/dub variants, only one HLS
 * master whose `#EXT-X-MEDIA` group names the available audio tracks (`ja`, `en`, …). Languages
 * are therefore read from the master playlist instead of trusting a hardcoded dub flag.
 */
class AniZoneSource(
    private val client: OkHttpClient,
    private val host: () -> String = { ProviderVault.optionalUrl(ProviderKey.ANIZONE_HOST).orEmpty() },
    private val userAgent: String = Media3Factory.DEFAULT_USER_AGENT,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.ANIZONE

    private class Cached<T>(val atMs: Long, val value: T)

    private class EpisodeInfo(val playback: AniZoneProtocol.Playback, val audioLanguages: List<String>)

    private val slugCache = ConcurrentHashMap<String, Cached<String?>>()
    private val episodeCache = ConcurrentHashMap<String, Cached<EpisodeInfo?>>()

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val info = episode(request) ?: return@withContext emptyList()
            val audio = info.audioLanguages
            buildList {
                if (audio.isEmpty() || "ja" in audio) {
                    add(ServerLanguage(id = "sub", label = "Original (SUB)", audio = AudioTrack.SUB, languageCode = "ja"))
                }
                if ("en" in audio) {
                    add(ServerLanguage(id = "dub", label = "English (DUB)", audio = AudioTrack.DUB, languageCode = "en"))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("anizone languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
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
            val info = episode(request)
                ?: throw ResolveException.NotFound("title not on this server")
            val playback = info.playback
            val base = base()
            log("anizone resolved ep${request.episode.number} (${if (dub) "dub" else "sub"})")
            Result.success(
                PlayableStream(
                    masterUrl = playback.url,
                    referer = "$base/",
                    userAgent = userAgent,
                    audio = if (dub) AudioTrack.DUB else AudioTrack.SUB,
                    container = StreamContainer.HLS,
                    subtitles = playback.subtitles.map { subtitle ->
                        StreamSubtitle(
                            url = subtitle.url,
                            label = subtitle.label,
                            language = subtitle.language,
                            isDefault = subtitle.isDefault,
                            forced = subtitle.forced,
                        )
                    },
                    // The master playlist carries one audio rendition per language; pick ours.
                    preferredAudioLanguage = if (dub) "en" else "ja",
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("anizone resolve failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            Result.failure(mapError(error))
        }
    }

    /** The episode's player payload + the audio languages in its master playlist. */
    private suspend fun episode(request: SourceRequest): EpisodeInfo? {
        val number = request.episode.number.coerceAtLeast(1)
        val slug = slugFor(request) ?: return null
        val key = "$slug|$number"
        episodeCache[key]?.takeIf { now() - it.atMs < CACHE_TTL_MS }?.let { return it.value }

        val base = base()
        val pageUrl = "$base/anime/$slug/$number"
        val pageHtml = runCatching { get(pageUrl, referer = "$base/anime/$slug") }.getOrNull()
        val playback = pageHtml?.let(AniZoneProtocol::playback)
        val info = playback?.let {
            val master = runCatching { get(it.url, referer = "$base/") }.getOrNull().orEmpty()
            EpisodeInfo(it, AniZoneProtocol.audioLanguages(master))
        }

        if (episodeCache.size >= MAX_CACHE_ENTRIES && !episodeCache.containsKey(key)) {
            episodeCache.entries.sortedBy { it.value.atMs }
                .take(episodeCache.size / 3 + 1)
                .forEach { episodeCache.remove(it.key) }
        }
        episodeCache[key] = Cached(now(), info)
        return info
    }

    /** Title → AniZone slug, cached per `(titles, year)`; `null` when no hit matches. */
    private suspend fun slugFor(request: SourceRequest): String? {
        val titles = request.titles.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (titles.isEmpty()) return null
        val key = titles.take(2).joinToString("|") + "#" + (request.year ?: "")
        slugCache[key]?.takeIf { now() - it.atMs < CACHE_TTL_MS }?.let { return it.value }

        val base = base()
        var slug: String? = null
        for (title in titles.take(2)) {
            val url = "$base/anime".toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("search", title)?.build()?.toString() ?: continue
            val html = runCatching { get(url, referer = "$base/") }.getOrNull() ?: continue
            val hit = AniZoneProtocol.pick(AniZoneProtocol.searchHits(html), titles, request.year)
            if (hit != null) {
                slug = hit.slug
                break
            }
        }
        if (slugCache.size >= MAX_CACHE_ENTRIES && !slugCache.containsKey(key)) {
            slugCache.entries.sortedBy { it.value.atMs }
                .take(slugCache.size / 3 + 1)
                .forEach { slugCache.remove(it.key) }
        }
        slugCache[key] = Cached(now(), slug)
        return slug
    }

    private fun base(): String = host().trimEnd('/').takeIf { it.startsWith("http") }
        ?: throw ResolveException.NotFound("server not configured")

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
