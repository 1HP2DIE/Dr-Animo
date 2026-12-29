package com.animo.app.youtube

/**
 * Pure YouTube search filter model and its InnerTube `params` protobuf encoder.
 *
 * The search request carries one URL-encoded Base64 string in `params` (the same value YouTube's
 * own `sp=` search query uses). The wire layout, verified against the generated protos in
 * YouTube.js / innertube-rs and real `sp=` samples (see `YoutubeSearchParamsTest`):
 *
 * ```
 * SearchFilter {
 *   prioritize = 1 (varint: 0 relevance, 1 rating, 2 upload date, 3 view count)
 *   filters = 2 (message) {
 *     upload_date = 1 (0 any, 1 hour, 2 today, 3 week, 4 month, 5 year)
 *     type        = 2 (1 video, 2 channel, 3 playlist, 4 movie, 9 short)
 *     duration    = 3 (0 any, 4 under 3 min, 5 3-20 min, 2 over 20 min)
 *     features    = optional bool fields: hd = 4, subtitles = 5, creative_commons = 6,
 *                   live = 8, 4k = 14, 360 = 15, hdr = 25, vr180 = 26
 *   }
 * }
 * ```
 *
 * Anchors: videos-only `EgIQAQ==`, channels `EgIQAg==`, playlists `EgIQAw==`, today `EgIIAg==`,
 * videos + this week `EgQIAxAB`, videos + 4K `EgQQAXAB`, videos + HD `EgQQASAB`,
 * sort by upload date + videos `CAISAhAB`.
 *
 * Android `minSdk` is 24, so Base64 is encoded by hand instead of `java.util.Base64` (API 26).
 */

/** Sort order for search results (`SearchFilter.prioritize`). */
enum class YoutubeSearchSort(val protoValue: Int) {
    RELEVANCE(0),
    RATING(1),
    UPLOAD_DATE(2),
    VIEW_COUNT(3),
}

/** Upload-date window (`Filters.upload_date`). */
enum class YoutubeUploadDate(val protoValue: Int) {
    ANY(0),
    LAST_HOUR(1),
    TODAY(2),
    LAST_WEEK(3),
    LAST_MONTH(4),
    LAST_YEAR(5),
}

/** Result kind (`Filters.type`). Shorts (9) is deliberately not offered here. */
enum class YoutubeSearchType(val protoValue: Int) {
    VIDEO(1),
    CHANNEL(2),
    PLAYLIST(3),
    MOVIE(4),
}

/**
 * Duration bucket (`Filters.duration`). YouTube's current buckets are "Under 3 minutes" (4),
 * "3–20 minutes" (5) and "Over 20 minutes" (2) — the values are not 1/2/3.
 */
enum class YoutubeSearchDuration(val protoValue: Int) {
    ANY(0),
    SHORT(4),
    MEDIUM(5),
    LONG(2),
}

/** Optional feature toggles (`Filters.features_*`), each a bool field at [fieldNumber]. */
enum class YoutubeSearchFeature(val fieldNumber: Int) {
    LIVE(8),
    FOUR_K(14),
    HD(4),
    SUBTITLES(5),
    CREATIVE_COMMONS(6),
    THREE_SIXTY(15),
    HDR(25),
    VR180(26),
}

/**
 * Search filters for [YoutubeClient.searchVideos]. The defaults (relevance, videos, any date,
 * any duration, no features) reproduce the videos-only request the client has always sent:
 * `params()` returns `EgIQAQ%3D%3D`, identical to [YoutubeClient.VIDEO_FILTER].
 */
data class YoutubeSearchFilters(
    val sort: YoutubeSearchSort = YoutubeSearchSort.RELEVANCE,
    val uploadDate: YoutubeUploadDate = YoutubeUploadDate.ANY,
    val type: YoutubeSearchType = YoutubeSearchType.VIDEO,
    val duration: YoutubeSearchDuration = YoutubeSearchDuration.ANY,
    val features: Set<YoutubeSearchFeature> = emptySet(),
) {
    /**
     * URL-encoded InnerTube `params` value for this filter set. Always non-null (the result type
     * stays nullable so callers can treat it like the optional `params` field it fills).
     */
    fun params(): String? {
        val filters = ProtoWriter().apply {
            if (uploadDate != YoutubeUploadDate.ANY) varint(1, uploadDate.protoValue)
            varint(2, type.protoValue)
            if (duration != YoutubeSearchDuration.ANY) varint(3, duration.protoValue)
            features.sortedBy { it.fieldNumber }.forEach { bool(it.fieldNumber) }
        }.toByteArray()
        val filter = ProtoWriter().apply {
            if (sort != YoutubeSearchSort.RELEVANCE) varint(1, sort.protoValue)
            message(2, filters)
        }.toByteArray()
        return urlEncode(filter.toBase64())
    }

    /** True when nothing narrows the videos-only default search. */
    val isDefault: Boolean
        get() = sort == YoutubeSearchSort.RELEVANCE &&
            uploadDate == YoutubeUploadDate.ANY &&
            type == YoutubeSearchType.VIDEO &&
            duration == YoutubeSearchDuration.ANY &&
            features.isEmpty()

    /** Number of active filter selections; `0` for the default videos-only search. */
    val filterCount: Int
        get() = (if (sort != YoutubeSearchSort.RELEVANCE) 1 else 0) +
            (if (uploadDate != YoutubeUploadDate.ANY) 1 else 0) +
            (if (type != YoutubeSearchType.VIDEO) 1 else 0) +
            (if (duration != YoutubeSearchDuration.ANY) 1 else 0) +
            features.size
}

/** Minimal protobuf wire-format writer (varints and length-delimited messages only). */
private class ProtoWriter {
    private val out = java.io.ByteArrayOutputStream()

    fun varint(field: Int, value: Int) {
        tag(field, wireType = 0)
        rawVarint(value)
    }

    fun bool(field: Int) = varint(field, 1)

    fun message(field: Int, body: ByteArray) {
        tag(field, wireType = 2)
        rawVarint(body.size)
        out.write(body)
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = rawVarint((field shl 3) or wireType)

    private fun rawVarint(value: Int) {
        var remaining = value
        while (true) {
            if ((remaining and 0x7F.inv()) == 0) {
                out.write(remaining)
                return
            }
            out.write((remaining and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
    }
}

private const val BASE64_ALPHABET =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

/** Standard Base64 with `=` padding. */
private fun ByteArray.toBase64(): String {
    val out = StringBuilder((size + 2) / 3 * 4)
    var index = 0
    while (index + 2 < size) {
        val triple = ((this[index].toInt() and 0xFF) shl 16) or
            ((this[index + 1].toInt() and 0xFF) shl 8) or
            (this[index + 2].toInt() and 0xFF)
        out.append(BASE64_ALPHABET[(triple ushr 18) and 63])
        out.append(BASE64_ALPHABET[(triple ushr 12) and 63])
        out.append(BASE64_ALPHABET[(triple ushr 6) and 63])
        out.append(BASE64_ALPHABET[triple and 63])
        index += 3
    }
    when (size - index) {
        1 -> {
            val triple = (this[index].toInt() and 0xFF) shl 16
            out.append(BASE64_ALPHABET[(triple ushr 18) and 63])
            out.append(BASE64_ALPHABET[(triple ushr 12) and 63])
            out.append("==")
        }
        2 -> {
            val triple = ((this[index].toInt() and 0xFF) shl 16) or
                ((this[index + 1].toInt() and 0xFF) shl 8)
            out.append(BASE64_ALPHABET[(triple ushr 18) and 63])
            out.append(BASE64_ALPHABET[(triple ushr 12) and 63])
            out.append(BASE64_ALPHABET[(triple ushr 6) and 63])
            out.append('=')
        }
    }
    return out.toString()
}

/** Percent-encodes the Base64 characters that are not URL-safe (`+`, `/`, `=`). */
private fun urlEncode(base64: String): String = buildString(base64.length) {
    for (ch in base64) {
        when (ch) {
            '+' -> append("%2B")
            '/' -> append("%2F")
            '=' -> append("%3D")
            else -> append(ch)
        }
    }
}
