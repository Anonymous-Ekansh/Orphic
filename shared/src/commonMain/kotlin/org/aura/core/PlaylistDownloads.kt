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

enum class OfflineItemStatus(val label: String) {
    Ready("Ready"),
    Downloadable("Download"),
    Incomplete("Incomplete"),
    Missing("Missing"),
    Restricted("Restricted"),
}

data class OfflineReadinessItem(
    val index: Int,
    val track: Track,
    val status: OfflineItemStatus,
    val detail: String,
)

/**
 * Result of checking a saved playlist for offline playback without touching the network.
 * Ordered occurrence counts preserve intentional duplicates; [downloadableUnique] counts
 * unique provider IDs eligible for transfer.
 */
data class PlaylistOfflineReadiness(
    val playlistName: String,
    val items: List<OfflineReadinessItem> = emptyList(),
    val readyTracks: List<Track> = emptyList(),
    val downloadableUnique: List<Track> = emptyList(),
    val incompleteCount: Int = 0,
    val missingCount: Int = 0,
    val restrictedCount: Int = 0,
    val readyDurationMs: Long = 0L,
    val hasUnknownReadyDuration: Boolean = false,
) {
    val readyCount: Int get() = readyTracks.size
    val totalCount: Int get() = items.size
    val isFullyReady: Boolean get() = totalCount > 0 && readyCount == totalCount
}

data class OfflineReadinessState(
    val open: Boolean = false,
    val playlist: Playlist? = null,
    val scanning: Boolean = false,
    val revalidating: Boolean = false,
    val report: PlaylistOfflineReadiness? = null,
)

/**
 * Checks offline readiness for every ordered occurrence in a playlist.
 *
 * Counts only readable local files and completed, readable, authorized downloads for the exact
 * recording. Stream URLs, metadata matches, transient cache fragments, missing URIs, and
 * incomplete transfers never count as ready.
 */
fun Playlist.offlineReadiness(
    providers: Map<String, MusicProvider>,
    localReadable: (Track) -> Boolean,
    isCompletedDownload: (Track) -> Boolean,
    isIncompleteDownload: (Track) -> Boolean = { false },
    onCheck: () -> Unit = {},
): PlaylistOfflineReadiness {
    val items = ArrayList<OfflineReadinessItem>(tracks.size)
    val readyTracks = ArrayList<Track>()
    val downloadableUnique = ArrayList<Track>()
    val seenDownloadKeys = HashSet<Pair<String, String>>()
    var incomplete = 0
    var missing = 0
    var restricted = 0
    var readyDurationMs = 0L
    var unknownDuration = false

    tracks.forEachIndexed { index, track ->
        onCheck()
        val (status, detail) = when {
            track.availability == Availability.MetadataOnly && track.provider != "Spotify" -> {
                restricted++
                OfflineItemStatus.Restricted to "Metadata only — not available offline."
            }
            track.availability == Availability.MetadataOnly &&
                (providers[track.provider]?.let { track.canDownloadOffline(it) } != true) -> {
                restricted++
                OfflineItemStatus.Restricted to "Offline download isn’t allowed for this source."
            }
            track.availability == Availability.Local -> {
                if (localReadable(track)) {
                    readyTracks += track
                    if (track.durationMs > 0L) readyDurationMs += track.durationMs else unknownDuration = true
                    OfflineItemStatus.Ready to "Readable on device."
                } else {
                    missing++
                    OfflineItemStatus.Missing to "File missing or permission lost."
                }
            }
            isCompletedDownload(track) -> {
                readyTracks += track
                if (track.durationMs > 0L) readyDurationMs += track.durationMs else unknownDuration = true
                OfflineItemStatus.Ready to "Completed offline download."
            }
            isIncompleteDownload(track) -> {
                incomplete++
                val provider = providers[track.provider]
                if (provider != null && track.canDownloadOffline(provider) &&
                    seenDownloadKeys.add(track.provider to track.id)
                ) {
                    downloadableUnique += track
                }
                OfflineItemStatus.Incomplete to "Transfer incomplete or failed."
            }
            else -> {
                val provider = providers[track.provider]
                if (provider != null && track.canDownloadOffline(provider)) {
                    seenDownloadKeys.add(track.provider to track.id).also { added ->
                        if (added) downloadableUnique += track
                    }
                    OfflineItemStatus.Downloadable to "Not downloaded yet."
                } else {
                    restricted++
                    OfflineItemStatus.Restricted to "Offline download isn’t allowed for this source."
                }
            }
        }
        items += OfflineReadinessItem(index = index, track = track, status = status, detail = detail)
    }

    return PlaylistOfflineReadiness(
        playlistName = name,
        items = items,
        readyTracks = readyTracks,
        downloadableUnique = downloadableUnique,
        incompleteCount = incomplete,
        missingCount = missing,
        restrictedCount = restricted,
        readyDurationMs = readyDurationMs,
        hasUnknownReadyDuration = unknownDuration,
    )
}
