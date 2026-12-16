package com.animo.app.download

/**
 * Finds the finished download row that should play offline for [episodeId] at [audioName].
 *
 * Rows are keyed by the language key that was downloaded (`episodeId:SUB`, `episodeId:lang-hi`, …),
 * not by the `AudioTrack` name. Looking up only `episodeId:SUB`/`DUB` made a Hindi/Tamil download
 * (`lang-*`, audio DUB) invisible to Detail/Home/Library and after process death, where the pinned id
 * (memory-only) is gone (BD-04). Resolution order: explicit pinned row -> exact audio-name row ->
 * any finished row for the episode, preferring the same audio then the newest.
 */
internal fun selectOfflineEntry(
    episodeId: Long,
    audioName: String,
    pinnedId: String?,
    get: (String) -> DownloadEntry?,
    entriesForEpisode: () -> List<DownloadEntry>,
): DownloadEntry? {
    pinnedId?.let(get)?.takeIf {
        it.episodeId == episodeId && it.isFinished && it.audio == audioName
    }?.let { return it }
    get(DownloadEntry.idOf(episodeId, audioName))?.takeIf { it.isFinished }?.let { return it }
    val finished = entriesForEpisode().filter { it.episodeId == episodeId && it.isFinished }
    return finished.filter { it.audio == audioName }.maxByOrNull { it.createdAtMs }
        ?: finished.maxByOrNull { it.createdAtMs }
}
