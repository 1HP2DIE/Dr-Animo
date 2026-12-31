package com.animo.app.download

/** A series + season a download row belongs to. */
data class DownloadSeason(val series: String, val season: Int)

/** One section of the Downloads list: every entry of one series in one season. */
data class DownloadGroup(val series: String, val season: Int, val entries: List<DownloadEntry>)

/**
 * Season-wise grouping for the Downloads list. A row stores no season of its own: the catalogue
 * carries the sequel number only inside the titles ("Blue Box Season 2", "S2 · Ep 5 · Name"), so
 * the season is read back out of the stored `animeTitle` / `episodeTitle`, defaulting to 1. Pure
 * JVM so the parsing and the section order stay unit-testable.
 */
object DownloadGrouping {

    private const val SEPARATORS = "·-–—:|"

    private const val SEASON_TOKEN =
        "(?:season\\s*0*\\d{1,2}|0*\\d{1,2}(?:st|nd|rd|th)\\s+season|season\\s+(?:i{1,3}|iv|v)|s\\d{1,2})(?![\\p{L}\\p{N}])"

    private const val EPISODE_TOKEN = "ep(?:isode)?\\.?\\s*0*\\d{1,4}(?![\\p{L}\\p{N}])"

    private val SEASON_WORD = Regex("""\bseason\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
    private val SEASON_ORDINAL = Regex("""\b0*(\d{1,2})(?:st|nd|rd|th)\s+season\b""", RegexOption.IGNORE_CASE)
    private val SEASON_ROMAN = Regex("""\bseason\s+(i{1,3}|iv|v)\b""", RegexOption.IGNORE_CASE)
    private val SEASON_LEADING = Regex("""^\s*s(\d{1,2})(?=$|[\s·\-–—:|])""", RegexOption.IGNORE_CASE)

    private val SEASON_TRAILING = Regex(
        """(?:\s*\bseason\s*0*\d{1,2}\b|\s*\b0*\d{1,2}(?:st|nd|rd|th)\s+season\b|\s*\bseason\s+(?:i{1,3}|iv|v)\b)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val EPISODE_NUMBER = Regex("""\bEp(?:isode)?\.?\s*0*(\d{1,4})\b""", RegexOption.IGNORE_CASE)
    private val PREFIX_TOKEN = Regex("""^(?:$SEASON_TOKEN|$EPISODE_TOKEN)""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}]+""")

    private val ROMAN = mapOf("i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5)

    /** Season from an episode title: `S2 · Ep 5`, `S2 · Ep 5 · Name`, `Season 2`, `2nd Season`, `Season II`. `null` when none. */
    fun seasonFromEpisodeTitle(title: String): Int? = seasonOf(title)

    /** Season from a catalogue/series title: `Blue Box Season 2`, `Blue Box 2nd Season`, `Blue Box Season II`. `null` when none. */
    fun seasonFromTitle(title: String): Int? = seasonOf(title)

    private fun seasonOf(text: String): Int? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        SEASON_LEADING.find(trimmed)?.let { return it.groupValues[1].toIntOrNull() }
        SEASON_WORD.find(trimmed)?.let { return it.groupValues[1].toIntOrNull() }
        SEASON_ORDINAL.find(trimmed)?.let { return it.groupValues[1].toIntOrNull() }
        SEASON_ROMAN.find(trimmed)?.let { return ROMAN[it.groupValues[1].lowercase()] }
        return null
    }

    /** Episode season: episode title first, then series title, else 1. */
    fun seasonOf(animeTitle: String, episodeTitle: String): Int =
        seasonFromEpisodeTitle(episodeTitle) ?: seasonFromTitle(animeTitle) ?: 1

    /** Series title with a trailing season marker removed: `Blue Box Season 2` -> `Blue Box`. Blank result falls back to the trimmed input. */
    fun seriesTitle(animeTitle: String): String {
        val trimmed = animeTitle.trim()
        if (trimmed.isEmpty()) return trimmed
        val stripped = trimmed.replace(SEASON_TRAILING, "").trimSeparators()
        return stripped.ifBlank { trimmed }
    }

    /** In-season episode number: `Ep 5` / `Episode 5` read from the episode title, else [fallbackNumber]. */
    fun episodeNumber(episodeTitle: String, fallbackNumber: Int): Int =
        EPISODE_NUMBER.find(episodeTitle)?.groupValues?.get(1)?.toIntOrNull() ?: fallbackNumber

    /** Episode name without the `S2 · Ep 5 ·` / `S2 · Ep 5` prefix. Blank when the title was only the prefix. */
    fun episodeName(episodeTitle: String): String {
        var rest = episodeTitle.trim()
        var stripped = false
        while (rest.isNotEmpty()) {
            val token = PREFIX_TOKEN.find(rest) ?: break
            val after = rest.substring(token.range.last + 1).trimStart()
            if (after.isEmpty()) {
                // A trailing token is only the prefix when something before it was already taken:
                // `S2 · Ep 5` is a prefix, a lone `Episode 4` is the name itself.
                if (stripped) rest = ""
                break
            }
            if (after.first() !in SEPARATORS) break
            rest = after.trimStart { it.isWhitespace() || it in SEPARATORS }
            stripped = true
        }
        return rest.trimSeparators()
    }

    /**
     * Groups [entries] by (normalized series title, season). Groups ordered by their newest
     * `createdAtMs` first; inside a group, ascending `episodeNumber` (then `episodeId`, then `id`)
     * so a season reads E1, E2, E3. An empty input returns an empty list.
     */
    fun group(entries: List<DownloadEntry>): List<DownloadGroup> {
        if (entries.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<DownloadSeason, MutableList<DownloadEntry>>()
        for (entry in entries) {
            val key = DownloadSeason(
                series = normalizeSeries(seriesTitle(entry.animeTitle)),
                season = seasonOf(entry.animeTitle, entry.episodeTitle),
            )
            buckets.getOrPut(key) { mutableListOf() } += entry
        }
        return buckets.map { (key, rows) ->
            val newest = rows.maxByOrNull { it.createdAtMs } ?: rows.first()
            val ordered = rows.sortedWith(
                compareBy<DownloadEntry> { episodeNumber(it.episodeTitle, it.episodeNumber) }
                    .thenBy { it.episodeId }
                    .thenBy { it.id },
            )
            DownloadGroup(
                series = seriesTitle(newest.animeTitle),
                season = key.season,
                entries = ordered,
            ) to rows.maxOf { it.createdAtMs }
        }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** `S2 · E5` — the small tag every card shows under its episode name. */
    fun tag(entry: DownloadEntry): String =
        "S${seasonOf(entry.animeTitle, entry.episodeTitle)} · E${episodeNumber(entry.episodeTitle, entry.episodeNumber)}"

    /** Lowercase, `&` -> ` and `, apostrophes dropped, other runs collapsed to single spaces. */
    private fun normalizeSeries(title: String): String =
        title.lowercase()
            .replace("&", " and ")
            .replace("'", "")
            .replace("\u2019", "")
            .replace(NON_ALNUM, " ")
            .trim()

    private fun String.trimSeparators(): String =
        trim { it.isWhitespace() || it in SEPARATORS }
}
