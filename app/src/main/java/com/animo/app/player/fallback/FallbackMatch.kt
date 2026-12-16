package com.animo.app.player.fallback

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.ServerLanguage

/**
 * Title matching and episode-number heuristics shared by the MovieLink fallback sources.
 *
 * Both Castle and NetMirror are searched by title only (neither accepts a MovieLink page id), and
 * their episode numbering differs from MovieLink's positional numbering. Keeping the rules here
 * means the two sources cannot drift apart in how they decide "this is the right show" or "this is
 * episode 10".
 */
object FallbackMatch {

    private const val MIN_SCORE = 1
    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100

    private val YEAR = Regex("""\b(19\d{2}|20\d{2}|21\d{2})\b""")
    private val NON_ALNUM = Regex("""[^a-z0-9]+""")
    private val APOSTROPHE = Regex("""['’`]""")
    private val SPACES = Regex("""\s+""")

    /** Lowercase, `&` → `and`, punctuation removed, single-spaced. */
    fun normalizeTitle(raw: String): String = NON_ALNUM.replace(
        APOSTROPHE.replace(raw.lowercase().replace("&", " and "), ""),
        " ",
    ).trim().replace(SPACES, " ")

    private fun tokens(raw: String): List<String> =
        normalizeTitle(raw).split(' ').filter { it.isNotEmpty() }

    /**
     * Title similarity, 0..100, or [Int.MIN_VALUE] when the titles share no meaningful token.
     *
     * Exact normalized match wins outright; a strict prefix ("Stranger Things" vs "Stranger Things
     * 2016" or "Shang-Chi" vs "Shang-Chi and the Legend…") is next; otherwise a majority token
     * overlap is accepted. A single generic word ("the") in common is not enough.
     */
    fun scoreTitle(candidateTitle: String, wantedTitle: String): Int {
        val candidate = normalizeTitle(candidateTitle)
        val wanted = normalizeTitle(wantedTitle)
        if (candidate.isEmpty() || wanted.isEmpty()) return Int.MIN_VALUE
        if (candidate == wanted) return 100
        // A provider row may append decorations ("… (1986)", "… [Hindi]", "… and the Legend of…"),
        // so the candidate being a strict prefix of the wanted title is a real match. The reverse
        // is NOT: a truncated provider row ("The Great" for "The Great Mouse Detective") used to
        // score 60 and play the wrong film. Require the prefix to stop at a word boundary.
        if (candidate.startsWith(wanted) && candidate.getOrNull(wanted.length)?.isLetterOrDigit() == false) {
            return 60
        }

        val candidateTokens = tokens(candidate).toSet()
        val wantedTokens = tokens(wanted).toSet()
        val common = candidateTokens.count { it in wantedTokens }
        if (common == 0) return Int.MIN_VALUE
        val ratio = common.toDouble() / maxOf(candidateTokens.size, wantedTokens.size)
        // Majority overlap only: 2 of 4 tokens ("the great") is a generic coincidence, not a match.
        if (ratio < 0.6) return Int.MIN_VALUE
        return (ratio * 60).toInt().coerceAtLeast(20)
    }

    /**
     * Full match score: title similarity plus year (when both sides publish one) and movieType
     * consistency (when the row's shape is known). Returns [Int.MIN_VALUE] when the title itself
     * does not match.
     */
    fun score(
        candidateTitle: String,
        wantedTitle: String,
        candidateYear: Int?,
        wantedYear: Int?,
        candidateIsSeries: Boolean?,
        wantedIsSeries: Boolean?,
    ): Int {
        val base = scoreTitle(candidateTitle, wantedTitle)
        if (base == Int.MIN_VALUE) return Int.MIN_VALUE
        var total = base
        if (candidateYear != null && wantedYear != null) {
            val delta = kotlin.math.abs(candidateYear - wantedYear)
            total += if (delta <= 1) 30 else -25
        }
        if (candidateIsSeries != null && wantedIsSeries != null) {
            total += if (candidateIsSeries == wantedIsSeries) 15 else -15
        }
        return total
    }

    fun isAcceptable(score: Int): Boolean = score >= MIN_SCORE

    /** First plausible four-digit year in a string field, e.g. `"2016-07-15"` → `2016`. */
    fun yearIn(raw: String?): Int? =
        raw?.let { YEAR.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?.takeIf { it in MIN_YEAR..MAX_YEAR }

    /**
     * `true` for a provider-internal TV/series type, `false` for a movie type, `null` when the
     * provider did not say.
     */
    fun isSeriesType(raw: String?): Boolean? {
        val value = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.contains("movie") || value == "film") return false
        if (value.contains("tv") || value.contains("series") || value.contains("drama") ||
            value.contains("anime") || value.contains("show")
        ) {
            return true
        }
        return null
    }

    private val COMBINED_SEASON_EPISODE =
        Regex("""\bS(\d{1,2})\s*E(\d{1,4})\b""", RegexOption.IGNORE_CASE)
    private val SEASON = listOf(
        Regex("""\bS(\d{1,2})\b""", RegexOption.IGNORE_CASE),
        Regex("""\bSeason\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE),
    )
    private val EPISODE = listOf(
        Regex("""\b(?:Episode|Ep|E)\s*\.?\s*(\d{1,4})\b""", RegexOption.IGNORE_CASE),
        Regex("""^\s*(\d{1,4})\s*$"""),
    )

    /** `"S2 · Ep 1"` / `"Season 2 · Episode 1"` → `2`; `null` when the title carries no season. */
    fun seasonFromTitle(title: String?): Int? {
        val text = title?.takeIf { it.isNotBlank() } ?: return null
        COMBINED_SEASON_EPISODE.find(text)?.groupValues?.get(1)?.toIntOrNull()?.let { return it.takeIf { n -> n > 0 } }
        return SEASON.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        }
    }

    /** `"S2 · Ep 1"` / `"Episode 3"` → the episode number; `null` when the title has none. */
    fun episodeFromTitle(title: String?): Int? {
        val text = title?.takeIf { it.isNotBlank() } ?: return null
        COMBINED_SEASON_EPISODE.find(text)?.groupValues?.get(2)?.toIntOrNull()?.let { return it.takeIf { n -> n > 0 } }
        return EPISODE.firstNotNullOfOrNull { pattern ->
            pattern.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
        }
    }
}

/**
 * Language tags and display labels shared by the fallback sources.
 *
 * Provider catalogs name languages inconsistently — Castle sends `"Tamil"`/`"ta"`/`"1033"`, NetMirror
 * sends three-letter tags (`hin`, `tam`) with an optional display name. Everything is normalised to
 * the same ISO-639-1 codes the rest of the app uses (`AudioLanguageChain`), while the server-specific
 * id stays on [ServerLanguage.id] so a selection can be sent back verbatim.
 */
object FallbackLanguages {

    private val LANGUAGE_GROUPS: List<Pair<String, List<String>>> = listOf(
        "hi" to listOf("hindi", "hi", "hin"),
        "en" to listOf("english", "en", "eng"),
        "ja" to listOf("japanese", "ja", "jpn"),
        "ta" to listOf("tamil", "ta", "tam"),
        "te" to listOf("telugu", "te", "tel"),
        "ml" to listOf("malayalam", "ml", "mal"),
        "kn" to listOf("kannada", "kn", "kan"),
        "bn" to listOf("bangla", "bengali", "bn", "ben"),
        "mr" to listOf("marathi", "mr", "mar"),
        "gu" to listOf("gujarati", "gu", "guj"),
        "pa" to listOf("punjabi", "pa", "pan"),
        "ur" to listOf("urdu", "ur", "urd"),
        "ko" to listOf("korean", "ko", "kor"),
        "fr" to listOf("french", "fr", "fra", "fre"),
        "es" to listOf("spanish", "es", "spa"),
        "de" to listOf("german", "de", "deu", "ger"),
        "ar" to listOf("arabic", "ar", "ara"),
        "ru" to listOf("russian", "ru", "rus"),
        "pt" to listOf("portuguese", "pt", "por"),
        "it" to listOf("italian", "it", "ita"),
        "zh" to listOf("chinese", "zh", "zho", "chi"),
        "tr" to listOf("turkish", "tr", "tur"),
        "id" to listOf("indonesian", "id", "ind"),
        "th" to listOf("thai", "th", "tha"),
        "vi" to listOf("vietnamese", "vi", "vie"),
        "fil" to listOf("filipino", "tagalog", "fil", "tl"),
        "pl" to listOf("polish", "pl", "pol"),
        "nl" to listOf("dutch", "nl", "nld", "dut"),
        "hu" to listOf("hungarian", "hu", "hun"),
        "uk" to listOf("ukrainian", "uk", "ukr"),
        "cs" to listOf("czech", "cs", "ces", "cze"),
        "ro" to listOf("romanian", "ro", "ron", "rum"),
        "el" to listOf("greek", "el", "ell", "gre"),
        "he" to listOf("hebrew", "he", "heb"),
        "fa" to listOf("persian", "fa", "fas", "per"),
        "sw" to listOf("swahili", "sw", "swa"),
    )

    private val aliases: Map<String, String> = buildMap {
        LANGUAGE_GROUPS.forEach { (code, names) -> names.forEach { put(it, code) } }
        put("orig", "original")
        put("original", "original")
    }

    private val labels: Map<String, String> = mapOf(
        "hi" to "Hindi", "en" to "English", "ja" to "Japanese", "ta" to "Tamil",
        "te" to "Telugu", "ml" to "Malayalam", "kn" to "Kannada", "bn" to "Bengali",
        "mr" to "Marathi", "gu" to "Gujarati", "pa" to "Punjabi", "ur" to "Urdu",
        "ko" to "Korean", "fr" to "French", "es" to "Spanish", "de" to "German",
        "ar" to "Arabic", "ru" to "Russian", "pt" to "Portuguese", "it" to "Italian",
        "zh" to "Chinese", "tr" to "Turkish", "id" to "Indonesian", "th" to "Thai",
        "vi" to "Vietnamese", "fil" to "Filipino", "pl" to "Polish", "nl" to "Dutch",
        "hu" to "Hungarian", "uk" to "Ukrainian", "cs" to "Czech", "ro" to "Romanian",
        "el" to "Greek", "he" to "Hebrew", "fa" to "Persian", "sw" to "Swahili",
        "original" to "Original",
    )

    private val CODE = Regex("""[a-z]{2,3}""")

    /** Normalises `"Hin"`, `"hin"`, `"Hindi"`, `"en-US"` → `hi`/`en`; `null` for garbage. */
    fun normalize(raw: String?): String? {
        val value = raw?.trim()?.lowercase()?.replace('_', '-')?.takeIf { it.isNotEmpty() } ?: return null
        aliases[value]?.let { return it }
        val head = value.substringBefore('-')
        aliases[head]?.let { return it }
        return head.takeIf { CODE.matches(it) }
    }

    /** Human label: platform display name when it is a real name, else the ISO label, else the tag. */
    fun label(rawCode: String?, name: String? = null): String {
        val code = normalize(rawCode) ?: normalize(name)
        code?.let { labels[it] }?.let { return it }
        val trimmedName = name?.trim().orEmpty()
        if (trimmedName.isNotEmpty()) return trimmedName
        return (code ?: rawCode?.trim().orEmpty()).uppercase().ifEmpty { "Unknown" }
    }

    /**
     * The app's audio axis for a language: Japanese is treated as the original track (`SUB`), every
     * other named language as a dub — the same rule `StreamRepositoryImpl.alternativeOption` uses.
     * The label on the chip stays the language name, so no inaccurate "DUB" suffix appears.
     */
    fun audioFor(code: String?): AudioTrack =
        if (normalize(code) == "ja") AudioTrack.SUB else AudioTrack.DUB

    /** Builds one selectable language from a provider's track data. */
    fun serverLanguage(id: String, rawCode: String?, name: String?): ServerLanguage? {
        val nonBlankId = id.trim().takeIf { it.isNotEmpty() } ?: return null
        val code = normalize(rawCode) ?: normalize(name)
        return ServerLanguage(
            id = nonBlankId,
            label = label(rawCode, name),
            audio = startTrackAudio(code),
            languageCode = code,
        )
    }

    private fun startTrackAudio(code: String?): AudioTrack =
        if (code == "ja") AudioTrack.SUB else AudioTrack.DUB
}
