package com.animo.app.download

import com.animo.app.player.ResolveException
import java.io.FileNotFoundException
import java.io.InterruptedIOException

/**
 * Whether another server has a chance at this failure.
 *
 * A refused file, a dead host, a truncated body or a resolver failure (embed dead/blocked/parse/
 * network) is the server's fault; a full disk or a vanished folder is ours, and retrying elsewhere
 * would only burn the same traffic again. The old `when` used `else -> false`, so [ResolveException]
 * — which is not an `IOException` — and wrapped causes were classified as local failures, silently
 * disabling the download queue's server fallback (BD-03).
 */
internal fun Throwable.isServerProblem(depth: Int = 0): Boolean = when (this) {
    is DownloadException -> true
    is ResolveException -> true
    is FileNotFoundException -> false
    is SecurityException -> false
    is java.net.UnknownHostException,
    is java.net.ConnectException,
    is java.net.SocketTimeoutException,
    is java.net.SocketException,
    is InterruptedIOException,
    is javax.net.ssl.SSLException,
    -> true
    is java.io.IOException -> {
        val text = message
        if (text != null && (text.startsWith("HTTP ") || text.startsWith("short ") || text.startsWith("range "))) {
            true
        } else {
            val nested = cause
            depth < MAX_CAUSE_DEPTH && nested != null && nested !== this &&
                nested.isServerProblem(depth + 1)
        }
    }
    else -> {
        val nested = cause
        depth < MAX_CAUSE_DEPTH && nested != null && nested !== this &&
            nested.isServerProblem(depth + 1)
    }
}

private const val MAX_CAUSE_DEPTH = 8
