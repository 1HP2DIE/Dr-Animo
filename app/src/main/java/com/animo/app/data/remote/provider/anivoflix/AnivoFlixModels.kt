package com.animo.app.data.remote.provider.anivoflix

/**
 * One document from AnivoFlix's public Firestore `movies` collection.
 *
 * [id] is the Firestore document id (the last segment of the document `name`), the only durable key
 * the catalogue publishes. [link] keeps the provider's own player link verbatim; it is catalogue
 * metadata only — no resolver is wired to it in this build.
 */
data class AnivoFlixTitle(
    val id: String,
    val title: String,
    val type: String = "",
    val year: Int? = null,
    val poster: String = "",
    val backdrop: String = "",
    val description: String = "",
    val genres: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val quality: String = "",
    val videoUrl: String = "",
    val downloadUrl: String = "",
    val telegramUrl: String = "",
) {
    /** The catalogue's own link, when it published one. */
    val link: String get() = videoUrl.ifBlank { downloadUrl }

    /** True when the document names a film rather than an episodic title. */
    val isMovie: Boolean get() = type.trim().equals("movie", ignoreCase = true) ||
        type.trim().equals("film", ignoreCase = true)
}

/**
 * One bounded page of the `movies` collection, read with a Firestore structured query
 * `limit`/`offset` over the document-id order.
 */
data class AnivoFlixPage(
    val offset: Int,
    val titles: List<AnivoFlixTitle>,
    /** True when the page filled the requested limit, so another page may exist. */
    val hasMore: Boolean = false,
)

/**
 * The pure catalogue contract the syncer depends on, so the paging loop is unit-testable without
 * OkHttp or the WebChannel transport.
 */
interface AnivoFlixCatalogue {

    /** False when the Firestore project/key vault slots are missing; a sync must fail fast. */
    val isConfigured: Boolean

    /**
     * One structured-query page of `movies`, ordered by `__name__` ascending.
     *
     * @param offset zero-based document offset
     * @param limit maximum documents in this page
     */
    suspend fun cataloguePage(offset: Int, limit: Int): Result<AnivoFlixPage>

    companion object {
        /** `anime.providerId` and the `sync_cursor.provider` row for this catalogue. */
        const val PROVIDER_ID = "anivoflix"

        /** Public Firestore collection name. */
        const val COLLECTION = "movies"

        /** Documents per structured-query page. */
        const val PAGE_SIZE = 100

        /** Hard pagination ceiling; the measured catalogue is 555 documents. */
        const val MAX_PAGE = 100
    }
}
