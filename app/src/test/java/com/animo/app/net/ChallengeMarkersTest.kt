package com.animo.app.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression: Cloudflare injects the jsd bootstrap (`/cdn-cgi/challenge-platform/scripts/jsd/
 * main.js` + `__CF$cv$params`) into ordinary pages. A small real page (e.g. the MovieLink `/p/`
 * player shell, ~19 KB) used to trip the bare `challenge-platform` marker, so every episode load
 * failed with "no playable entry".
 */
class ChallengeMarkersTest {

    private fun realPage() = """
        <!doctype html><html><head>
        <title>The Great Mouse Detective (1986) · MovieLinkBD</title>
        </head><body>
        <script>(function(){function c(){var d=document.createElement('script');
        d.innerHTML="window.__CF${'$'}cv${'$'}params={r:'abc',t:'123'};";
        var u='/cdn-cgi/challenge-platform/scripts/jsd/main.js?ray=abc';
        document.head.appendChild(d);}})();</script>
        <div id="player">content</div>
        </body></html>
    """.trimIndent()

    @Test
    fun `real content page with the injected jsd snippet is not a challenge`() {
        assertFalse(ChallengeMarkers.present(realPage()))
        assertFalse(ChallengeMarkers.looksLikeChallenge(200, realPage(), null))
    }

    @Test
    fun `small interstitial without a real title is still a challenge`() {
        val body = "<html><head></head><body>" +
            "<script src='/cdn-cgi/challenge-platform/scripts/jsd/main.js'></script></body></html>"
        assertTrue(ChallengeMarkers.present(body))
    }

    @Test
    fun `attention required page is a challenge`() {
        val body = "<html><head><title>Attention Required! | Cloudflare</title></head>" +
            "<body>Sorry, you have been blocked</body></html>"
        assertTrue(ChallengeMarkers.present(body))
    }

    @Test
    fun `just a moment page is a challenge`() {
        val body = "<html><head><title>Just a moment...</title></head><body>" +
            "<script>window._cf_chl_opt={}</script></body></html>"
        assertTrue(ChallengeMarkers.present(body))
    }

    @Test
    fun `cf-mitigated header is trusted outright`() {
        assertTrue(ChallengeMarkers.present(realPage(), mitigated = "challenge"))
    }

    @Test
    fun `large body is never a challenge`() {
        val large = realPage() + "<!--" + "x".repeat(ChallengeMarkers.MAX_CHALLENGE_CHARS) + "-->"
        assertFalse(ChallengeMarkers.present(large))
    }
}
