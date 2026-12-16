package com.animo.app.player.fallback

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException

/**
 * Cancellation-aware bridge from OkHttp's callback API.
 *
 * The fallback sources are probed in parallel with a timeout (see
 * `MovieLinkStreamRepository.serverOptions`). A blocking `execute()` ignores coroutine cancellation,
 * so a slow host would hold the server menu past the timeout; enqueueing lets the timeout cancel the
 * call. Shared by [com.animo.app.player.castle.CastleSource] and
 * [com.animo.app.player.netmirror.NetMirrorSource].
 */
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (!continuation.isActive) {
                    response.close()
                    return
                }
                continuation.resume(response)
            }

            override fun onFailure(call: Call, error: IOException) {
                if (continuation.isActive) continuation.resumeWithException(error)
            }
        },
    )
    continuation.invokeOnCancellation {
        runCatching { cancel() }
    }
}
