package com.animo.app.domain.model

/**
 * The viewer's ordered audio-language preference chain (the "Hindi, then English, then original"
 * idea from VidSync's `dubLang`).
 *
 * Codes are stored as normalised ISO-639-1 tags with [ORIGINAL] as the explicit end of the chain;
 * an empty chain means "unset", which keeps the player's previous default behaviour. The helper is
 * pure JVM so persistence (CSV in DataStore) and track selection can be unit-tested together.
 */
object AudioLanguageChain {

    const val ORIGINAL = "original"
    private const val MAX_ENTRIES = 8
    private val ISO_CODE = Regex("""[a-z]{2,3}""")

    data class Option(val code: String, val label: String)

    /** Order in which Settings offers the languages the app's sources commonly carry. */
    val options: List<Option> = listOf(
        Option("hi", "Hindi"),
        Option("en", "English"),
        Option("ta", "Tamil"),
        Option("te", "Telugu"),
        Option("ml", "Malayalam"),
        Option("kn", "Kannada"),
        Option("ja", "Japanese"),
    )

    private val aliases = mapOf(
        "hi" to "hi", "hin" to "hi", "hindi" to "hi",
        "en" to "en", "eng" to "en", "english" to "en",
        "ja" to "ja", "jpn" to "ja", "japanese" to "ja",
        "ta" to "ta", "tam" to "ta", "tamil" to "ta",
        "te" to "te", "tel" to "te", "telugu" to "te",
        "ml" to "ml", "mal" to "ml", "malayalam" to "ml",
        "kn" to "kn", "kan" to "kn", "kannada" to "kn",
        ORIGINAL to ORIGINAL, "orig" to ORIGINAL,
    )

    /** Lower-case ISO code or [ORIGINAL]; `null` for blank/garbage input. Accepts 3-letter codes. */
    fun normalize(raw: String?): String? {
        val value = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        aliases[value]?.let { return it }
        return value.takeIf { ISO_CODE.matches(it) }
    }

    /** Persisted CSV → ordered, deduplicated codes. Unknown tokens are dropped rather than guessed. */
    fun parse(raw: String?): List<String> =
        raw.orEmpty().split(',').mapNotNull(::normalize).distinct().take(MAX_ENTRIES)

    /** Ordered codes → the CSV written to DataStore. */
    fun format(codes: List<String>): String =
        codes.mapNotNull(::normalize).distinct().take(MAX_ENTRIES).joinToString(",")

    /** Display name for a normalised code; falls back to the code in capitals. */
    fun label(code: String): String {
        val normal = normalize(code) ?: return code.uppercase()
        if (normal == ORIGINAL) return "Original"
        return options.firstOrNull { it.code == normal }?.label ?: normal.uppercase()
    }

    /**
     * First available track matching [preferred] in order, or `null` so the caller keeps the
     * stream's own default (the "original" fallback). [languageOf] may return a 2/3-letter code or
     * `null` when a format does not name its language.
     */
    fun <T> select(
        preferred: List<String>,
        options: List<T>,
        languageOf: (T) -> String?,
    ): T? {
        if (preferred.isEmpty() || options.isEmpty()) return null
        for (raw in preferred) {
            val want = normalize(raw) ?: continue
            if (want == ORIGINAL) return null
            val match = options.firstOrNull { option ->
                val code = normalize(languageOf(option)) ?: return@firstOrNull false
                code == want
            }
            if (match != null) return match
        }
        return null
    }

    /** Convenience overload for plain code lists. */
    fun selectCode(preferred: List<String>, availableCodes: List<String>): String? =
        select(preferred, availableCodes) { it }
}
