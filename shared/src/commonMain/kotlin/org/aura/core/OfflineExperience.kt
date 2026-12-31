package org.aura.core

data class OfflineFileEntry(
    val key: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val isTemp: Boolean = false,
)

data class OfflineBudgetCheck(
    val allowed: Boolean,
    val reason: String? = null,
)

/** Pure storage-budget, cleanup, and Wi-Fi-only rules for offline downloads. */
object OfflineStoragePlanner {
    val budgetOptionsMb: List<Int> = listOf(0, 512, 1_024, 2_048, 4_096, 8_192)

    fun canStartDownload(
        offlineMode: Boolean,
        wifiOnly: Boolean,
        metered: Boolean,
        currentBytes: Long,
        limitMb: Int,
    ): OfflineBudgetCheck = when {
        offlineMode -> OfflineBudgetCheck(false, "Offline mode is on. Turn it off to download new songs.")
        wifiOnly && metered -> OfflineBudgetCheck(false, "Waiting for Wi-Fi. Wi-Fi only downloads are enabled.")
        limitMb > 0 && currentBytes >= limitMb.toLong() * 1024L * 1024L ->
            OfflineBudgetCheck(false, "Offline storage budget (${limitMb} MB) reached.")
        else -> OfflineBudgetCheck(true)
    }

    /**
     * Picks app-owned files to remove to get under [limitMb], always removing stale `.tmp` files first
     * and never removing any key in [protectedKeys] (favourites and saved playlists).
     */
    fun selectEvictable(
        entries: List<OfflineFileEntry>,
        protectedKeys: Set<String>,
        limitMb: Int,
    ): List<OfflineFileEntry> {
        val temps = entries.filter { it.isTemp }
        if (limitMb <= 0) return temps
        val limitBytes = limitMb.toLong() * 1024L * 1024L
        var total = entries.sumOf { it.sizeBytes } - temps.sumOf { it.sizeBytes }
        if (total <= limitBytes) return temps

        val result = ArrayList<OfflineFileEntry>(temps)
        val candidates = entries
            .filter { !it.isTemp && it.key !in protectedKeys }
            .sortedBy { it.lastModifiedMs }
        for (entry in candidates) {
            if (total <= limitBytes) break
            result += entry
            total -= entry.sizeBytes
        }
        return result
    }

    /** Unique eligible tracks whose existing transfer is broken or incomplete. */
    fun repairCandidates(
        playlist: Playlist,
        providers: Map<String, MusicProvider>,
        localReadable: (Track) -> Boolean,
        isCompleted: (Track) -> Boolean,
        isIncomplete: (Track) -> Boolean,
    ): List<Track> = playlist.offlineReadiness(
        providers = providers,
        localReadable = localReadable,
        isCompletedDownload = isCompleted,
        isIncompleteDownload = isIncomplete,
    ).items
        .filter { it.status == OfflineItemStatus.Incomplete || it.status == OfflineItemStatus.Downloadable }
        .map { it.track }
        .distinctBy { it.provider to it.id }
        .filter { track -> providers[track.provider]?.let { track.canDownloadOffline(it) } == true }
}

/** Fast, local-only search across saved library tracks and playlists when offline. */
object OfflineLibrarySearch {
    fun search(query: String, tracks: List<Track>, playlists: List<Playlist>): Page {
        val q = query.trim().lowercase()
        val dedup = tracks.distinctBy { it.provider to it.id }
        val matchedTracks = if (q.isEmpty()) dedup else dedup.filter { t ->
            t.title.lowercase().contains(q) ||
                t.artist.name.lowercase().contains(q) ||
                t.album?.title?.lowercase()?.contains(q) == true
        }
        val matchedCollections = if (q.isEmpty()) emptyList() else playlists
            .filter { it.name.lowercase().contains(q) }
            .map { pl ->
                MusicCollection(
                    id = pl.name,
                    provider = "Device",
                    kind = CollectionKind.Playlist,
                    title = pl.name,
                    subtitle = "${pl.tracks.size} tracks · Offline",
                    url = pl.name,
                )
            }
        return Page(tracks = matchedTracks.take(80), collections = matchedCollections.take(20))
    }
}

/** Builds a downloaded-only Radio queue strictly from readable offline tracks (no network). */
object OfflineRadio {
    fun build(
        seed: Track,
        offlinePool: List<Track>,
        listening: Listening,
        limit: Int = 20,
    ): List<Track> {
        val seedRec = DiscoveryRotation.recording(seed)
        val seedArtist = RecommendationEngine.primaryArtistKey(seed.artist.name)
        val seedTags = TasteTagger.tagsFor(seed)
        return offlinePool.asSequence()
            .filter { !listening.isHidden(it) && DiscoveryRotation.recording(it) != seedRec }
            .distinctBy(DiscoveryRotation::recording)
            .sortedByDescending { cand ->
                var score = 0.0
                if (seedArtist.isNotEmpty() && RecommendationEngine.primaryArtistKey(cand.artist.name) == seedArtist) score += 3.0
                val tags = TasteTagger.tagsFor(cand)
                score += tags.genres.count { it in seedTags.genres } * 1.5
                score += tags.languages.count { it in seedTags.languages } * 0.5
                score
            }
            .take(limit.coerceAtLeast(1))
            .toList()
    }
}

/** Suggestions only. The offline readiness sheet checks the files and asks before any transfer. */
fun Listening.offlineMixSuggestion(): Playlist? {
    if (!predictiveOfflineMixes) return null
    val played = if (pauseHistory) emptyList() else recent
    val preferred = (played + favourites.take(40)).map { RecommendationEngine.primaryArtistKey(it.artist.name) }
        .filter(String::isNotEmpty).toSet()
    val candidates = (favourites.asSequence().take(500) +
        playlists.asSequence().take(40).flatMap { it.tracks.asSequence().take(50) } + played.asSequence())
        .filter { it.hasPlaybackSource() && !isHidden(it) }
        .distinctBy(DiscoveryRotation::recording)
        .groupBy { RecommendationEngine.primaryArtistKey(it.artist.name) }
    val artists = candidates.keys.sortedByDescending { it in preferred }
    val mix = buildList {
        for (round in 0 until 20) {
            for (artist in artists) {
                candidates.getValue(artist).getOrNull(round)?.let { add(it) }
                if (size == 20) return@buildList
            }
            if (artists.none { candidates.getValue(it).size > round + 1 }) break
        }
    }
    return mix.takeIf { it.isNotEmpty() }?.let { Playlist("For the road", it) }
}
