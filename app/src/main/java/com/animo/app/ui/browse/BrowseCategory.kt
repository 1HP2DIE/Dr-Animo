package com.animo.app.ui.browse

import androidx.annotation.StringRes
import com.animo.app.R
import com.animo.app.domain.model.ContentKind
import com.animo.app.domain.model.Filters
import com.animo.app.domain.model.Providers

/**
 * The Home shortcut categories: Anime, Dubbed [EN], Hindi [Anime], Movies, Movies [HI] and
 * Categories.
 *
 * Each of the first five maps onto a concrete [Filters] preset that lands on Browse already
 * filtered; [CATEGORIES] opens Browse's filter sheet (the genre/category chooser) instead. The
 * presets are pure data so they can be asserted in JVM tests without Compose.
 */
enum class BrowseCategory(val key: String, @StringRes val labelRes: Int) {

    ANIME("anime", R.string.ui_category_anime),

    /** Anime with an English dub track from the original catalogue (not the Hindi source). */
    DUBBED_EN("dubbed_en", R.string.ui_category_dubbed_en),

    /** Hindi-dubbed anime rows (the Hindi catalogue's anime half). */
    HINDI_ANIME("hindi_anime", R.string.ui_category_hindi_anime),

    /** Every film in the local catalogue (Hindi films and the movies catalogue). */
    MOVIES("movies", R.string.ui_category_movies),

    /** Films tagged Hindi. */
    MOVIES_HI("movies_hi", R.string.ui_category_movies_hi),

    /** Drama series across every drama catalogue (Asian dramas, Hindi dramas, anime dramas). */
    DRAMAS("dramas", R.string.ui_category_dramas),

    /** No preset: tapping this opens Browse's filter sheet so genres/categories can be picked. */
    CATEGORIES("categories", R.string.ui_category_categories);

    /** Filters applied to Browse for this category; `null` when the tile opens the sheet instead. */
    fun presetFilters(): Filters? = when (this) {
        ANIME -> Filters(kinds = setOf(ContentKind.ANIME))
        // The original catalogue's rows carry `language = "ja"`; the Hindi rows carry "hi", so this
        // pair of filters keeps English-dub anime without a second provider chip also labelled
        // "Anime" (the kind chip already says that).
        DUBBED_EN -> Filters(
            kinds = setOf(ContentKind.ANIME),
            hasDub = true,
            languages = setOf("ja"),
        )
        HINDI_ANIME -> Filters(
            kinds = setOf(ContentKind.ANIME),
            providers = setOf(Providers.HINDI),
        )
        MOVIES -> Filters(kinds = setOf(ContentKind.MOVIE))
        MOVIES_HI -> Filters(kinds = setOf(ContentKind.MOVIE), languages = setOf("hi"))
        // Drama series only: the drama catalogues' rows are series (KissKH publishes nothing else),
        // and the genre token travels as a bind argument exactly like a chip selection.
        DRAMAS -> Filters(kinds = setOf(ContentKind.SERIES), genres = setOf("Drama"))
        CATEGORIES -> null
    }

    val opensCategoriesSheet: Boolean get() = this == CATEGORIES

    companion object {
        fun fromKey(key: String?): BrowseCategory? {
            val trimmed = key?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.key == trimmed }
        }
    }
}
