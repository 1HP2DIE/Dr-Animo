package com.animo.app.player.anime

import com.animo.app.domain.repo.FallbackStreamSource
import com.animo.app.player.animegg.AnimeEggSource
import com.animo.app.player.anizone.AniZoneSource
import com.animo.app.player.reanime.ReAnimeSource
import com.animo.app.provider.ProviderKey
import com.animo.app.provider.ProviderVault
import okhttp3.OkHttpClient

/**
 * The anime title→stream fallback chain, in priority order:
 *
 * 1. **ReAnime** (P0) — AniList-keyed sub/dub files; can look the AniList id up by title.
 * 2. **AnimEgg** (P0 fallback) — per-quality direct files with explicit sub/dub pages.
 * 3. **AniZone** (P1) — one multi-audio HLS stream per episode, keyed by its own slug.
 *
 * Each source is included only when its endpoint slots are provisioned, so a build without those
 * slots silently shortens the chain instead of failing startup. The list order is the try order in
 * `StreamRepositoryImpl`; the first source that answers wins.
 */
object AnimeFallbackChain {

    fun sources(
        client: OkHttpClient,
        log: (String) -> Unit = {},
        reAnimeBase: String? = ProviderVault.optionalUrl(ProviderKey.MIRROR_API)?.trim()?.takeIf { it.isNotEmpty() },
        reAnimePlayer: String? = ProviderVault.optionalUrl(ProviderKey.MIRROR_PLAYER)?.trim()?.takeIf { it.isNotEmpty() },
        animeEggHost: String? = ProviderVault.optionalUrl(ProviderKey.ARCHIVE_HOST)?.trim()?.takeIf { it.isNotEmpty() },
        aniZoneHost: String? = ProviderVault.optionalUrl(ProviderKey.ANIZONE_HOST)?.trim()?.takeIf { it.isNotEmpty() },
    ): List<FallbackStreamSource> = buildList {
        if (reAnimeBase != null && reAnimePlayer != null) {
            add(ReAnimeSource(client = client, api = { reAnimeBase }, player = { reAnimePlayer }, log = log))
        }
        if (animeEggHost != null) {
            add(AnimeEggSource(client = client, host = { animeEggHost }, log = log))
        }
        if (aniZoneHost != null) {
            add(AniZoneSource(client = client, host = { aniZoneHost }, log = log))
        }
    }
}
