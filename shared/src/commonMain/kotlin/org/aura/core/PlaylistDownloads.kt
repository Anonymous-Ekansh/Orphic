package org.aura.core

data class PlaylistDownloadPlan(
    val candidates: List<Track>,
    val alreadyOffline: Int,
    val unavailable: Int,
) {
    val uniqueTracks: Int get() = candidates.size + alreadyOffline + unavailable
}

/**
 * Plans an offline download without crossing provider permissions.
 *
 * Duplicate track occurrences count once. Local tracks and tracks already saved
 * for offline use count as offline. A stream is a candidate only when its
 * provider is present and grants [Capability.Download] (see [canDownloadOffline]).
 */
fun Playlist.downloadPlan(
    providers: Map<String, MusicProvider>,
    localAvailable: (Track) -> Boolean = { true },
    isOffline: (Track) -> Boolean = { false },
): PlaylistDownloadPlan {
    val candidates = mutableListOf<Track>()
    var alreadyOffline = 0
    var unavailable = 0
    val seen = mutableSetOf<Pair<String, String>>()
    for (track in tracks) {
        if (!seen.add(track.provider to track.id)) continue
        if (track.availability == Availability.Local) {
            if (localAvailable(track)) alreadyOffline++ else unavailable++
            continue
        }
        if (isOffline(track)) {
            alreadyOffline++
            continue
        }
        val provider = providers[track.provider]
        if (provider != null && track.canDownloadOffline(provider)) candidates += track else unavailable++
    }
    return PlaylistDownloadPlan(candidates, alreadyOffline, unavailable)
}
