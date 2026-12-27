package com.animo.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.animo.app.data.remote.Normalize
import com.animo.app.domain.model.ContentKind

/**
 * Catalog row — column names and nullability mirror the DDL in research/DATA_CONTRACT.md §5
 * byte-for-byte so the schema can be diffed against the contract.
 *
 * `isDub` / `isSub` are episode **counts**, absent on 73.7% / 5.7% of rows, hence nullable.
 *
 * [titleNorm] is the one column the API knows nothing about: it is the browse/sort key for the A–Z
 * filter and the title sorts. It is a **defaulted** constructor parameter derived from [title], so
 * every construction site (catalog page, detail refresh, any future mapper) gets the correct value
 * without a call site to remember. Nothing copies an entity with a different title, and the
 * v1→v2 migration backfills it in Kotlin with the same function.
 */
@Entity(
    tableName = "anime",
    indices = [
        Index(value = ["id"], unique = true),
        Index(value = ["slug"], unique = true),
        Index(value = ["updatedAtEpoch"]),
        Index(value = ["year"]),
        Index(value = ["statusNorm"]),
        Index(value = ["type"]),
        Index(value = ["score"]),
        Index(value = ["titleNorm"]),
        Index(value = ["providerId"]),
        Index(value = ["contentKind"]),
        Index(value = ["language"]),
    ],
)
data class AnimeEntity(
    @PrimaryKey val id: Int,
    val title: String,
    val titleNorm: String = Normalize.titleSortKey(title),
    val alternative: String,
    val titles: String,
    val native: String,
    val slug: String,
    val rating: String,
    val ratingNorm: String,
    val poster: String,
    val isDub: Int?,
    val isSub: Int?,
    val description: String,
    val aired: String,
    val season: String,
    val seasonNorm: String,
    val year: Int?,
    val duration: String,
    val status: String,
    val statusNorm: String,
    val score: Double?,
    val malId: String?,
    val episodesDeclared: Int?,
    val episodeCount: Int,
    val aniId: String?,
    val source: String?,
    val sId: Long,
    val backgroundImage: String,
    val genres: String,
    val studios: String,
    val producers: String,
    val type: String,
    val updatedAt: String,
    val updatedAtEpoch: Long,
    val nextAirAt: Long?,
    val nextAirEp: Int?,
    val detailFetchedAt: Long?,
    /**
     * Provider page for rows that do not come from the original API (Hindi dub). Empty means "this
     * row is self-contained". Hindi rows are identified by a negative [id] — see `Anime.isHindi`.
     */
    val originUrl: String = "",

    /**
     * Which catalogue wrote this row — one of [com.animo.app.domain.model.Providers].
     *
     * Until v6 the provider was inferred from the id band, which only works while there are exactly
     * three of them and each owns a fixed range. The provider page needs per-provider counts and
     * per-provider sync state, so the owner is now a column; the band stays as the id allocator and
     * as the fallback for anything written before this column existed.
     */
    @ColumnInfo(defaultValue = "")
    val providerId: String = "",

    /**
     * `ANIME` | `MOVIE` | `SERIES` — see [ContentKind]. Stored as text rather than an ordinal so a
     * future value can be added without renumbering the rows that already exist.
     */
    @ColumnInfo(defaultValue = "ANIME")
    val contentKind: String = ContentKind.ANIME.name,

    /**
     * ISO-639-1 tag of the catalogue this row came from, or null when the provider serves several
     * languages and does not say which one a title is.
     */
    val language: String? = null,

    /**
     * TMDB numeric id when the catalogue already knows it (Cinemeta rows carry `moviedb_id`), so
     * the TMDB-keyed stream providers can resolve directly instead of title-matching. `null` for
     * rows that never had one.
     */
    val tmdbId: Int? = null,

    /** IMDb id (`tt…`) when the catalogue knows it; carried alongside [tmdbId]. */
    val imdbId: String? = null,

    /**
     * Epoch seconds of the title-metadata backfill attempt (genres/language/description enriched
     * from IMDb + Cinemeta). `null` means "not attempted yet" and is the queue predicate; a
     * confirmed miss is stamped as well, so the queue drains without a cursor.
     */
    val metaFetchedAt: Long? = null,

    /**
     * ISO-3166-1 alpha-2 production country code (`"KR"`, `"JP"`, `"IN"`) when known — the origin
     * of the title, independent of [language] (the audio/dub language). Filled by the metadata
     * backfill from the same Cinemeta meta that gives genres; `null` when never stated.
     */
    val country: String? = null,
)
