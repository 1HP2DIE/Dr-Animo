package com.animo.app.domain

/**
 * Season and episode markers that live only inside titles: the catalogue has no season column, so
 * `S2 · Ep 5 · Name`, `Season 2`, `2nd Season` and `Season II` are the only places the sequel
 * number exists. Pure JVM so every screen reads them the same way.
 */
object EpisodeSeasons {

    private const val SEPARATORS = "·-–—:|"

    private const val SEASON_TOKEN =
        "(?:season\\s*0*\\d{1,2}|0*\\d{1,2}(?:st|nd|rd|th)\\s+season|season\\s+(?:i{1,3}|iv|v)|s\\d{1,2})(?![\\p{L}\\p{N}])"

    private const val EPISODE_TOKEN = "ep(?:isode)?\\.?\\s*0*\\d{1,4}(?![\\p{L}\\p{N}])"

    private val SEASON_WORD = Regex("""\bseason\s*0*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
    private val SEASON_ORDINAL = Regex("""\b0*(\d{1,2})(?:st|nd|rd|th)\s+season\b""", RegexOption.IGNORE_CASE)
    private val SEASON_ROMAN = Regex("""\bseason\s+(i{1,3}|iv|v)\b""", RegexOption.IGNORE_CASE)
    private val SEASON_LEADING = Regex("""^\s*s(\d{1,2})(?=$|[\s·\-–—:|])""", RegexOption.IGNORE_CASE)

    private val EPISODE_NUMBER = Regex("""\bEp(?:isode)?\.?\s*0*(\d{1,4})\b""", RegexOption.IGNORE_CASE)
    private val PREFIX_TOKEN = Regex("""^(?:$SEASON_TOKEN|$EPISODE_TOKEN)""", RegexOption.IGNORE_CASE)

    private val ROMAN = mapOf("i" to 1, "ii" to 2, "iii" to 3, "iv" to 4, "v" to 5)

    /** `S2 · Ep 5`, `S2 · Ep 5 · Name`, `Season 2`, `2nd Season`, `Season II` in an episode title; `null` when none. */
    fun seasonFromEpisodeTitle(title: String): Int? = seasonOf(title)

    /** `Blue Box Season 2`, `Blue Box 2nd Season`, `Blue Box Season II`; `null` when none. */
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

    /** In-season episode number: `Ep 5` / `Episode 5` from the title, else [fallback]. */
    fun episodeNumber(title: String, fallback: Int): Int =
        EPISODE_NUMBER.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: fallback

    /** Episode name without the `S2 · Ep 5 ·` prefix; blank when the title was only the prefix. */
    fun episodeName(title: String): String {
        var rest = title.trim()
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
        return rest.trim { it.isWhitespace() || it in SEPARATORS }
    }
}
