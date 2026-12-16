package com.animo.app.net

/**
 * One answer from a third-party page, independent of who fetched it.
 *
 * [channel] is part of the payload on purpose: when a host starts refusing the desktop fingerprint
 * the log line "which rung answered" is the only cheap way to tell an OkHttp success from a
 * browser-context success after the fact.
 */
data class TransportResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, String>,
    val channel: String,
)

/** One way of reaching a host: OkHttp today, an invisible WebView tomorrow. */
interface TransportChannel {

    val name: String

    suspend fun execute(url: String, headers: Map<String, String>, timeoutMs: Long): ChannelOutcome

    /**
     * The same rung with a request body.
     *
     * The default is [ChannelOutcome.Failed] rather than `Refused`: a channel that has no POST path
     * says nothing about the host's opinion of us, and `Refused` would arm that host's backoff and
     * make every later GET pay for a limitation that lives on our side.
     */
    suspend fun post(
        url: String,
        body: String,
        headers: Map<String, String>,
        timeoutMs: Long,
    ): ChannelOutcome = ChannelOutcome.Failed(UnsupportedOperationException("$name has no POST path"))
}

sealed interface ChannelOutcome {

    data class Ok(val response: TransportResponse) : ChannelOutcome

    /** This channel is refused (403/429/challenge page) — try the next one, not "dead". */
    data class Refused(val reason: String) : ChannelOutcome

    data class Failed(val error: Throwable) : ChannelOutcome
}

/**
 * Shared "is this a Cloudflare/edge interstitial" heuristic.
 *
 * The markers alone are not enough: Cloudflare injects its JS-detection bootstrap
 * (`/cdn-cgi/challenge-platform/scripts/jsd/main.js`) into **ordinary** pages too (measured
 * 2026-11-26 on the second catalogue: a real title page is ~535 KB while a block page is a ~6 KB
 * interstitial). Matching on the marker alone therefore declared every real page a block and took a
 * whole catalogue offline. The size gate distinguishes them, and a `cf-mitigated: challenge` header
 * is still trusted outright — it is the origin saying so.
 */
internal object ChallengeMarkers {

    /** Largest body that can still be an interstitial; a real content page is far past this. */
    const val MAX_CHALLENGE_CHARS = 64_000

    /** The cookie Cloudflare issues once its JS challenge passes. */
    val DEFAULT_CLEARANCE_COOKIES: Set<String> = setOf("cf_clearance")

    /**
     * Markers that only appear on an interstitial, never on a content page.
     */
    private val strongMarkers = listOf(
        "just a moment",
        "attention required",
        "checking your browser",
        "checking if the site connection is secure",
        "verifying you are human",
        "enable javascript and cookies to continue",
        "cf-browser-verification",
        "cf_chl_",
        "ddos-guard",
    )

    /**
     * Cloudflare injects its JS-detection bootstrap (`/cdn-cgi/challenge-platform/scripts/jsd/
     * main.js` + `__CF$cv$params`) into **ordinary** pages too, so this is only a hint. It counts
     * when the document has no real content title — a 19 KB player shell (`/p/<token>`) carries a
     * normal `<title>` and was being misread as a challenge, which collapsed every MovieLink
     * episode load into "no playable entry".
     */
    private const val SCRIPT_MARKER = "challenge-platform"

    private val TITLE = Regex("(?is)<title[^>]*>(.*?)</title>")

    /**
     * True when [body] (optionally accompanied by a `cf-mitigated` header value) looks like an
     * interstitial. A body larger than [MAX_CHALLENGE_CHARS] is never a challenge page.
     */
    fun present(body: String, mitigated: String? = null): Boolean {
        if (mitigated?.contains("challenge", ignoreCase = true) == true) return true
        if (body.isEmpty()) return false
        if (body.length > MAX_CHALLENGE_CHARS) return false
        val haystack = body.lowercase()
        if (strongMarkers.any { it in haystack }) return true
        if (SCRIPT_MARKER in haystack) {
            val title = TITLE.find(body)?.groupValues?.getOrNull(1).orEmpty().lowercase()
            val titleLooksReal = title.isNotBlank() && strongMarkers.none { it in title }
            if (!titleLooksReal) return true
        }
        return false
    }

    /** Same verdict given an HTTP status and the `cf-mitigated` header. */
    fun looksLikeChallenge(code: Int, body: String, mitigated: String? = null): Boolean =
        present(body, mitigated)
}
