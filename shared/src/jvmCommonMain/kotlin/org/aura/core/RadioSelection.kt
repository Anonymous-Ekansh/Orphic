package org.aura.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Collect enough distinct, usable radio candidates for a batch. A repeated token or
 * a failed continuation must not throw away usable tracks from an earlier page. */
suspend fun selectRadioPage(
    seed: Track,
    queue: List<Track>,
    saved: Listening,
    snapshot: TasteSnapshot,
    recent: Set<String>,
    excluded: Set<String>,
    cached: List<Track>,
    initialToken: String?,
    isCurrent: () -> Boolean,
    load: suspend (String?) -> RadioPage?,
): RadioPage? {
    val ids = queue.mapTo(hashSetOf(), RecommendationEngine::trackKey)
    val recordings = queue.mapTo(hashSetOf(), DiscoveryRotation::recording)
    val session = snapshot.sessionEvents.mapTo(hashSetOf()) { DiscoveryRotation.recording(it.track) }
    val seenTokens = mutableSetOf<String>()
    val fresh = mutableListOf<Track>()
    val fallback = mutableListOf<Track>()
    val artists = mutableMapOf<String, Int>()
    var usable = 0
    fun add(tracks: List<Track>) {
        for (track in tracks) {
            val key = RecommendationEngine.trackKey(track)
            if (key in ids || key in excluded || !track.hasPlaybackSource() ||
                track.availability != Availability.Stream || saved.isHidden(track)) continue
            val recording = DiscoveryRotation.recording(track)
            if (recording in session || snapshot.coolingDown(track) ||
                SimilarQueueBuilder.isSameSongVariant(seed, track) || !recordings.add(recording)) continue
            ids += key
            val prior = snapshot.recentRecordings[recording]
            if (!saved.pauseHistory && (recording in recent || snapshot.rotation.lastQueued(track, snapshot.nowMs) != null ||
                    (prior != null && snapshot.nowMs - prior.playedAtMs < TasteEngine.WEEK_MS))) {
                fallback += track
            } else {
                fresh += track
                val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
                val count = artists[artist] ?: 0
                if (artist.isEmpty() || count < 2) usable++
                artists[artist] = count + 1
            }
        }
    }
    var token = initialToken
    initialToken?.let(seenTokens::add)
    for (index in 0 until 4) {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) return null
        val page = load(token)
        if (!isCurrent()) return null
        add(page?.tracks.orEmpty())
        if (index == 0) add(cached)
        token = page?.continuation?.takeIf { it.isNotBlank() && seenTokens.add(it) }
        if (token == null || usable >= 5 || saved.pauseHistory) break
    }
    return RadioPage(if (usable >= 5) fresh else fresh + fallback, token)
}
