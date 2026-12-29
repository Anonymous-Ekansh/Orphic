package org.aura.core

/**
 * Pure Kotlin state machine coordinating infinite Autoplay / Song Radio queue continuation.
 *
 * Guards against:
 * - Duplicate fetches across 500ms playback ticks
 * - Retrying a failing seed repeatedly
 * - Misfiring when Shuffle or Repeat is enabled
 * - Appending stale radio tracks after the user switches playlists/queues
 */
class AutoplayCoordinator(
    private val batchSize: Int = 5,
    private val triggerRemaining: Int = 1,
) {
    data class Request(
        val seedTrack: Track,
        val expectedTailKey: String,
    )

    private var inFlightKey: String? = null
    private var lastQueueHeadKey: String? = null
    private val attemptedTailKeys = LinkedHashSet<String>()
    private val continuations = HashMap<String, String>()

    /** Returns a [Request] when Autoplay should fetch the next batch, or `null` otherwise. */
    fun maybeRequest(playback: Playback, listening: Listening): Request? {
        if (!listening.autoplayEnabled) return null
        if (playback.repeat != Repeat.Off || playback.shuffle) return null
        val queue = playback.queue
        if (queue.isEmpty()) return null
        val headKey = RecommendationEngine.trackKey(queue.first())
        if (lastQueueHeadKey != null && lastQueueHeadKey != headKey) {
            // Queue switched to a different playlist/radio -> allow previously attempted tail tracks again.
            inFlightKey = null
            attemptedTailKeys.clear()
        }
        lastQueueHeadKey = headKey
        val seed = playback.current ?: return null
        if (seed.availability == Availability.MetadataOnly) return null

        val remaining = queue.lastIndex - playback.index
        if (remaining > triggerRemaining) return null

        val tail = queue.last()
        val tailKey = RecommendationEngine.trackKey(tail)
        if (inFlightKey == tailKey || tailKey in attemptedTailKeys) return null

        inFlightKey = tailKey
        attemptedTailKeys.add(tailKey)
        while (attemptedTailKeys.size > 64) {
            val first = attemptedTailKeys.firstOrNull() ?: break
            attemptedTailKeys.remove(first)
        }
        return Request(seedTrack = seed, expectedTailKey = tailKey)
    }

    /** Optional saved YouTube radio continuation token for [seedTrack]. */
    fun continuationFor(seedTrack: Track): String? = continuations[RecommendationEngine.trackKey(seedTrack)]

    fun saveContinuation(seedTrack: Track, token: String?) {
        val key = RecommendationEngine.trackKey(seedTrack)
        if (token.isNullOrBlank()) continuations.remove(key)
        else {
            continuations[key] = token
            if (continuations.size > 24) {
                continuations.keys.firstOrNull()?.let(continuations::remove)
            }
        }
    }

    /**
     * Validates an async radio result against current queue state and returns up to [batchSize]
     * fresh, playable, non-hidden, non-skipped tracks ready for `engine.append(...)`.
     */
    fun acceptResults(
        request: Request,
        currentPlayback: Playback,
        candidates: List<Track>,
        listening: Listening,
        recentEvents: List<PlayRecord>,
        nowMs: Long,
    ): List<Track> {
        if (inFlightKey == request.expectedTailKey) inFlightKey = null
        if (!listening.autoplayEnabled || currentPlayback.repeat != Repeat.Off || currentPlayback.shuffle) {
            return emptyList()
        }
        val currentTail = currentPlayback.queue.lastOrNull() ?: return emptyList()
        if (RecommendationEngine.trackKey(currentTail) != request.expectedTailKey) {
            // User replaced or modified the queue while radio was fetching -> drop stale results.
            return emptyList()
        }

        val queueKeys = currentPlayback.queue.mapTo(HashSet()) { RecommendationEngine.trackKey(it) }
        val queueTitleArtists = currentPlayback.queue.mapTo(HashSet()) {
            titleArtistKey(it)
        }
        val recentInstantSkips = if (listening.pauseHistory) emptySet() else {
            val cutoff = nowMs - SKIP_EXCLUDE_WINDOW_MS
            recentEvents
                .filter { it.outcome == ListenOutcome.InstantSkip && it.playedAtMs >= cutoff }
                .mapTo(HashSet()) { RecommendationEngine.trackKey(it.track) }
        }

        val out = ArrayList<Track>(batchSize)
        val pickedArtists = HashMap<String, Int>()
        for (candidate in candidates) {
            if (out.size >= batchSize) break
            if (candidate.availability != Availability.Stream) continue
            if (listening.isHidden(candidate)) continue
            val key = RecommendationEngine.trackKey(candidate)
            if (key in queueKeys || key in recentInstantSkips) continue
            val ta = titleArtistKey(candidate)
            if (!queueTitleArtists.add(ta)) continue
            val primary = RecommendationEngine.primaryArtistKey(candidate.artist.name)
            val seenCount = pickedArtists[primary] ?: 0
            if (primary.isNotEmpty() && seenCount >= 2) continue
            out += candidate
            queueKeys += key
            if (primary.isNotEmpty()) pickedArtists[primary] = seenCount + 1
        }
        return out
    }

    fun onRequestFailed(request: Request) {
        if (inFlightKey == request.expectedTailKey) inFlightKey = null
    }

    fun reset() {
        inFlightKey = null
        lastQueueHeadKey = null
        attemptedTailKeys.clear()
        continuations.clear()
    }

    private fun titleArtistKey(track: Track): String =
        "${track.title.lowercase().trim()}|${RecommendationEngine.primaryArtistKey(track.artist.name)}"

    companion object {
        private const val SKIP_EXCLUDE_WINDOW_MS = 24L * 60L * 60L * 1000L
    }
}
