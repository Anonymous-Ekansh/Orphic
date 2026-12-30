package org.aura.core

import kotlinx.serialization.Serializable

/** Recommendation identity only. Never use a title to resolve playback or edit the library. */
object DiscoveryRotation {
    private val releaseLabel = Regex(
        """(?i)\s*(?:[-–—|]|\(|\[)\s*(?:official\s+)?(?:official|audio|music video|video|lyrics?|lyric video|visuali[sz]er|remastered(?:\s+\d{4})?)\s*[)\]]?\s*$"""
    )
    private val punctuation = Regex("""[^\p{L}\p{M}\p{N}]+""")

    fun recording(track: Track): String {
        val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
            .ifEmpty { RecommendationEngine.normalizeArtistKey(track.artist.name) }
        val title = releaseLabel.replace(track.title.trim(), "").lowercase()
            .replace(punctuation, " ").trim()
        return if (artist.isBlank() || title.isBlank()) RecommendationEngine.trackKey(track)
            else "$artist\u0000$title"
    }

    // Stable, compact local lookup key. This is a ranking hint, never an identifier sent to a provider.
    fun fingerprint(track: Track): String {
        var hash = -3750763034362895579L
        for (ch in recording(track)) hash = (hash xor ch.code.toLong()) * 1099511628211L
        return hash.toString(36)
    }

    const val WINDOW = 28L * TasteEngine.DAY_MS
    const val RADIO_WINDOW = 14L * TasteEngine.DAY_MS
    const val CAPACITY = 1200
}

@Serializable
data class RotationHistory(
    val visible: Map<String, Long> = emptyMap(),
    val radio: Map<String, Long> = emptyMap(),
) {
    fun remember(tracks: List<Track>, nowMs: Long, queued: Boolean = false): RotationHistory {
        val previous = if (queued) radio else visible
        val window = if (queued) DiscoveryRotation.RADIO_WINDOW else DiscoveryRotation.WINDOW
        val next = previous.filterValues { nowMs - it in 0 until window }.toMutableMap()
        for (track in tracks) {
            val key = DiscoveryRotation.fingerprint(track)
            // Ignore recompositions and short visits back to the same shelf.
            if (!queued && nowMs - (next[key] ?: -TasteEngine.HOUR_MS) < TasteEngine.HOUR_MS) continue
            next.remove(key)
            next[key] = nowMs
        }
        while (next.size > DiscoveryRotation.CAPACITY) next.remove(next.keys.first())
        return if (queued) copy(radio = next) else copy(visible = next)
    }

    fun lastQueued(track: Track, nowMs: Long): Long? =
        radio[DiscoveryRotation.fingerprint(track)]?.takeIf { nowMs - it in 0 until DiscoveryRotation.RADIO_WINDOW }

    /** A recent exposure is a temporary cost, never a dislike or a permanent ban. */
    fun penalty(track: Track, nowMs: Long): Double {
        if (visible.isEmpty() && radio.isEmpty()) return 0.0
        val key = DiscoveryRotation.fingerprint(track)
        fun cost(time: Long?, window: Long, initial: Double): Double {
            val age = nowMs - (time ?: return 0.0)
            if (age !in 0 until window) return 0.0
            val remaining = 1.0 - age.toDouble() / window
            return initial * remaining * remaining
        }
        return maxOf(cost(visible[key], DiscoveryRotation.WINDOW, 2.6),
            cost(radio[key], DiscoveryRotation.RADIO_WINDOW, 3.4))
    }
}
