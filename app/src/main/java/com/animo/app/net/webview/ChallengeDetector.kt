package com.animo.app.net.webview

import com.animo.app.net.ChallengeMarkers

/**
 * Recognises the interstitials an edge puts in front of a page when it wants a browser instead of
 * an HTTP client ("Just a moment", DDoS-Guard, Turnstile).
 *
 * Nothing is parsed as HTML and nothing is fetched: every marker below is a literal those pages
 * ship, and one hit is enough. Matching is deliberately generous — a false positive only means the
 * WebView is asked to warm up (and the replay decides for real), while a false negative would let
 * the ladder return a challenge page as if it were content.
 */
internal object ChallengeDetector {

    /** The cookie Cloudflare issues once its JS challenge passes. */
    val DEFAULT_CLEARANCE_COOKIES: Set<String> = ChallengeMarkers.DEFAULT_CLEARANCE_COOKIES

    private val STRONG_MARKERS: List<String> = listOf(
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

    /** A script URL Cloudflare also injects into ordinary pages — only a hint, never proof. */
    private const val SCRIPT_MARKER = "challenge-platform"

    /**
     * First marker found in [title] or [body], or `null` when the page looks like real content.
     * The returned marker is logged and put in the `Refused` reason, so it stays a short literal.
     *
     * Strong markers win anywhere. The bare `challenge-platform` script marker only counts when the
     * document is small and has no real content title: Cloudflare injects the same JS-detection
     * bootstrap (`/cdn-cgi/challenge-platform/scripts/jsd/main.js`) into ordinary pages, and the
     * real-page title ("Gopal Bhar", "Episode 12"…) must not be misread as an interstitial.
     */
    fun marker(title: String?, body: String?): String? {
        if (body != null && body.length > ChallengeMarkers.MAX_CHALLENGE_CHARS) return null
        val titleText = title.orEmpty()
        val haystack = buildString {
            if (titleText.isNotBlank()) append(titleText).append('\n')
            if (!body.isNullOrBlank()) append(body)
        }.lowercase()
        if (haystack.isEmpty()) return null
        STRONG_MARKERS.firstOrNull { it in haystack }?.let { return it }
        if (SCRIPT_MARKER in haystack) {
            val titleLooksReal = titleText.isNotBlank() &&
                STRONG_MARKERS.none { it in titleText.lowercase() }
            if (!titleLooksReal) return SCRIPT_MARKER
        }
        return null
    }

    /**
     * Same test for a raw HTTP body. A JSON or plain-text payload is never scanned: an API is
     * allowed to contain the words "just a moment" in a title field, and losing that response
     * would be far worse than skipping a challenge check on it.
     */
    fun markerInDocument(document: String?): String? {
        if (document.isNullOrBlank()) return null
        if (!document.trimStart().startsWith("<")) return null
        // Real pages carry a content title; extracting it keeps an ordinary page with Cloudflare's
        // injected JS-detection bootstrap from being misread as an interstitial.
        val title = TITLE.find(document)?.groupValues?.getOrNull(1)
        return marker(title, document)
    }

    private val TITLE = Regex("(?is)<title[^>]*>(.*?)</title>")

    /** `cf_clearance=...` (or another configured name) is present in a `Cookie` header. */
    fun hasClearance(
        cookieHeader: String?,
        names: Set<String> = DEFAULT_CLEARANCE_COOKIES,
    ): Boolean = cookieNames(cookieHeader).any { name -> names.any { it.equals(name, ignoreCase = true) } }

    fun cookieNames(cookieHeader: String?): Set<String> {
        if (cookieHeader.isNullOrBlank()) return emptySet()
        return cookieHeader.split(';')
            .map { it.substringBefore('=').trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }
}
