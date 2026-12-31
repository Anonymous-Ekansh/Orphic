package org.aura.core

data class PlaybackSnapshot(
    val track: Track?,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val buffering: Boolean,
    val speed: Float = 1.0f,
    val nowMs: Long,
    val hourOfDay: Int,
    val dayOfWeek: Int,
    val pauseHistory: Boolean = false,
)

sealed interface PlayAction {
    data class MarkHeard(val track: Track) : PlayAction
    data class InsertEvent(val record: PlayRecord) : PlayAction
    data class UpdateEvent(
        val track: Track,
        val playedAtMs: Long,
        val playTimeMs: Long,
        val outcome: ListenOutcome,
        val isReplay: Boolean,
    ) : PlayAction
    data class NotifyNowPlaying(val track: Track) : PlayAction
    data class LastFmListen(val track: Track, val startedSec: Long) : PlayAction
    data class NotifyScrobble(val track: Track, val listenedAtEpochSec: Long) : PlayAction
    data class TrackCompleted(val track: Track) : PlayAction
}

/**
 * Deterministic, pure Kotlin playback engagement tracker.
 *
 * - Accumulates real listening time only across small forward deltas (immune to seek-scrubbing).
 * - Distinguishes pauses from track-switch skips so pausing never records a false skip.
 * - Detects replays (e.g. Repeat-One or restarting after >= 15s of real listening).
 * - Groups consecutive listening into sessions rolling over after 30 minutes of inactivity.
 * - Respects `pauseHistory` strictly by clearing active tracking and emitting nothing.
 */
class PlayTracker(
    private val minSkipSignalMs: Long = MIN_SKIP_SIGNAL_MS,
    private val engagedThresholdMs: Long = ENGAGED_THRESHOLD_MS,
    private val partialThresholdMs: Long = PARTIAL_THRESHOLD_MS,
    private val sessionGapMs: Long = SESSION_GAP_MS,
    private val baseMaxTickDeltaMs: Long = BASE_MAX_TICK_DELTA_MS,
) {
    private class ActivePlay(
        val key: String,
        var track: Track,
        val startedAtMs: Long,
        val hourOfDay: Int,
        val dayOfWeek: Int,
        val sessionId: Long,
        val isReplay: Boolean,
        var durationMs: Long,
        var lastPositionMs: Long,
        var listenedMs: Long = 0L,
        var heardEmitted: Boolean = false,
        var insertedAtMs: Long? = null,
        var lastPersistedOutcome: ListenOutcome? = null,
        var lastPersistedMs: Long = 0L,
        var lastPersistedDurationMs: Long = 0L,
        var lastFmSent: Boolean = false,
        var scrobbleEmitted: Boolean = false,
        var substantialEmitted: Boolean = false,
        var completeEmitted: Boolean = false,
    )

    private var active: ActivePlay? = null
    private var lastActiveAtMs: Long = 0L
    private var currentSessionId: Long = 0L

    fun onSnapshot(snapshot: PlaybackSnapshot): List<PlayAction> {
        if (snapshot.pauseHistory) {
            active = null
            return emptyList()
        }
        val track = snapshot.track
        if (track == null) {
            val actions = ArrayList<PlayAction>(2)
            finalizeActive(actions)
            return actions
        }

        val key = "${track.provider}:${track.id}"
        val actions = ArrayList<PlayAction>(4)
        val current = active

        if (current == null || current.key != key) {
            finalizeActive(actions)
            val session = resolveSession(snapshot.nowMs)
            val normalizedTrack = normalizedTrack(track, snapshot.durationMs)
            active = ActivePlay(
                key = key,
                track = normalizedTrack,
                startedAtMs = snapshot.nowMs,
                hourOfDay = snapshot.hourOfDay,
                dayOfWeek = snapshot.dayOfWeek,
                sessionId = session,
                isReplay = false,
                durationMs = normalizedTrack.durationMs,
                lastPositionMs = snapshot.positionMs.coerceAtLeast(0L),
            )
            if (snapshot.playing && !snapshot.buffering) {
                lastActiveAtMs = snapshot.nowMs
                actions += PlayAction.NotifyNowPlaying(normalizedTrack)
            }
            return actions
        }

        // Keep duration updated once Media3 resolves stream metadata.
        if (snapshot.durationMs > current.durationMs) {
            current.durationMs = snapshot.durationMs
            current.track = current.track.copy(durationMs = snapshot.durationMs)
        }

        if (!snapshot.playing || snapshot.buffering) {
            current.lastPositionMs = snapshot.positionMs.coerceAtLeast(0L)
            return actions
        }

        val pos = snapshot.positionMs.coerceAtLeast(0L)
        val prevPos = current.lastPositionMs
        current.lastPositionMs = pos

        val currentOutcome = classifyOutcome(current.listenedMs, current.durationMs)
        // Detect replay / Repeat-One wrap only after positive listening so rewinding an intro never records EarlySkip.
        if (
            prevPos >= REPLAY_MIN_PREV_POS_MS &&
            current.listenedMs >= REPLAY_MIN_LISTENED_MS &&
            pos < REPLAY_RESTART_POS_MS &&
            currentOutcome.isPositive
        ) {
            finalizeActive(actions)
            val session = resolveSession(snapshot.nowMs)
            val restartedTrack = normalizedTrack(track, maxOf(current.durationMs, snapshot.durationMs))
            active = ActivePlay(
                key = key,
                track = restartedTrack,
                startedAtMs = snapshot.nowMs,
                hourOfDay = snapshot.hourOfDay,
                dayOfWeek = snapshot.dayOfWeek,
                sessionId = session,
                isReplay = true,
                durationMs = restartedTrack.durationMs,
                lastPositionMs = pos,
            )
            lastActiveAtMs = snapshot.nowMs
            actions += PlayAction.NotifyNowPlaying(restartedTrack)
            return actions
        }

        lastActiveAtMs = snapshot.nowMs
        val delta = pos - prevPos
        val maxDelta = (baseMaxTickDeltaMs * snapshot.speed.coerceIn(0.5f, 2.5f)).toLong()
        if (delta in 1L..maxDelta) {
            current.listenedMs += delta
        }

        val listened = current.listenedMs
        val duration = current.durationMs
        val outcome = classifyOutcome(listened, duration)

        // Only emit MarkHeard once the listen classifies as positive so early skips never boost recent artists.
        if (!current.heardEmitted && outcome.isPositive) {
            current.heardEmitted = true
            actions += PlayAction.MarkHeard(current.track)
        }

        if (current.insertedAtMs == null && listened >= engagedThresholdMs) {
            val capped = if (duration > 0L) minOf(duration, listened) else listened
            val insertedAt = snapshot.nowMs
            current.insertedAtMs = insertedAt
            current.lastPersistedOutcome = outcome
            current.lastPersistedMs = capped
            current.lastPersistedDurationMs = duration
            actions += PlayAction.InsertEvent(
                PlayRecord(
                    track = current.track,
                    playedAtMs = insertedAt,
                    playTimeMs = capped,
                    hourOfDay = current.hourOfDay,
                    dayOfWeek = current.dayOfWeek,
                    sessionId = current.sessionId,
                    outcome = outcome,
                    isReplay = current.isReplay,
                )
            )
        }

        if (!current.lastFmSent && duration > 30_000L && listened >= minOf(duration / 2, 240_000L)) {
            current.lastFmSent = true
            actions += PlayAction.LastFmListen(current.track, current.startedAtMs / 1000L)
        }
        if (!current.scrobbleEmitted && listened >= partialThresholdMs) {
            current.scrobbleEmitted = true
            promoteEvent(current, outcome, actions)
            actions += PlayAction.NotifyScrobble(current.track, snapshot.nowMs / 1000L)
        }

        if (!current.substantialEmitted && RecommendationEngine.isSubstantialListen(listened, duration)) {
            current.substantialEmitted = true
            promoteEvent(current, outcome, actions)
            actions += PlayAction.TrackCompleted(current.track)
        }

        if (!current.completeEmitted && outcome == ListenOutcome.Complete) {
            current.completeEmitted = true
            promoteEvent(current, outcome, actions)
        }

        return actions
    }

    private fun finalizeActive(actions: MutableList<PlayAction>) {
        val current = active ?: return
        active = null
        val listened = current.listenedMs
        val capped = if (current.durationMs > 0L) minOf(current.durationMs, listened) else listened
        val outcome = classifyOutcome(listened, current.durationMs)
        val insertedAt = current.insertedAtMs

        if (insertedAt == null) {
            if (listened >= minSkipSignalMs && outcome.isSkip) {
                actions += PlayAction.InsertEvent(
                    PlayRecord(
                        track = current.track,
                        playedAtMs = current.startedAtMs,
                        playTimeMs = capped,
                        hourOfDay = current.hourOfDay,
                        dayOfWeek = current.dayOfWeek,
                        sessionId = current.sessionId,
                        outcome = outcome,
                        isReplay = current.isReplay,
                    )
                )
            }
        } else if (
            // A skip at the exact insertion tick still needs a terminal feedback event.
            outcome.isSkip || outcome != current.lastPersistedOutcome ||
            capped > current.lastPersistedMs ||
            current.durationMs > current.lastPersistedDurationMs
        ) {
            actions += PlayAction.UpdateEvent(
                track = current.track,
                playedAtMs = insertedAt,
                playTimeMs = capped,
                outcome = outcome,
                isReplay = current.isReplay,
            )
        }
    }

    private fun promoteEvent(current: ActivePlay, outcome: ListenOutcome, actions: MutableList<PlayAction>) {
        val insertedAt = current.insertedAtMs ?: return
        val capped = if (current.durationMs > 0L) minOf(current.durationMs, current.listenedMs) else current.listenedMs
        if (
            outcome != current.lastPersistedOutcome ||
            capped > current.lastPersistedMs ||
            current.durationMs > current.lastPersistedDurationMs
        ) {
            current.lastPersistedOutcome = outcome
            current.lastPersistedMs = capped
            current.lastPersistedDurationMs = current.durationMs
            actions += PlayAction.UpdateEvent(
                track = current.track,
                playedAtMs = insertedAt,
                playTimeMs = capped,
                outcome = outcome,
                isReplay = current.isReplay,
            )
        }
    }

    private fun resolveSession(nowMs: Long): Long {
        if (currentSessionId == 0L || (lastActiveAtMs > 0L && nowMs - lastActiveAtMs >= sessionGapMs)) {
            currentSessionId = nowMs
        }
        return currentSessionId
    }

    private fun normalizedTrack(track: Track, fallbackDurationMs: Long): Track =
        if (track.durationMs > 0L || fallbackDurationMs <= 0L) track else track.copy(durationMs = fallbackDurationMs)

    companion object {
        const val MIN_SKIP_SIGNAL_MS = 1_000L
        const val ENGAGED_THRESHOLD_MS = 10_000L
        const val PARTIAL_THRESHOLD_MS = 30_000L
        const val SESSION_GAP_MS = 30L * 60L * 1000L
        const val BASE_MAX_TICK_DELTA_MS = 2_500L
        private const val REPLAY_MIN_PREV_POS_MS = 15_000L
        private const val REPLAY_MIN_LISTENED_MS = 15_000L
        private const val REPLAY_RESTART_POS_MS = 5_000L

        fun classifyOutcome(listenedMs: Long, durationMs: Long): ListenOutcome = when {
            durationMs > 0L && listenedMs > 0L && listenedMs >= (durationMs * 9L) / 10L -> ListenOutcome.Complete
            durationMs > 0L && listenedMs > 0L && RecommendationEngine.isSubstantialListen(listenedMs, durationMs) -> ListenOutcome.Substantial
            listenedMs < ENGAGED_THRESHOLD_MS -> ListenOutcome.InstantSkip
            listenedMs < PARTIAL_THRESHOLD_MS -> ListenOutcome.EarlySkip
            RecommendationEngine.isSubstantialListen(listenedMs, durationMs) -> ListenOutcome.Substantial
            else -> ListenOutcome.Partial
        }
    }
}
