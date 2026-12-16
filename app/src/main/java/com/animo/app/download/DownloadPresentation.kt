package com.animo.app.download

import kotlin.math.roundToLong

/** Broad quality band for a download card; the UI maps this onto a localised label. */
enum class DownloadQualityTier { FULL_HD, HD, SD, LOW, ORIGINAL }

/** One card's purely presentational values, derived from an actual probed rendition. */
data class DownloadQualityCard(
    val title: String,
    val tier: DownloadQualityTier,
    val height: Int,
)

/**
 * Presentation helpers for the download sheet's quality cards and language actions. Pure JVM so the
 * labels and mimetype-free formatting stay unit-testable, while actual options still come from the
 * resolved master playlist ([DownloadEngine.options]).
 */
object DownloadPresentation {

    /** `1080p` for known heights; the source label (e.g. "Original") when it names none. */
    fun title(label: String, height: Int): String =
        if (height > 0) "${height}p" else label.ifBlank { "Original" }

    fun tier(height: Int): DownloadQualityTier = when {
        height >= 1080 -> DownloadQualityTier.FULL_HD
        height >= 720 -> DownloadQualityTier.HD
        height >= 480 -> DownloadQualityTier.SD
        height > 0 -> DownloadQualityTier.LOW
        else -> DownloadQualityTier.ORIGINAL
    }

    fun card(label: String, height: Int): DownloadQualityCard =
        DownloadQualityCard(title = title(label, height), tier = tier(height), height = height)

    /** One-decimal Mbps without a locale comma; `null` when the variant does not report bandwidth. */
    fun bitrateMbps(bitrateBps: Long): String? {
        if (bitrateBps <= 0L) return null
        val tenths = (bitrateBps / 100_000.0).roundToLong()
        return "${tenths / 10}.${tenths % 10}"
    }
}
