package org.aura.core

import kotlinx.serialization.Serializable

/** Identifies the signal source behind a recommendation candidate for ranking and provenance. */
@Serializable
enum class RecommendationSource(val label: String, val prior: Double) {
    YouTubeRadio("YouTube radio", 2.2),
    SpotifyRelated("Spotify related", 2.1),
    ListenBrainzSimilar("ListenBrainz graph", 2.0),
    ListenBrainzPersonal("ListenBrainz picks", 2.4),
    LocalCooccurrence("Your playlists & sessions", 1.9),
    SearchFallback("Discovery search", 1.0),
}

/** A directed artist-to-artist similarity edge from one graph source. */
@Serializable
data class ArtistEdge(
    val targetName: String,
    val source: RecommendationSource,
    val weight: Double,
    val seedArtist: String,
)

/** Merged artist similarity edge combining agreement across independent graph sources. */
data class ConsensusEdge(
    val targetKey: String,
    val displayName: String,
    val weight: Double,
    val sourceCount: Int,
    val bestSource: RecommendationSource,
    val seedArtist: String,
)

/** Cached result of a single Spotify artist overview call (both tracks and related artists). */
@Serializable
data class ArtistNeighborhood(
    val artistUri: String,
    val name: String,
    val topTracks: List<Track> = emptyList(),
    val relatedArtists: List<String> = emptyList(),
)

/** A playable candidate track annotated with its graph provenance and edge strength. */
data class GraphCandidate(
    val track: Track,
    val source: RecommendationSource,
    val edgeWeight: Double = 0.0,
    val seedLabel: String? = null,
    val sourceCount: Int = 1,
)

/** Final ranked track paired with provenance metadata ready for "Why this track?" UI surfaces. */
data class RankedRecommendation(
    val track: Track,
    val score: Double,
    val source: RecommendationSource,
    val reason: String,
)
