package com.animo.app.youtube.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.coroutineContext

/** A freshly resolved track. [length] is what the player response said, when it said anything. */
data class YoutubeSource(val url: String, val itag: Int, val length: Long?)

/**
 * Downloads one googlevideo track into [fetch]'s part file in ranged chunks (an open-ended request
 * is throttled to playback speed). The part file's length is the resume point. An expired URL is
 * re-resolved once per failure; bytes are kept only when the new URL serves the same format and
 * length.
 */
class YoutubeRangeFetcher(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val chunkBytes: Long = YoutubeDownloadRules.CHUNK_BYTES,
    private val retryDelayMs: Long = 2_000L,
) {

    /** Returns the track's total size once [part] holds all of it. */
    suspend fun fetch(
        part: File,
        initial: YoutubeSource,
        knownTotal: Long?,
        refresh: suspend () -> YoutubeSource,
        onProgress: suspend (have: Long, total: Long?) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        var source = initial
        var total = initial.length ?: knownTotal
        var refreshed = false
        var failures = 0
        while (true) {
            coroutineContext.ensureActive()
            if (total != null && part.length() > total) part.delete()
            val have = part.length()
            val range = YoutubeDownloadRules.nextRange(have, total, chunkBytes) ?: break
            val request = Request.Builder()
                .url(source.url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=${range.first}-${range.last}")
                .build()
            val call = client.newCall(request)
            var expired = false
            var complete = false
            try {
                val response = call.await()
                response.use { reply ->
                    when (reply.code) {
                        403, 410 -> expired = true
                        206 -> {
                            val contentRange = YoutubeDownloadRules.contentRange(reply.header("Content-Range"))
                            if (contentRange == null || contentRange.start != range.first) {
                                // Not the bytes that were asked for: never append them at the wrong offset.
                                part.delete()
                                throw IOException("YouTube answered the wrong byte range")
                            }
                            val served = contentRange.total
                            if (served != null && total != null && served != total) {
                                // Another encode behind the same format: start this track over.
                                part.delete()
                                total = served
                                throw IOException("the file keeps changing size")
                            }
                            total = total ?: served
                            val got = append(reply, call, part, total, onProgress)
                            if (got == 0L) throw IOException("the server sent no data")
                            failures = 0
                            refreshed = false
                        }
                        200 -> {
                            // The range was ignored: this body is the whole file.
                            part.delete()
                            val length = reply.body?.contentLength()?.takeIf { it > 0L }
                            append(reply, call, part, length, onProgress)
                            total = length ?: part.length()
                            if (part.length() < (length ?: 0L)) throw IOException("the download was cut short")
                            complete = true
                            failures = 0
                            refreshed = false
                        }
                        416 -> {
                            // A 416 with `bytes * /TOTAL` says how long the file really is.
                            val served = YoutubeDownloadRules.contentRange(reply.header("Content-Range"))?.total
                            when {
                                served == null -> {
                                    part.delete()
                                    throw IOException("YouTube refused the range")
                                }
                                part.length() == served -> {
                                    total = served
                                    complete = true
                                }
                                else -> {
                                    // The part is not a prefix of the file the server has: start over.
                                    part.delete()
                                    total = served
                                    throw IOException("YouTube refused the range")
                                }
                            }
                        }
                        else -> throw IOException("YouTube answered HTTP ${reply.code}")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                coroutineContext.ensureActive()
                if (++failures > MAX_FAILURES) throw error
                delay(retryDelayMs * failures)
                continue
            }
            if (expired) {
                if (refreshed) throw IOException("YouTube refused the download (the link expired)")
                val fresh = refresh()
                val sameContent = fresh.itag == source.itag &&
                    (fresh.length == null || total == null || fresh.length == total)
                if (!sameContent) {
                    part.delete()
                    total = fresh.length
                }
                source = fresh
                refreshed = true
                continue
            }
            onProgress(part.length(), total)
            if (complete) break
        }
        part.length()
    }

    /**
     * Writes the body to the end of [part], reporting about once a second so slow chunks still
     * move. A blocking read is cancelled promptly by cancelling [call] on coroutine cancellation.
     */
    private suspend fun append(
        response: Response,
        call: Call,
        part: File,
        total: Long?,
        onProgress: suspend (have: Long, total: Long?) -> Unit,
    ): Long {
        val input = response.body?.byteStream() ?: return 0L
        var written = 0L
        var reportedAt = System.currentTimeMillis()
        FileOutputStream(part, true).use { output ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                coroutineContext.ensureActive()
                val count = read(call, input, buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                written += count
                if (System.currentTimeMillis() - reportedAt >= REPORT_MS) {
                    reportedAt = System.currentTimeMillis()
                    onProgress(part.length(), total)
                }
            }
        }
        return written
    }

    /** Sends [this] call without blocking cancellation: the call is cancelled with the coroutine. */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        val call = this
        continuation.invokeOnCancellation { runCatching { call.cancel() } }
        try {
            continuation.resumeWith(Result.success(call.execute()))
        } catch (error: Throwable) {
            continuation.resumeWith(Result.failure(error))
        }
    }

    /** One blocking read, cancelled through [call] so a 20 s read timeout never stalls a pause. */
    private suspend fun read(call: Call, input: InputStream, buffer: ByteArray): Int =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { call.cancel() } }
            try {
                continuation.resumeWith(Result.success(input.read(buffer)))
            } catch (error: Throwable) {
                continuation.resumeWith(Result.failure(error))
            }
        }

    private companion object {
        const val BUFFER = 64 * 1024
        const val MAX_FAILURES = 4
        const val REPORT_MS = 1_000L
    }
}
