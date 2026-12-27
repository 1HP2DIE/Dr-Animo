package com.animo.app.data.sync

import com.animo.app.data.local.canonicalGenre
import com.animo.app.data.local.dao.MetaTargetRow
import com.animo.app.data.remote.Normalize
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Providers
import com.animo.app.player.tmdb.TitleMeta
import com.animo.app.player.tmdb.TitleMetaLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** One catalogue row the metadata backfill may enrich. */
data class MetaTarget(
    val id: Int,
    val title: String,
    val year: Int?,
    /** `true` for a series, `false` for a film, `null` when the row does not say. */
    val isSeries: Boolean?,
    val providerId: String,
    /** The row's stored language; `null`/blank means the catalogue never stated one. */
    val language: String?,
)

/**
 * Fills `genres`, `language` and `description` on drama-catalogue rows (MovieLink, KissKH) that
 * publish none — their listings carry only a title, a year and a poster (KissKH) or release-print
 * stamps in the genre column (MovieLink).
 *
 * The source is the keyless IMDb suggestion → Cinemeta meta bridge (`research/TMDB_FREE.md`):
 * title (+year) → best `tt` id → genres, production country, description, TMDB id. One row costs at
 * most two small JSON requests and the pass is bounded both in rows ([perRun]) and by a short pause
 * between rows, so a run stays inside a worker slot.
 *
 * ## Queue
 * [MetaTargetRow.metaFetchedAt] is `NULL` exactly until a row has been attempted. A resolved row is
 * saved **and** stamped; a target the services do not know is stamped without changes so it leaves
 * the queue instead of being retried forever; a transport failure is neither saved nor stamped, so
 * the next run tries it again. Progress is therefore monotonic without a cursor.
 *
 * ## Resync safety
 * The catalogue walkers upsert whole rows from listings that know no metadata. To keep what this
 * class wrote, those writers carry the enriched columns forward from the stored row
 * (`AnimeEntity.keepingEnrichment`); the backfill itself only ever writes its own six columns.
 */
class TitleMetaBackfill(
    private val rows: suspend (Int) -> List<MetaTarget>,
    private val lookup: suspend (MetaTarget) -> TitleMetaLookup,
    private val save: suspend (MetaTarget, TitleMeta, Long) -> Unit,
    /** Stamps a row as attempted without writing metadata (a confirmed miss). */
    private val mark: suspend (Int, Long) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() / 1000L },
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val log: (String) -> Unit = {},
    private val perRun: Int = DEFAULT_LIMIT,
    private val rowPauseMs: Long = DEFAULT_ROW_PAUSE_MS,
) {

    /** @return how many rows received metadata this run. */
    suspend fun backfill(limit: Int = perRun): Int {
        if (limit <= 0) return 0
        val candidates = try {
            rows(limit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            log("title meta: queue unreadable (${error.javaClass.simpleName})")
            return 0
        }
        if (candidates.isEmpty()) return 0

        var filled = 0
        var missed = 0
        var deferred = 0
        for ((index, target) in candidates.withIndex()) {
            val outcome = try {
                lookup(target)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                TitleMetaLookup.Failed(error.javaClass.simpleName)
            }
            val at = now()
            when (outcome) {
                is TitleMetaLookup.Found -> {
                    try {
                        save(target, outcome.meta, at)
                        filled++
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        log("title meta: save failed for id=${target.id} (${error.javaClass.simpleName})")
                    }
                }
                TitleMetaLookup.NoMatch -> {
                    missed++
                    try {
                        mark(target.id, at)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        log("title meta: mark failed for id=${target.id} (${error.javaClass.simpleName})")
                    }
                }
                is TitleMetaLookup.Failed -> deferred++
            }
            if (index < candidates.lastIndex && rowPauseMs > 0) pause(rowPauseMs)
        }
        log("title meta: $filled/${candidates.size} rows enriched ($missed unknown, $deferred deferred)")
        return filled
    }

    companion object {
        /** One run's ceiling; two small requests per row put a full batch around two minutes. */
        const val DEFAULT_LIMIT = 120

        const val DEFAULT_ROW_PAUSE_MS = 120L

        fun fromDao(
            dao: com.animo.app.data.local.dao.AnimeDao,
            lookup: suspend (MetaTarget) -> TitleMetaLookup,
            log: (String) -> Unit = {},
        ): TitleMetaBackfill = TitleMetaBackfill(
            rows = { limit -> dao.rowsAwaitingMeta(limit).map { it.toTarget() } },
            lookup = lookup,
            save = { target, meta, at ->
                dao.updateMeta(
                    id = target.id,
                    genres = Normalize.joinCsv(TitleMetaMapping.canonicalGenres(meta.genres)),
                    language = TitleMetaMapping.mergedLanguage(
                        current = target.language,
                        providerDefault = Providers.spec(target.providerId)?.defaultLanguage,
                        country = meta.country,
                    ),
                    description = meta.description,
                    year = meta.year,
                    imdbId = meta.imdbId,
                    tmdbId = meta.tmdbId,
                    fetchedAt = at,
                    country = TitleMetaMapping.countryCode(meta.country),
                )
            },
            mark = { id, at -> dao.markMetaFetched(id, at) },
            log = log,
        )
    }
}

/** Row projection → backfill target; an unstated kind maps onto a `null` series flag. */
internal fun MetaTargetRow.toTarget(): MetaTarget {
    val kind = when (contentKind) {
        ContentKind.MOVIE.name -> false
        ContentKind.SERIES.name -> true
        else -> null
    }
    return MetaTarget(
        id = id,
        title = title,
        year = year,
        isSeries = kind,
        providerId = providerId,
        language = language,
    )
}

/**
 * Carries the metadata backfill's columns forward through a catalogue page upsert.
 *
 * A listing knows a title, a year and a poster — never genres, a language of origin or a storyline —
 * and every walker rewrites the whole row from the listing. When the stored row was already
 * enriched (`metaFetchedAt != null`), its genres, language and description win over the listing's
 * blank/noisy values. Without enrichment the row is returned untouched, so fresh rows still get the
 * listing's own defaults.
 */
internal fun com.animo.app.data.local.entity.AnimeEntity.keepingEnrichment(
    previous: com.animo.app.data.local.dao.SlugStamp?,
): com.animo.app.data.local.entity.AnimeEntity {
    val stamp = previous?.metaFetchedAt ?: return this
    return copy(
        genres = previous.genres,
        language = previous.language ?: language,
        description = previous.description.ifEmpty { description },
        metaFetchedAt = stamp,
        country = previous.country ?: country,
    )
}

/** Pure mapping rules of [TitleMetaBackfill], kept separate so they are testable on their own. */
object TitleMetaMapping {

    /** Genre tokens mapped onto the closed vocabulary the filter sheet offers. */
    fun canonicalGenres(genres: List<String>): List<String> =
        genres.asSequence()
            .mapNotNull { canonicalGenre(it) }
            .distinctBy { it.lowercase() }
            .toList()

    /**
     * ISO-639-1 language of origin from a Cinemeta production-country string (`"South Korea"` → ko).
     * Matching is substring-based because the field carries several spellings ("Korea, Republic of",
     * "United States", "Hong Kong SAR China"); `null` when the country has no confident mapping.
     */
    fun languageForCountry(country: String): String? {
        val lower = country.trim().lowercase()
        if (lower.isEmpty()) return null
        return when {
            "korea" in lower -> "ko"
            "japan" in lower -> "ja"
            "china" in lower || "hong kong" in lower || "taiwan" in lower || "macau" in lower -> "zh"
            "thai" in lower -> "th"
            "philippin" in lower -> "tl"
            "indonesia" in lower -> "id"
            "vietnam" in lower -> "vi"
            "malaysia" in lower -> "ms"
            "myanmar" in lower || "burma" in lower -> "my"
            "cambodia" in lower -> "km"
            "mongolia" in lower -> "mn"
            "bangladesh" in lower -> "bn"
            "sri lanka" in lower -> "si"
            "nepal" in lower -> "ne"
            "pakistan" in lower -> "ur"
            "india" in lower -> "hi"
            "turkey" in lower || "türkiye" in lower -> "tr"
            "spain" in lower || "mexico" in lower || "argentina" in lower ||
                "colombia" in lower || "chile" in lower -> "es"
            "brazil" in lower || "portugal" in lower -> "pt"
            "france" in lower || "belgium" in lower -> "fr"
            "germany" in lower || "austria" in lower -> "de"
            "italy" in lower -> "it"
            "ukraine" in lower -> "uk"
            "russia" in lower || "soviet" in lower -> "ru"
            "poland" in lower -> "pl"
            "netherlands" in lower || "dutch" in lower -> "nl"
            "sweden" in lower -> "sv"
            "denmark" in lower -> "da"
            "norway" in lower -> "no"
            "finland" in lower -> "fi"
            "israel" in lower -> "he"
            "iran" in lower -> "fa"
            "arab" in lower || "saudi" in lower || "egypt" in lower || "emirates" in lower -> "ar"
            "united states" in lower || "united kingdom" in lower || "usa" in lower ||
                "uk" == lower || "canada" in lower || "australia" in lower ||
                "new zealand" in lower || "ireland" in lower -> "en"
            else -> null
        }
    }

    /**
     * The audio/catalogue language to store for an enriched row.
     *
     * `language` is the **audio** language, so a value the catalogue already stated always wins —
     * a Hindi-dubbed Korean drama stays `"hi"` (its origin is recorded separately in `country`).
     * Only a row no catalogue ever labelled (KissKH publishes none) takes the production
     * country's language as its original audio language. An empty result stays `null`, never a
     * guess.
     */
    fun mergedLanguage(current: String?, providerDefault: String?, country: String): String? {
        val existing = current?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (existing != null) return existing
        return languageForCountry(country)
    }

    /**
     * ISO-3166-1 alpha-2 country code of a Cinemeta production-country string
     * (`"South Korea"` → `"KR"`, `"United States"` → `"US"`). Substring matching because the field
     * carries several spellings; `null` when the name has no confident mapping.
     */
    fun countryCode(country: String): String? {
        val lower = country.trim().lowercase()
        if (lower.isEmpty()) return null
        return when {
            "korea" in lower -> "KR"
            "japan" in lower -> "JP"
            "taiwan" in lower -> "TW"
            "hong kong" in lower || "hongkong" in lower -> "HK"
            "macau" in lower || "macao" in lower -> "MO"
            "china" in lower -> "CN"
            "thai" in lower -> "TH"
            "philippin" in lower -> "PH"
            "indonesia" in lower -> "ID"
            "vietnam" in lower || "viet nam" in lower -> "VN"
            "malaysia" in lower -> "MY"
            "myanmar" in lower || "burma" in lower -> "MM"
            "cambodia" in lower -> "KH"
            "mongolia" in lower -> "MN"
            "bangladesh" in lower -> "BD"
            "sri lanka" in lower -> "LK"
            "nepal" in lower -> "NP"
            "pakistan" in lower -> "PK"
            "india" in lower -> "IN"
            "turkey" in lower || "türkiye" in lower -> "TR"
            "spain" in lower -> "ES"
            "mexico" in lower -> "MX"
            "argentina" in lower -> "AR"
            "colombia" in lower -> "CO"
            "chile" in lower -> "CL"
            "brazil" in lower -> "BR"
            "portugal" in lower -> "PT"
            "france" in lower -> "FR"
            "belgium" in lower -> "BE"
            "germany" in lower -> "DE"
            "austria" in lower -> "AT"
            "italy" in lower -> "IT"
            "ukraine" in lower -> "UA"
            "russia" in lower || "soviet" in lower -> "RU"
            "poland" in lower -> "PL"
            "netherlands" in lower || "dutch" in lower -> "NL"
            "sweden" in lower -> "SE"
            "denmark" in lower -> "DK"
            "norway" in lower -> "NO"
            "finland" in lower -> "FI"
            "israel" in lower -> "IL"
            "iran" in lower -> "IR"
            "saudi" in lower -> "SA"
            "egypt" in lower -> "EG"
            "emirates" in lower -> "AE"
            "united states" in lower || "usa" in lower -> "US"
            "united kingdom" in lower || "uk" == lower || "great britain" in lower -> "GB"
            "canada" in lower -> "CA"
            "australia" in lower -> "AU"
            "new zealand" in lower -> "NZ"
            "ireland" in lower -> "IE"
            else -> null
        }
    }

}

