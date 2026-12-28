package com.animo.app.download

/**
 * Pure selection rules for downloads.
 *
 * The download sheet probes every server that has the chosen language and offers an automatic
 * "best server" pick. "Best" means the server whose rendition the engine would actually save for
 * the requested height is the highest one, then the one with the highest top rendition, then the
 * faster encode (bitrate), and finally the lower server number — the app's automatic server order.
 */
object DownloadPlanner {

    /** The best answered probe for [targetHeight], or `null` when none has any quality. */
    fun bestProbe(probes: List<Probe>, targetHeight: Int): Probe? =
        probes.filter { it.qualities.isNotEmpty() }
            .maxWithOrNull(
                compareBy<Probe> { pickedHeight(it, targetHeight) }
                    .thenBy { it.qualities.maxOf { quality -> quality.height } }
                    .thenBy { pickedBitrate(it, targetHeight) }
                    .thenBy { -(it.source.server?.number ?: 99) },
            )

    private fun pickedHeight(probe: Probe, target: Int): Int =
        DownloadEngine.pickByHeight(probe.qualities, target) { it.height }?.height ?: 0

    private fun pickedBitrate(probe: Probe, target: Int): Long =
        DownloadEngine.pickByHeight(probe.qualities, target) { it.height }?.bitrateBps ?: 0L
}
