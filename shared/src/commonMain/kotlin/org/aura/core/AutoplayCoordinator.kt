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
        val queueGeneration: Long,
        val expectedQueueKeys: List<String>,
    ) {
        fun matches(playback: Playback): Boolean =
            queueGeneration == playback.queueGeneration && expectedQueueKeys.size == playback.queue.size &&
                expectedQueueKeys.indices.all { expectedQueueKeys[it] == RecommendationEngine.trackKey(playback.queue[it]) }
    }

    private var inFlight: Request? = null
    private val recentSuggestions = linkedSetOf<String>()
    private var attempted: Request? = null
    private var lastQueue: List<Track>? = null
    private val continuations = HashMap<String, String>()
    private var pinnedQueueKeys: List<String>? = null

    /** Suppresses automatic radio appending for an explicit queue without altering global autoplay. */
    fun pinQueue(tracks: List<Track>) {
        inFlight = null
        attempted = null
        lastQueue = null
        pinnedQueueKeys = tracks.takeIf { it.isNotEmpty() }?.map(RecommendationEngine::trackKey)
    }

    /** AndroidEngine reuses an immutable queue between edits. Never rescan it on position ticks. */
    fun maybeRequest(playback: Playback, listening: Listening): Request? {
        val queue = playback.queue
        val pinned = pinnedQueueKeys
        if (pinned != null && queue.isNotEmpty()) {
            if (lastQueue === queue || (pinned.size == queue.size && pinned.indices.all {
                    pinned[it] == RecommendationEngine.trackKey(queue[it])
                })) {
                lastQueue = queue
                return null
            }
            pinnedQueueKeys = null
        }
        if (!listening.autoplayEnabled || playback.repeat != Repeat.Off || playback.shuffle) return null
        val seed = playback.current ?: return null
        if (queue.lastIndex - playback.index > triggerRemaining || !seed.hasPlaybackSource()) return null

        val previous = attempted
        if (previous != null && previous.queueGeneration == playback.queueGeneration &&
            (lastQueue === queue || previous.matches(playback))) {
            lastQueue = queue
            return null
        }
        val keys = queue.map(RecommendationEngine::trackKey)
        lastQueue = queue
        return Request(seed, keys.last(), playback.queueGeneration, keys).also {
            attempted = it
            inFlight = it
        }
    }

    fun isCurrent(request: Request, playback: Playback): Boolean =
        inFlight === request && request.matches(playback)

    /** Snapshot on the main thread, then filter and rank pages off the main thread. */
    fun recentKeys(): Set<String> = recentSuggestions.toSet()

    fun hasFreshCandidate(tracks: List<Track>, queue: List<Track>, listening: Listening): Boolean {
        val queued = queue.mapTo(hashSetOf(), RecommendationEngine::trackKey)
        return tracks.any { track ->
            val key = RecommendationEngine.trackKey(track)
            track.availability == Availability.Stream && track.hasPlaybackSource() && key !in queued &&
                (listening.pauseHistory || DiscoveryRotation.recording(track) !in recentSuggestions) && !listening.isHidden(track)
        }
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
        rotation: RotationHistory = RotationHistory(),
    ): List<Track> {
        if (!isCurrent(request, currentPlayback)) return emptyList()
        inFlight = null
        if (!listening.autoplayEnabled || currentPlayback.repeat != Repeat.Off || currentPlayback.shuffle) {
            return emptyList()
        }
        val queueKeys = currentPlayback.queue.mapTo(HashSet()) { RecommendationEngine.trackKey(it) }
        val queueTitleArtists = currentPlayback.queue.mapTo(HashSet()) {
            DiscoveryRotation.recording(it)
        }
        val last = if (listening.pauseHistory) emptyMap() else recentEvents
            .filter { it.playedAtMs in (nowMs - SKIP_EXCLUDE_WINDOW_MS)..nowMs }
            .sortedBy { it.playedAtMs }.associateBy { DiscoveryRotation.recording(it.track) }

        val out = ArrayList<Track>(batchSize)
        val pickedArtists = HashMap<String, Int>()
        // Preserve ranking among new suggestions. Reuse the least recent only for a thin pool.
        val age = recentSuggestions.withIndex().associate { it.value to it.index }
        val ordered = if (listening.pauseHistory) candidates else candidates.sortedBy {
            val recording = DiscoveryRotation.recording(it)
            maxOf(last[recording]?.playedAtMs ?: Long.MIN_VALUE, rotation.lastQueued(it, nowMs)
                ?: age[recording]?.let { index -> nowMs - age.size + index } ?: Long.MIN_VALUE)
        }
        for (candidate in ordered) {
            if (out.size >= batchSize) break
            if (candidate.availability != Availability.Stream || !candidate.hasPlaybackSource()) continue
            if (listening.isHidden(candidate)) continue
            val key = RecommendationEngine.trackKey(candidate)
            if (key in queueKeys) continue
            val ta = DiscoveryRotation.recording(candidate)
            if (last[ta]?.outcome?.isSkip == true) continue
            if (!queueTitleArtists.add(ta)) continue
            val primary = RecommendationEngine.primaryArtistKey(candidate.artist.name)
            val seenCount = pickedArtists[primary] ?: 0
            if (primary.isNotEmpty() && seenCount >= 2) continue
            out += candidate
            queueKeys += key
            if (primary.isNotEmpty()) pickedArtists[primary] = seenCount + 1
        }
        if (!listening.pauseHistory) {
            for (track in out) {
                val key = DiscoveryRotation.recording(track)
                recentSuggestions.remove(key)
                recentSuggestions.add(key)
            }
            while (recentSuggestions.size > DiscoveryRotation.CAPACITY) recentSuggestions.remove(recentSuggestions.first())
        }
        return out
    }

    fun onRequestFailed(request: Request) {
        if (inFlight === request) inFlight = null
    }

    fun reset() {
        inFlight = null
        attempted = null
        lastQueue = null
        continuations.clear()
        recentSuggestions.clear()
        pinnedQueueKeys = null
    }

    companion object {
        private const val SKIP_EXCLUDE_WINDOW_MS = 24L * 60L * 60L * 1000L
    }
}
