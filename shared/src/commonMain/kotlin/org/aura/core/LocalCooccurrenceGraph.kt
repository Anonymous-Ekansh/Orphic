package org.aura.core

import kotlin.math.ln

/**
 * Pure Kotlin offline ItemKNN-style co-occurrence graph built strictly from
 * local playlists and completed listening sessions (`session_id` from PlayTracker).
 * Zero network calls, zero secrets, strictly honors `pauseHistory`.
 */
object LocalCooccurrenceGraph {
    private const val MAX_PLAYLIST_SIZE = 200
    private const val MAX_EDGES_PER_SEED = 12

    /**
     * Computes normalized artist-to-artist edges (`0.0..1.0`) for the requested [seedArtists].
     * Playlist edges are damped by `1 / ln(2 + playlistSize)` so massive imported dumps
     * do not drown curated playlists. Skip events are always ignored.
     */
    fun edgesForArtists(
        seedArtists: List<String>,
        listening: Listening,
        recentEvents: List<PlayRecord>,
        limit: Int = MAX_EDGES_PER_SEED,
    ): List<ArtistEdge> {
        val normalizedSeeds = seedArtists.mapNotNull { raw ->
            val key = RecommendationEngine.primaryArtistKey(raw)
            if (key.isEmpty()) null else key to raw.trim()
        }.distinctBy { it.first }
        if (normalizedSeeds.isEmpty()) return emptyList()

        val seedMap = normalizedSeeds.toMap()
        val pairs = HashMap<Pair<String, String>, Double>()
        val displayNames = HashMap<String, String>()

        fun registerArtist(raw: String): String? {
            val key = RecommendationEngine.primaryArtistKey(raw)
            if (key.isEmpty()) return null
            val clean = raw.trim()
            if (clean.isNotEmpty()) displayNames.putIfAbsent(key, clean)
            return key
        }

        fun bumpPair(a: String, b: String, delta: Double) {
            if (a == b || delta <= 0.0) return
            if (a in seedMap) {
                pairs[a to b] = (pairs[a to b] ?: 0.0) + delta
            }
            if (b in seedMap) {
                pairs[b to a] = (pairs[b to a] ?: 0.0) + delta
            }
        }

        // 1. Co-occurrence across user playlists (explicit curation).
        for (playlist in listening.playlists) {
            val tracks = playlist.tracks
                .filter { !listening.isHidden(it) }
                .take(MAX_PLAYLIST_SIZE)
            if (tracks.size < 2) continue
            val weight = 1.0 / ln(2.0 + tracks.size.toDouble())
            val artists = tracks.mapNotNull { registerArtist(it.artist.name) }.distinct()
            if (artists.size < 2) continue
            for (i in artists.indices) {
                for (j in i + 1 until artists.size) {
                    bumpPair(artists[i], artists[j], weight)
                }
            }
        }

        // 2. Co-occurrence within completed/substantial listening sessions (when history is active).
        if (!listening.pauseHistory) {
            val bySession = recentEvents
                .filter { it.sessionId > 0L && !it.outcome.isSkip && !listening.isHidden(it.track) }
                .groupBy { it.sessionId }
            for ((_, events) in bySession) {
                val artists = events.mapNotNull { registerArtist(it.track.artist.name) }.distinct()
                if (artists.size < 2) continue
                val sessionWeight = 0.85 / ln(2.0 + artists.size.toDouble())
                for (i in artists.indices) {
                    for (j in i + 1 until artists.size) {
                        bumpPair(artists[i], artists[j], sessionWeight)
                    }
                }
            }
        }

        if (pairs.isEmpty()) return emptyList()
        val maxWeight = pairs.values.maxOrNull()?.takeIf { it > 0.0 } ?: return emptyList()

        return pairs.entries
            .sortedByDescending { it.value }
            .mapNotNull { (pair, raw) ->
                val (seedKey, targetKey) = pair
                val targetName = displayNames[targetKey] ?: return@mapNotNull null
                val seedName = seedMap[seedKey] ?: return@mapNotNull null
                ArtistEdge(
                    targetName = targetName,
                    source = RecommendationSource.LocalCooccurrence,
                    weight = (raw / maxWeight).coerceIn(0.0, 1.0),
                    seedArtist = seedName,
                )
            }
            .distinctBy { RecommendationEngine.primaryArtistKey(it.targetName) }
            .take(limit)
    }

    /**
     * Extracts co-occurring artist names most strongly tied to a single [seedTrack],
     * useful as an offline Autoplay fallback for local files.
     */
    fun relatedArtistsForTrack(
        seedTrack: Track,
        listening: Listening,
        recentEvents: List<PlayRecord>,
        limit: Int = 4,
    ): List<String> = edgesForArtists(
        seedArtists = listOf(seedTrack.artist.name),
        listening = listening,
        recentEvents = recentEvents,
        limit = limit,
    ).map { it.targetName }
}
