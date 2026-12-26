package com.animo.app.data.remote.provider.kisskh

import com.animo.app.data.remote.HttpClientFactory
import com.animo.app.player.fallback.awaitResponse
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Public drama catalogue client.
 *
 * ```
 * GET {base}/api/DramaList/List?page={n}&pageSize={ps}&type=0&sub=0&country=0&status=0&order=1
 * GET {base}/api/DramaList/Search?q={query}&type=0
 * GET {base}/api/DramaList/Drama/{id}?isq=false
 * ```
 * No API key, no login, no cookie. The mirrors publish identical JSON, so [base] is injectable
 * (one caller can point at a working mirror) with a compiled-in default.
 *
 * Playback endpoints are not called from this class: they answer 403 without a per-episode key the
 * app cannot produce natively, so this catalogue is metadata and episode listings only.
 *
 * Plain JVM (`okhttp3`, coroutines, no `android.*`), so the wire rules are unit-testable.
 */
class KisskhClient(
    private val client: OkHttpClient,
    private val base: () -> String = { DEFAULT_BASE },
    private val userAgent: String = HttpClientFactory.UA_DESKTOP,
    private val pageSize: Int = PAGE_SIZE,
    private val minIntervalMs: Long = MIN_INTERVAL_MS,
    private val log: (String) -> Unit = {},
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : KisskhCatalogue {

    private val paceLock = Mutex()

    @Volatile
    private var lastStartedAtNanos: Long = 0L

    override val isConfigured: Boolean
        get() = base().trim().isNotEmpty()

    override suspend fun cataloguePage(page: Int): Result<KisskhPage> = withContext(dispatcher) {
        val safePage = page.coerceAtLeast(1)
        runCatching {
            val body = fetch(listUrl(safePage), paced = true)
            KisskhWire.parsePage(body).copy(page = safePage)
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log("kisskh listing page $safePage failed: ${error.javaClass.simpleName}")
        }
    }

    override suspend fun searchCards(q: String): Result<List<KisskhCard>> = withContext(dispatcher) {
        val query = q.trim()
        if (query.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            KisskhWire.parseSearch(fetch(searchUrl(query), paced = false))
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log("kisskh search failed: ${error.javaClass.simpleName}")
        }
    }

    override suspend fun detail(dramaId: Int): Result<KisskhDetail> = withContext(dispatcher) {
        if (dramaId <= 0) {
            return@withContext Result.failure(IOException("kisskh drama id out of range"))
        }
        runCatching {
            KisskhWire.parseDetail(fetch(detailUrl(dramaId), paced = false))
                ?: throw IOException("kisskh detail is empty")
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log("kisskh detail $dramaId failed: ${error.javaClass.simpleName}")
        }
    }

    override fun posterUrl(raw: String): String = raw.trim()

    // ------------------------------------------------------------------ urls

    private fun origin(): String = base().trim().trimEnd('/')

    private fun listUrl(page: Int): String =
        "${origin()}/api/DramaList/List?page=$page&pageSize=$pageSize" +
            "&type=0&sub=0&country=0&status=0&order=1"

    private fun searchUrl(query: String): String =
        "${origin()}/api/DramaList/Search?q=${encode(query)}&type=0"

    private fun detailUrl(dramaId: Int): String =
        "${origin()}/api/DramaList/Drama/$dramaId?isq=false"

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    // ------------------------------------------------------------------ transport

    private suspend fun fetch(url: String, paced: Boolean): String {
        if (paced) pace()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json")
            .header("Referer", "${origin()}/")
            .get()
            .build()
        val response = client.newCall(request).awaitResponse()
        response.use {
            if (!it.isSuccessful) throw IOException("KissKH HTTP ${it.code}")
            return it.body?.string().orEmpty()
        }
    }

    /** Serial spacing between listing request starts so a full walk stays polite. */
    private suspend fun pace() {
        if (minIntervalMs <= 0L) return
        paceLock.withLock {
            val waitNanos = lastStartedAtNanos + minIntervalMs * NANOS_PER_MILLI - System.nanoTime()
            if (waitNanos > 0L) delay(waitNanos / NANOS_PER_MILLI + 1L)
            lastStartedAtNanos = System.nanoTime()
        }
    }

    companion object {
        /** One of the identical public mirrors. Override through [base] if it moves. */
        const val DEFAULT_BASE = "https://kisskh.co"

        /** Cards per listing page (live-verified: `pageSize=100` answers 100 cards). */
        const val PAGE_SIZE = 100

        /** Spacing between listing pages; detail/search are on-demand and unpaced. */
        const val MIN_INTERVAL_MS = 500L

        private const val NANOS_PER_MILLI = 1_000_000L
    }
}
