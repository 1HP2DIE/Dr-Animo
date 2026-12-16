package com.animo.app.net

/**
 * Keeps endpoint shapes out of text that can reach a log line, an error sheet or a screenshot.
 *
 * Provider hosts live only in the encrypted vault (see `ProviderVault`); a raw OkHttp/transport
 * exception message routinely contains the hostname or a full URL ("Failed to connect to
 * example.invalid/…"), so anything derived from a thrown message is redacted before it is logged
 * or shown. Role/step wording stays intact so the failure is still diagnosable.
 */
object SafeError {

    private val URL = Regex("(?i)\\bhttps?://[^\\s'\"<>)\\]]+")
    private val BARE_HOST = Regex("(?i)\\b(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,}\\b")

    /** Redacts URLs and bare hostnames from arbitrary text. */
    fun redact(raw: String): String {
        if (raw.isEmpty()) return raw
        val noUrls = URL.replace(raw, "[endpoint]")
        return BARE_HOST.replace(noUrls, "[host]")
    }

    /** Host-free description of [error]: its redacted message, or its class name when it has none. */
    fun message(error: Throwable?): String {
        if (error == null) return "unknown"
        val raw = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return redact(raw)
    }
}
