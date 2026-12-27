package com.animo.app.player.anivoflix

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.PlayableStream
import com.animo.app.domain.model.StreamContainer
import com.animo.app.player.ResolveException
import com.animo.app.player.fallback.awaitResponse
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Turns an AnivoFlix episode link into a progressive stream.
 *
 * ## The measured chain (live, 2026-12-27)
 * Episode documents do not hold a media file; they hold one embed link:
 *
 * ```
 * https://<embed-host>/embed/<key>
 *     → 302 → https://<mirror-host>/embed/<key>          (HTML)
 *     → HTML references  https://<player-host>/play/<session>
 *     → GET  https://<player-host>/play/<session>?check=1  → {"ready":true,"streamUrl":"…"}
 *     → streamUrl: HTTP 206 · video/x-matroska · range-enabled, no headers required
 * ```
 *
 * A freshly added episode can answer `{"ready":false}` while the host prepares it (its own page
 * says 5–10 minutes), so the poll is retried [maxPolls] times with [pollDelayMs] between tries and
 * ends in a readable "still being prepared" not-found error instead of a dead URL.
 *
 * Older movie rows carry a short-link player (`…#<key>`): the hash key is resolved through the
 * player's own `api/public/resolve` endpoint, whose answer is then resolved like any other link.
 * Direct media URLs (`.mp4`, `.mkv`, `.m3u8`, …) are returned as-is, so the resolver also works if
 * the provider switches a row to a direct file.
 *
 * Plain JVM (okhttp3 + kotlinx.serialization, no `android.*`), so every rule is unit-testable with
 * an OkHttp interceptor; nothing here logs a hostname.
 *
 * @param userAgent browser UA for the embed/check requests; the media CDN needs no special header.
 * @param pollDelayMs wait between `check=1` polls.
 * @param maxPolls poll attempts before giving up on a "preparing" answer.
 * @param pause injectable wait (tests observe the retry without sleeping).
 */
class AnivoFlixPlayback(
    private val client: OkHttpClient,
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val pollDelayMs: Long = POLL_DELAY_MS,
    private val maxPolls: Int = MAX_POLLS,
) {

    /** Reference to a provider player session parsed out of an embed page. */
    data class PlayerRef(val host: String, val session: String) {
        val checkUrl: String get() = "https://$host/play/$session?check=1"
    }

    /** Answer of the player's `check=1` endpoint. */
    data class PollAnswer(val ready: Boolean, val streamUrl: String?)

    suspend fun resolve(link: String, audio: AudioTrack): Result<PlayableStream> {
        val trimmed = link.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("http", ignoreCase = true)) {
            return Result.failure(ResolveException.NotFound(NO_SOURCE_MESSAGE))
        }
        return try {
            val stream = withContext(dispatcher) { resolveLink(trimmed, audio, depth = 0) }
            log("anivoflix stream resolved (${stream.container})")
            Result.success(stream)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: ResolveException) {
            log("anivoflix resolve failed: ${error.javaClass.simpleName}")
            Result.failure(error)
        } catch (error: IOException) {
            log("anivoflix resolve failed: network (${error.javaClass.simpleName})")
            Result.failure(ResolveException.Network(error))
        } catch (error: Exception) {
            log("anivoflix resolve failed: ${error.javaClass.simpleName}")
            Result.failure(ResolveException.Parse("${error.javaClass.simpleName}: ${error.message.orEmpty()}"))
        }
    }

    private suspend fun resolveLink(link: String, audio: AudioTrack, depth: Int): PlayableStream {
        directContainer(link)?.let { container ->
            return PlayableStream(
                masterUrl = link,
                referer = "",
                userAgent = userAgent,
                audio = audio,
                container = container,
            )
        }

        val shortKey = shortLinkKey(link)
        if (shortKey != null) {
            if (depth >= MAX_DEPTH) throw ResolveException.NotFound(NO_SOURCE_MESSAGE)
            val resolved = resolveShortLink(link, shortKey)
                ?: throw ResolveException.NotFound(NO_SOURCE_MESSAGE)
            return resolveLink(resolved, audio, depth + 1)
        }

        val html = getText(link) ?: throw ResolveException.NotFound(NO_SOURCE_MESSAGE)
        val ref = parsePlayerRef(html)
            ?: throw ResolveException.NotFound(NO_SOURCE_MESSAGE)
        val streamUrl = pollStream(ref)
        return PlayableStream(
            masterUrl = streamUrl,
            referer = "",
            userAgent = userAgent,
            audio = audio,
            container = StreamContainer.PROGRESSIVE,
        )
    }

    /** Resolves a `#<key>` short link through the player's public resolve endpoint. */
    private suspend fun resolveShortLink(url: String, key: String): String? {
        val base = url.substringBefore('#').trimEnd('/')
        val host = base.toHttpUrlOrNull()?.host ?: return null
        val query = buildString {
            append("file1=").append(URLEncoder.encode(key, "UTF-8"))
            append("&host=").append(URLEncoder.encode(host, "UTF-8"))
        }
        val body = getText("$base/api/public/resolve?$query", mapOf("X-Forwarded-Host" to host)) ?: return null
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val ok = (root["ok"] as? JsonPrimitive)?.booleanOrNull == true
        if (!ok) return null
        return (root["url"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.startsWith("http") }
    }

    private suspend fun pollStream(ref: PlayerRef): String {
        val attempts = maxPolls.coerceAtLeast(1)
        repeat(attempts) { attempt ->
            val body = getText(ref.checkUrl)
            val answer = body?.let(::parsePlayAnswer)
            if (answer?.ready == true && !answer.streamUrl.isNullOrBlank()) return answer.streamUrl
            if (attempt < attempts - 1) pause(pollDelayMs)
        }
        throw ResolveException.NotFound(PREPARING_MESSAGE)
    }

    private suspend fun getText(url: String, headers: Map<String, String> = emptyMap()): String? {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        return response.use { result ->
            if (result.isSuccessful) result.body?.string() else null
        }
    }

    companion object {
        /** Shown when a title publishes no link the resolver can open. */
        const val NO_SOURCE_MESSAGE = "No source available for this episode"

        /** Shown while the provider's player still answers `ready:false`. */
        const val PREPARING_MESSAGE = "This episode is still being prepared"

        /** Host suffix the player session must live on before we call its check endpoint. */
        private const val PLAYER_HOST_SUFFIX = "toxhost.workers.dev"

        private const val POLL_DELAY_MS = 2_000L
        private const val MAX_POLLS = 3
        private const val MAX_DEPTH = 2

        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        private val PLAYER_REF = Regex(
            """(?:https?:)?//([a-z0-9.-]+)/play/([A-Za-z0-9_-]{8,})""",
            RegexOption.IGNORE_CASE,
        )

        private val MEDIA_EXTENSIONS = listOf(".mp4", ".mkv", ".webm", ".mov", ".avi")

        /**
         * Container a directly playable URL maps onto, or `null` when the URL is an embed/player
         * page that still needs resolving. Query and fragment are ignored so a signed `.mkv?t=…`
         * is still recognised.
         */
        fun directContainer(url: String): StreamContainer? {
            val path = url.substringBefore('#').substringBefore('?').lowercase()
            return when {
                path.endsWith(".m3u8") || path.endsWith(".m3u") -> StreamContainer.HLS
                MEDIA_EXTENSIONS.any { path.endsWith(it) } -> StreamContainer.PROGRESSIVE
                else -> null
            }
        }

        /** Player session referenced by an embed page, when it points at a known player host. */
        fun parsePlayerRef(html: String): PlayerRef? {
            for (match in PLAYER_REF.findAll(html)) {
                val host = match.groupValues[1].lowercase()
                if (host == PLAYER_HOST_SUFFIX || host.endsWith(".$PLAYER_HOST_SUFFIX")) {
                    return PlayerRef(host = host, session = match.groupValues[2])
                }
            }
            return null
        }

        /** Parses `{"ready":true,"streamUrl":"…"}`; `null` on malformed input. */
        fun parsePlayAnswer(body: String): PollAnswer? {
            val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val ready = (root["ready"] as? JsonPrimitive)?.booleanOrNull == true
            val streamUrl = (root["streamUrl"] as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.startsWith("http") }
            return PollAnswer(ready = ready && streamUrl != null, streamUrl = streamUrl)
        }

        /** Key of a `…#<key>` short link; `null` for ordinary URLs. */
        fun shortLinkKey(url: String): String? {
            val hash = url.substringAfter('#', "").substringBefore('&').trim()
            if (hash.isEmpty()) return null
            val host = url.substringBefore('#').toHttpUrlOrNull()?.host?.lowercase() ?: return null
            if (!host.endsWith("strp2p.com")) return null
            return hash.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{3,64}""")) }
        }
    }
}
