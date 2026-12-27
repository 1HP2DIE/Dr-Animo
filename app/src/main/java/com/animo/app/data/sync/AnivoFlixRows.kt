package com.animo.app.data.sync

import com.animo.app.data.local.dao.SlugStamp
import com.animo.app.data.local.entity.AnimeEntity
import com.animo.app.data.remote.Normalize
import com.animo.app.data.remote.provider.anivoflix.AnivoFlixTitle
import com.animo.app.domain.model.CatalogIds
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers

/**
 * AnivoFlix Firestore document -> `anime` row, kept pure so every mapping rule is testable without
 * Room or the network.
 *
 * The provider publishes a mixed Hindi movie/drama catalogue: a `movies` collection whose documents
 * carry title, type, year, poster/backdrop, genres, languages and the provider's own link. Every
 * absent column stays absent (`""`, `null`, `0`) rather than guessed; `detailFetchedAt` and
 * `episodeCount` belong to the detail pass and are carried forward from [previous].
 */
internal object AnivoFlixRows {

    const val SOURCE = "anivoflix"

    private const val MIN_YEAR = 1900
    private const val MAX_YEAR = 2100

    /**
     * Unique slug across all catalogues: the provider's Firestore document id prefixed with the
     * catalogue name. The document id itself is what [CatalogIds.forAnivoFlix] hashes.
     */
    fun slugOf(title: AnivoFlixTitle): String = "anivoflix-" + title.id.trim()

    fun row(
        title: AnivoFlixTitle,
        previous: SlugStamp?,
        now: Long,
    ): AnimeEntity {
        val documentId = title.id.trim()
        val id = CatalogIds.forAnivoFlix(documentId)
        val cleanTitle = Normalize.cleanText(title.title).ifEmpty { documentId }
        val rawType = title.type.trim()
        val isSeries = !title.isMovie && looksLikeSeries(rawType)
        val type = when {
            title.isMovie -> TYPE_MOVIE
            isSeries -> TYPE_TV
            else -> ""
        }
        val listedEpisodes = if (type == TYPE_MOVIE) 1 else 0
        val episodeCount = maxOf(previous?.episodeCount ?: 0, listedEpisodes)
        val contentKind = ContentKind.infer(Providers.ANIVOFLIX, type, episodeCount)
        val storedType = when {
            type.isNotEmpty() -> Normalize.normalizeType(type) ?: type
            contentKind == ContentKind.SERIES -> TYPE_TV
            else -> TYPE_MOVIE
        }
        val language = languageOf(title)

        return AnimeEntity(
            id = id,
            title = cleanTitle,
            alternative = "",
            titles = "",
            native = "",
            slug = Normalize.slugOrFallback(slugOf(title), id),
            rating = "",
            ratingNorm = "",
            poster = title.poster.trim(),
            isDub = episodeCount.takeIf { it > 0 },
            isSub = null,
            description = title.description,
            aired = "",
            season = "",
            seasonNorm = Normalize.normalizeSeason(""),
            year = title.year?.takeIf { it in MIN_YEAR..MAX_YEAR },
            duration = "",
            status = "",
            statusNorm = "",
            score = null,
            malId = null,
            episodesDeclared = null,
            episodeCount = episodeCount,
            aniId = null,
            source = SOURCE,
            sId = 0L,
            backgroundImage = title.backdrop.trim(),
            genres = Normalize.joinCsv(title.genres),
            studios = "",
            producers = "",
            type = storedType,
            updatedAt = "",
            updatedAtEpoch = now,
            nextAirAt = null,
            nextAirEp = null,
            detailFetchedAt = previous?.detailFetchedAt,
            // The Firestore document id is the durable catalogue key; no provider host is embedded
            // in the row and the provider page is rebuilt from this id if playback is ever wired.
            originUrl = documentId,
            providerId = Providers.ANIVOFLIX,
            contentKind = contentKind.name,
            language = language,
            // The document's `tmdb_countries` names give the origin (ISO-3166) independent of the
            // audio language; unknown names stay null instead of being guessed.
            country = title.countries.asSequence()
                .mapNotNull { TitleMetaMapping.countryCode(it) }
                .firstOrNull(),
        )
    }

    private fun looksLikeSeries(rawType: String): Boolean {
        val lower = rawType.lowercase()
        return lower.contains("series") ||
            lower.contains("tv") ||
            lower.contains("drama") ||
            lower.contains("show") ||
            lower.contains("anime")
    }

    /**
     * ISO-639-1 tag from the document's `languages[]`; falls back to a language named in the title
     * and finally to the provider's declared default (Hindi).
     */
    internal fun languageOf(title: AnivoFlixTitle): String? {
        val mapped = title.languages.mapNotNull(::isoCode)
        if ("hi" in mapped) return "hi"
        if (mapped.isNotEmpty()) return mapped.first()
        return Providers.languageFromTitle(title.title) ?: Providers.ANIVOFLIX_SPEC.defaultLanguage
    }

    private fun isoCode(raw: String): String? {
        val cleaned = raw.trim().lowercase()
        if (cleaned.isEmpty()) return null
        if (cleaned.length == 2 && cleaned.all { it in 'a'..'z' }) return cleaned
        return when (cleaned) {
            "hindi" -> "hi"
            "english" -> "en"
            "tamil" -> "ta"
            "telugu" -> "te"
            "malayalam" -> "ml"
            "kannada" -> "kn"
            "bengali", "bangla" -> "bn"
            "marathi" -> "mr"
            "punjabi", "panjabi" -> "pa"
            "gujarati" -> "gu"
            "urdu" -> "ur"
            "odia", "oriya" -> "or"
            "assamese" -> "as"
            "bhojpuri" -> "bho"
            "japanese" -> "ja"
            "korean" -> "ko"
            "chinese", "mandarin" -> "zh"
            "spanish" -> "es"
            "french" -> "fr"
            "german" -> "de"
            "arabic" -> "ar"
            "russian" -> "ru"
            "turkish" -> "tr"
            else -> null
        }
    }

    private const val TYPE_TV = "TV"
    private const val TYPE_MOVIE = "Movie"
}
