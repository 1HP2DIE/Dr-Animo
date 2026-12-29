package com.animo.app.youtube

/**
 * YouTube's own thumbnail URLs come in several sizes (`hqdefault`, `mqdefault`, `sddefault`…), and a
 * list entry often only mentions the small 480×360 one. The full-size 1280×720 file lives at the
 * same path, named `maxresdefault`; when a video was never uploaded in HD that file answers 404 and
 * the UI falls back to the URL the parser chose.
 */
object YoutubeThumbnails {

    private val VideoThumb = Regex(
        """^https?://i\.ytimg\.com/vi(?:_webp)?/([A-Za-z0-9_-]{11})/.+$""",
    )

    /** The 1280×720 URL for a YouTube video thumbnail, or `null` when [url] is not one to upgrade. */
    fun highRes(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        val match = VideoThumb.matchEntire(trimmed) ?: return null
        val file = trimmed.substringBefore('?').substringAfterLast('/')
        if (file.startsWith("maxresdefault") || file.startsWith("hq720")) return null
        return "https://i.ytimg.com/vi/${match.groupValues[1]}/maxresdefault.jpg"
    }
}
