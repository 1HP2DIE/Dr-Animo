package com.animo.app.data.remote.provider.kisskh

/**
 * The part of [KisskhClient] the catalogue sync and stream repository read, as an interface.
 *
 * The sync runs on the JVM without OkHttp, so narrowing to the four catalogue operations keeps a
 * test fake honest: a syncer can page the listing, search, read a detail record and resolve a
 * poster — nothing else.
 */
interface KisskhCatalogue {

    /** False when no base URL is configured; a sync must fail fast rather than page forever. */
    val isConfigured: Boolean

    /** One listing page. The only request a catalogue walk makes per page. */
    suspend fun cataloguePage(page: Int): Result<KisskhPage>

    /** On-demand search for one query. Default empty keeps fakes that only page the listing small. */
    suspend fun searchCards(q: String): Result<List<KisskhCard>> = Result.success(emptyList())

    /** Full metadata for one drama, including its episode list. */
    suspend fun detail(dramaId: Int): Result<KisskhDetail> =
        Result.failure(IllegalStateException("detail is not supported"))

    /** Absolute poster URL for a card's thumbnail field. */
    fun posterUrl(raw: String): String = raw.trim()

    companion object {
        /** `anime.source` and the `sync_cursor` row key for this catalogue. */
        const val PROVIDER_ID = "kisskh"
    }
}
