package com.animo.app.player.vidsync

import com.animo.app.domain.model.AudioTrack
import com.animo.app.domain.model.ServerLanguage
import com.animo.app.domain.model.StreamContainer
import com.animo.app.domain.model.StreamSubtitle
import com.animo.app.domain.repo.wantsDub
import com.animo.app.player.fallback.FallbackLanguages
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Pure wire format of the VidSync R2 manifest (`schema: vidsync-r2-v5`), live-verified 2026-12-16.
 *
 * ```
 * GET https://r2.vidsync.pro/v5/anime/{anilist}/{season}_{episode}.json   → manifest
 * ```
 * A manifest carries `sources[]` — one entry per provider/audio/quality (`MovieBox`, `NetMirror`,
 * `Castle`, `KissKH`…) whose `url`/`directUrl`/`fallbackProxyUrl` points at a VidSync shard worker
 * that proxies the media. Anime rows in the catalogue publish their AniList id, which is the
 * manifest key.
 *
 * No HTTP and no Android here. Hosts come from [VidsyncSource]'s vault slots.
 */
object VidsyncProtocol {

    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private val HEIGHT = Regex("""(\d{3,4})p?""", RegexOption.IGNORE_CASE)

    data class Subtitle(
        val url: String,
        val label: String,
        val language: String?,
        val format: String,
    )

    data class Source(
        val id: String,
        val providerId: String,
        val providerName: String,
        val url: String,
        val directUrl: String,
        val fallbackProxyUrl: String,
        val audio: String,
        val audioLabel: String,
        val quality: String,
        val type: String,
        val rank: Int,
        val healthy: Boolean?,
        val subtitles: List<Subtitle>,
    )

    data class Manifest(
        val title: String,
        val sources: List<Source>,
        val subtitles: List<Subtitle>,
    )

    /** One chosen playable source. */
    data class Pick(
        val url: String,
        val container: StreamContainer,
        val providerName: String,
        val subtitles: List<StreamSubtitle>,
        val audio: AudioTrack,
    )

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        return (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun JsonObject.int(key: String): Int? = str(key)?.toIntOrNull()

    private fun JsonObject.bool(key: String): Boolean? = when (str(key)?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun parseSubtitles(array: JsonArray?): List<Subtitle> =
        array?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = obj.str("url") ?: return@mapNotNull null
            val code = obj.str("language") ?: obj.str("lang")
            Subtitle(
                url = url,
                label = obj.str("label") ?: FallbackLanguages.label(code, null),
                language = code,
                format = obj.str("format") ?: "vtt",
            )
        }.orEmpty()

    fun parseManifest(body: String): Manifest? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val sources = root.arr("sources")?.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val provider = obj.obj("provider")
            val audio = obj.str("audioLanguage") ?: obj.str("audio") ?: ""
            Source(
                id = obj.str("id") ?: "",
                providerId = provider?.str("id") ?: obj.str("providerId") ?: "",
                providerName = provider?.str("name") ?: "",
                url = obj.str("url") ?: "",
                directUrl = obj.str("directUrl") ?: "",
                fallbackProxyUrl = obj.str("fallbackProxyUrl") ?: "",
                audio = audio,
                audioLabel = obj.str("audioLabel") ?: FallbackLanguages.label(audio, null),
                quality = obj.str("quality") ?: "",
                type = obj.str("type") ?: "",
                rank = obj.int("rank") ?: 0,
                healthy = obj.bool("isHealthy"),
                subtitles = parseSubtitles(obj.arr("subtitles")),
            )
        }.orEmpty()
        val manifestSubtitles = parseSubtitles(root.arr("subtitles"))
        if (sources.isEmpty() && manifestSubtitles.isEmpty()) return null
        return Manifest(
            title = root.str("title") ?: "",
            sources = sources,
            subtitles = manifestSubtitles,
        )
    }

    /** Selectable languages, from the audio each source actually publishes (deduped, ordered). */
    fun languages(manifest: Manifest): List<ServerLanguage> =
        manifest.sources.mapNotNull { source ->
            val raw = source.audio.trim()
            if (raw.isEmpty()) return@mapNotNull null
            val id = raw.lowercase(Locale.ROOT)
            val name = source.audioLabel.takeIf { it.isNotBlank() }
            FallbackLanguages.serverLanguage(id = id, rawCode = raw, name = name)
        }.distinctBy { it.id }

    /**
     * Picks the best playable source for [languageId]/[audio].
     *
     * A dead `vidsync.pro` media URL is skipped (the SPA origin was retired; manifests written
     * before the shard migration still carry it); a relative `fallbackProxyUrl` is prefixed with
     * the first shard host from the vault. Among matching sources the highest quality wins, with
     * `rank` as the tie-breaker.
     */
    fun pick(
        manifest: Manifest,
        languageId: String?,
        audio: AudioTrack,
        shards: List<String>,
    ): Pick? {
        if (manifest.sources.isEmpty()) return null
        val wanted = chooseAudio(manifest, languageId, audio) ?: return null
        val candidates = manifest.sources.filter { source ->
            audioMatches(source, wanted)
        }.mapNotNull { source ->
            val url = playableUrl(source, shards) ?: return@mapNotNull null
            if (source.healthy == false) return@mapNotNull null
            Triple(source, url, heightOf(source.quality))
        }
        val chosen = candidates.maxWithOrNull(
            compareBy<Triple<Source, String, Int>> { it.third }
                .thenBy { it.first.rank }
                .thenBy { if (it.first.providerId == "moviebox") 1 else 0 },
        ) ?: return null
        val (source, url, _) = chosen
        val rawSubtitles = source.subtitles.ifEmpty { manifest.subtitles }
        val subtitles = rawSubtitles.mapNotNull { subtitle ->
            val subUrl = usableUrl(subtitle.url, shards) ?: return@mapNotNull null
            val code = FallbackLanguages.normalize(subtitle.language)
            StreamSubtitle(
                url = subUrl,
                label = subtitle.label,
                language = code ?: subtitle.language?.lowercase(Locale.ROOT),
                isDefault = false,
                forced = false,
            )
        }.distinctBy { it.url }
        val code = FallbackLanguages.normalize(wanted) ?: wanted
        return Pick(
            url = url,
            container = if (source.type.contains("mp4", ignoreCase = true) ||
                url.contains(".mp4", ignoreCase = true)
            ) {
                StreamContainer.PROGRESSIVE
            } else {
                StreamContainer.HLS
            },
            providerName = source.providerName.ifBlank { source.providerId },
            subtitles = subtitles,
            audio = FallbackLanguages.audioFor(code),
        )
    }

    private fun chooseAudio(manifest: Manifest, languageId: String?, audio: AudioTrack): String? {
        val available = manifest.sources.map { it.audio }.filter { it.isNotBlank() }.distinct()
        if (available.isEmpty()) return null
        val raw = languageId?.trim()?.takeIf { it.isNotEmpty() }
        if (raw != null) {
            available.firstOrNull { it.equals(raw, ignoreCase = true) }?.let { return it }
            val normalized = FallbackLanguages.normalize(raw)
            if (normalized != null) {
                available.firstOrNull { FallbackLanguages.normalize(it) == normalized }?.let { return it }
            }
        }
        val dub = wantsDub(raw, audio)
        val preferred = when (dub) {
            false -> listOf("ja", "jpn")
            true -> listOf("en", "eng")
            null -> emptyList()
        }
        val preferredMatch = preferred.firstNotNullOfOrNull { tag ->
            available.firstOrNull { it.equals(tag, ignoreCase = true) }
        }
        if (preferredMatch != null) return preferredMatch
        // An explicit non-generic language that the manifest does not carry is a miss, not a
        // silent switch to another audio.
        if (raw != null && dub == null) return null
        return available.first()
    }

    private fun audioMatches(source: Source, wanted: String): Boolean {
        if (source.audio.equals(wanted, ignoreCase = true)) return true
        val a = FallbackLanguages.normalize(source.audio)
        val b = FallbackLanguages.normalize(wanted)
        return a != null && a == b
    }

    private fun playableUrl(source: Source, shards: List<String>): String? {
        // The shard proxy is the freshest URL (the manifest's raw CDN/signed `url` ages out), so
        // prefer it and keep the direct URL as the last resort.
        for (candidate in listOf(source.directUrl, source.fallbackProxyUrl, source.url)) {
            usableUrl(candidate, shards)?.let { return it }
        }
        return null
    }

    private fun usableUrl(raw: String, shards: List<String>): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true)) {
            val host = value.substringAfter("://").substringBefore('/')
            if (host.endsWith("vidsync.pro", ignoreCase = true) || host == "vidsync.pro" ||
                host.endsWith(".vidsync.pro", ignoreCase = true) && host != "r2.vidsync.pro"
            ) {
                return null
            }
            return value
        }
        if (value.startsWith("/")) {
            val base = shards.firstOrNull { it.startsWith("http") }?.trimEnd('/') ?: return null
            return base + value
        }
        return null
    }

    private fun heightOf(quality: String): Int =
        HEIGHT.find(quality)?.groupValues?.get(1)?.toIntOrNull()
            ?: if (quality.contains("1080", ignoreCase = true)) 1080 else 0

    /** The `Referer` the shard workers accept; any origin works, the media host ignores it. */
    fun refererOf(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return "https://vidsync.pro/"
        val slash = url.indexOf('/', schemeEnd + 3)
        return if (slash < 0) "$url/" else url.substring(0, slash + 1)
    }
}
