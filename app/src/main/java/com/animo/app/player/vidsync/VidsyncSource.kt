package com.animo.app.player.vidsync

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamServer
import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.domain.repo.SourceRequest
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
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Server 8: VidSync R2 manifests + shard workers (Anime catalogue, keyed by AniList id).
 *
 * ## Chain
 * ```
 * GET {vidsync_r2}/anime/{anilist}/1_{episode}.json → sources[] (provider, audio, quality, url)
 * GET <source url / fallbackProxyUrl on a shard worker> → HLS playlist or MP4 (Range-friendly)
 * ```
 * R2 manifests are unauthenticated, cached for months, and list every provider VidSync scraped
 * (MovieBox, NetMirror, Castle, KissKH) with per-language, per-quality URLs on the rotating shard
 * workers. Anime rows in this app carry their AniList id, which is the manifest key.
 *
 * Resolution picks the best healthy source for the requested audio: highest quality, then source
 * rank. Relative proxy URLs are rooted at the first vault shard host; manifests that still point at
 * the retired `vidsync.pro` media origin are skipped. Subtitles listed on the source/manifest are
 * mapped to side-car URLs.
 *
 * Plain JVM (`okhttp3`, coroutines, no `android.*`); hosts come from [ProviderVault] slots
 * `vidsync_r2` and `vidsync_shards`.
 */
class VidsyncSource(
    private val client: OkHttpClient,
    private val r2Base: () -> String = {
        ProviderVault.optionalUrl(ProviderKey.VIDSYNC_R2)?.trim().orEmpty()
    },
    private val shards: () -> List<String> = {
        ProviderVault.list(ProviderKey.VIDSYNC_SHARDS)
    },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : FallbackStreamSource {

    override val server: StreamServer = StreamServer.VIDSYNC

    private class Cached(val atMs: Long, val manifest: VidsyncProtocol.Manifest)

    private val cache = ConcurrentHashMap<String, Cached>()

    override suspend fun languages(request: SourceRequest): List<ServerLanguage> = withContext(dispatcher) {
        try {
            val manifest = loadManifest(request) ?: return@withContext emptyList()
            VidsyncProtocol.languages(manifest)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            log("vidsync languages failed: ${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            emptyList()
        }
    }

    override suspend fun resolve(
        request: SourceRequest,
        audio: AudioTrack,
        languageId: String?,
    ): Result<PlayableStream> = withContext(dispatcher) {
        try {
            val manifest = loadManifest(request)
                ?: throw ResolveException.NotFound("no VidSync manifest for this episode")
            val pick = VidsyncProtocol.pick(manifest, languageId, audio, shards())
                ?: throw ResolveException.NotFound("no playable VidSync source for this episode")
            log("vidsync resolved ${pick.providerName} ${pick.container} ${pick.url.take(48)}")
            Result.success(
                PlayableStream(
                    masterUrl = pick.url,
                    referer = VidsyncProtocol.refererOf(pick.url),
                    userAgent = userAgent,
                    audio = pick.audio,
                    container = pick.container,
                    subtitles = pick.subtitles,
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Result.failure(mapError(error))
        }
    }

    private suspend fun loadManifest(request: SourceRequest): VidsyncProtocol.Manifest? {
        val anilist = request.anilistId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val episode = request.episode.number.coerceAtLeast(1)
        val base = r2Base().trim().trimEnd('/').takeIf { it.startsWith("http") } ?: return null
        val key = "$anilist|$episode"
        cache[key]?.takeIf { now() - it.atMs < TTL_MS }?.let { return it.manifest }

        val url = "$base/anime/$anilist/1_$episode.json"
        val body = fetch(url)
        val manifest = VidsyncProtocol.parseManifest(body) ?: return null
        if (cache.size >= MAX_CACHE && !cache.containsKey(key)) {
            cache.entries.sortedBy { it.value.atMs }.take(cache.size / 3 + 1).forEach { cache.remove(it.key) }
        }
        cache[key] = Cached(now(), manifest)
        return manifest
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
            when {
                it.isSuccessful -> return it.body?.string().orEmpty()
                it.code == 404 || it.code == 410 -> throw ResolveException.NotFound("VidSync manifest HTTP ${it.code}")
                it.code == 403 -> throw ResolveException.Blocked("VidSync manifest HTTP 403")
                else -> throw IOException("VidSync manifest HTTP ${it.code}")
            }
        }
    }

    private fun mapError(error: Throwable): ResolveException = when (error) {
        is ResolveException -> error
        is IOException -> ResolveException.Network(error)
        else -> ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
    }

    private companion object {
        private const val TTL_MS = 10 * 60 * 1000L
        private const val MAX_CACHE = 64
    }
}
