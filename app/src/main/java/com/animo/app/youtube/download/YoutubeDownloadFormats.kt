package com.animo.app.youtube.download

import com.animo.app.youtube.YoutubeFormat
import com.animo.app.youtube.YoutubeStreamInfo

/**
 * One thing that can be saved. [height] `null` = audio only (M4A). A progressive choice has only
 * [video]; an adaptive one has both and is merged; audio only has only [audio].
 */
data class YoutubeDownloadOption(
    val height: Int?,
    val video: YoutubeFormat? = null,
    val audio: YoutubeFormat? = null,
) {
    val needsMerge: Boolean get() = video != null && audio != null

    /** Total size, or `null` unless every track says how long it is. */
    val sizeBytes: Long?
        get() {
            val tracks = listOfNotNull(video, audio)
            if (tracks.any { (it.contentLength ?: 0L) <= 0L }) return null
            return tracks.sumOf { it.contentLength ?: 0L }
        }
}

/** Pure selection, chunking and naming rules of the YouTube downloader. */
object YoutubeDownloadRules {

    const val MAX_HEIGHT = 1080
    const val CHUNK_BYTES = 10L * 1024L * 1024L

    /** File name limit is 255 bytes; this leaves room for the id, quality and extension. */
    private const val MAX_TITLE_BYTES = 150

    /**
     * What [info] can be saved as, highest quality first and audio last. Only streams MediaMuxer can
     * put into an MP4 without re-encoding (H.264 + AAC); empty for live and HLS-only videos.
     */
    fun options(info: YoutubeStreamInfo): List<YoutubeDownloadOption> {
        if (info.isLive) return emptyList()
        val audio = info.audioFormats.filter(::isAacMp4).maxByOrNull { it.bitrate }
        val progressive = info.progressiveFormats.filter(::isProgressiveMp4).groupBy(::qualityOf)
        val adaptive = info.videoOnlyFormats.filter(::isAvcMp4).groupBy(::qualityOf)
        val heights = (progressive.keys + if (audio != null) adaptive.keys else emptySet())
            .filter { it in 1..MAX_HEIGHT }
            .sortedDescending()
        val videos = heights.map { height ->
            val muxed = progressive[height]?.maxByOrNull { it.bitrate }
            if (muxed != null) {
                YoutubeDownloadOption(height, video = muxed)
            } else {
                YoutubeDownloadOption(height, video = adaptive.getValue(height).maxByOrNull { it.bitrate }, audio = audio)
            }
        }
        return if (audio != null) videos + YoutubeDownloadOption(null, audio = audio) else videos
    }

    /** The `720` in `720p60`; a vertical video is named after its short side. */
    fun qualityOf(format: YoutubeFormat): Int =
        format.qualityLabel?.takeWhile { it.isDigit() }?.toIntOrNull()
            ?: listOfNotNull(format.width, format.height).filter { it > 0 }.minOrNull()
            ?: 0

    private fun isAacMp4(format: YoutubeFormat): Boolean =
        format.mimeType.startsWith("audio/mp4") &&
            ("codecs" !in format.mimeType || "mp4a" in format.mimeType)

    private fun isAvcMp4(format: YoutubeFormat): Boolean =
        format.mimeType.startsWith("video/mp4") && "avc1" in format.mimeType

    private fun isProgressiveMp4(format: YoutubeFormat): Boolean =
        format.mimeType.startsWith("video/mp4") &&
            ("codecs" !in format.mimeType || "avc1" in format.mimeType)

    /** The next `Range` to ask for, or `null` when [have] already covers [total]. */
    fun nextRange(have: Long, total: Long?, chunk: Long = CHUNK_BYTES): LongRange? {
        if (total != null && have >= total) return null
        val end = have + chunk - 1
        return have..(if (total != null) minOf(end, total - 1) else end)
    }

    /** `bytes 0-99/1234` → 1234; `null` for `*` or anything unreadable. */
    fun contentRangeTotal(header: String?): Long? =
        header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0L }

    fun entryId(videoId: String, height: Int?): String = "$videoId:${height ?: "audio"}"

    /** `Title [videoId] 720p.mp4` / `Title [videoId].m4a`: unique per list row. */
    fun fileName(title: String, videoId: String, height: Int?): String {
        val clean = title
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001f\u007f]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimStart('.')
        val name = truncateUtf8(clean, MAX_TITLE_BYTES).trim().ifEmpty { "YouTube" }
        val suffix = if (height == null) ".m4a" else " ${height}p.mp4"
        return "$name [$videoId]$suffix"
    }

    private fun truncateUtf8(text: String, maxBytes: Int): String {
        var bytes = 0
        var index = 0
        while (index < text.length) {
            val count = Character.charCount(text.codePointAt(index))
            bytes += text.substring(index, index + count).toByteArray(Charsets.UTF_8).size
            if (bytes > maxBytes) break
            index += count
        }
        return text.substring(0, index)
    }
}
