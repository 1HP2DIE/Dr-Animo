package com.animo.app.ui.player

import androidx.compose.runtime.Immutable
import com.animo.app.player.PlayerController

/**
 * Everything the player's settings sheet renders, in one immutable snapshot.
 *
 * The sheet is deliberately dumb: it takes this value plus callbacks and knows nothing about Media3.
 * The engine side ([com.animo.app.player.PlayerController]) publishes it.
 */
@Immutable
data class PlayerTuning(
    val qualities: List<QualityRow> = emptyList(),
    val activeQualityId: String = PlayerController.AUTO_QUALITY_ID,
    val audios: List<TrackRow> = emptyList(),
    val selectedAudioId: String = TrackRow.AUTO_ID,
    val texts: List<TrackRow> = emptyList(),
    val selectedTextId: String = TrackRow.OFF_ID,
    val speed: Float = 1f,
    /** True once the engine has published at least one real rendition. */
    val hasQualities: Boolean = false,
    /**
     * True when the qualities are separate files rather than renditions of one adaptive playlist:
     * then "Auto" cannot adapt and simply plays the highest one.
     */
    val autoIsHighest: Boolean = false,
    /** True when the container has more than one audio track worth switching between. */
    val hasAudioTracks: Boolean = false,
    /** Stream servers and the languages each offers for this episode. */
    val servers: List<ServerRow> = emptyList(),
    /** Number of the server the viewer picked; `null` = auto. */
    val activeServer: Int? = null,
    val activeLanguageId: String? = null,
) {
    /**
     * Servers worth putting in the picker: a server with no language for this episode has nothing
     * to play, and an unreachable one would only be a dead row. Kept as a derived property so every
     * pane and chip agrees on the same list.
     */
    val usableServers: List<ServerRow>
        get() = servers.filter { it.isUsable }
}

/** One numbered server in the picker. */
@Immutable
data class ServerRow(
    val number: Int,
    val label: String,
    val reachable: Boolean,
    val languages: List<LanguageRow>,
) {
    val isUsable: Boolean get() = reachable && languages.isNotEmpty()
}

/** One selectable language on a server. */
@Immutable
data class LanguageRow(
    val id: String,
    val label: String,
)

/** One selectable rendition. [id] is the engine's stable key. */
@Immutable
data class QualityRow(
    val id: String,
    val label: String,
    val height: Int,
    val bitrate: Int,
)

/** One selectable audio or subtitle track. */
@Immutable
data class TrackRow(
    val id: String,
    val label: String,
) {
    companion object {
        /** Engine value for "let the player decide" — the default audio track. */
        const val AUTO_ID = "auto"

        /** Engine value for "subtitles off". */
        const val OFF_ID = "off"

        /**
         * A side-loaded subtitle file. It is not a container track, so selecting it means "turn the
         * container's text track off and draw the file instead" — see the player screen's
         * `onSelectText`.
         */
        const val FILE_ID = "file"

        /** Prefix for a subtitle file the stream's source publishes; the suffix is its index. */
        const val STREAM_PREFIX = "stream:"
    }
}

/** Player speed presets, in the order the sheet renders them. */
val PlayerSpeeds: List<Float> = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** Sleep-timer presets in minutes; `0` means "end of episode". */
val PlayerSleepMinutes: List<Int> = listOf(15, 30, 45, 60, 0)

/** Format a speed for a chip: `1x`, `1.25x`, `0.5x`. */
fun formatSpeed(speed: Float): String =
    if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x".replace(".0x", "x")
