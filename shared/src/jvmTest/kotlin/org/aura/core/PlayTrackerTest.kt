package org.aura.core

import kotlin.test.*

class PlayTrackerTest {
    private fun song(id: String, durationMs: Long = 200_000L) =
        Track(id, "YouTube", "Song $id", Artist("Artist $id"), durationMs = durationMs, availability = Availability.Stream)

    private fun snap(
        track: Track?,
        pos: Long,
        now: Long,
        playing: Boolean = true,
        buffering: Boolean = false,
        durationMs: Long = track?.durationMs ?: 0L,
        speed: Float = 1.0f,
        pauseHistory: Boolean = false,
    ) = PlaybackSnapshot(
        track = track,
        positionMs = pos,
        durationMs = durationMs,
        playing = playing,
        buffering = buffering,
        speed = speed,
        nowMs = now,
        hourOfDay = 14,
        dayOfWeek = 3,
        pauseHistory = pauseHistory,
    )

    @Test fun instantSkipRecordsNegativeEventWithoutCallingHeard() {
        val tracker = PlayTracker()
        val a = song("a")
        val b = song("b")

        val start = tracker.onSnapshot(snap(a, pos = 0L, now = 1_000L))
        assertTrue(start.any { it is PlayAction.NotifyNowPlaying && it.track.id == "a" })
        assertTrue(tracker.onSnapshot(snap(a, pos = 1_000L, now = 2_000L)).isEmpty())
        assertTrue(tracker.onSnapshot(snap(a, pos = 2_500L, now = 3_500L)).isEmpty())

        val switched = tracker.onSnapshot(snap(b, pos = 0L, now = 4_000L))
        assertFalse(switched.any { it is PlayAction.MarkHeard }, "2.5s skip must never emit MarkHeard")
        val skip = switched.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals("a", skip.track.id)
        assertEquals(ListenOutcome.InstantSkip, skip.outcome)
        assertEquals(2_500L, skip.playTimeMs)
        assertEquals(1_000L, skip.sessionId)
    }

    @Test fun pausingDoesNotEmitSkipAndResumesAccumulation() {
        val tracker = PlayTracker()
        val a = song("a")

        tracker.onSnapshot(snap(a, pos = 0L, now = 1_000L))
        tracker.onSnapshot(snap(a, pos = 2_000L, now = 3_000L))
        assertTrue(tracker.onSnapshot(snap(a, pos = 4_000L, now = 5_000L, playing = false)).isEmpty())
        assertTrue(tracker.onSnapshot(snap(a, pos = 4_000L, now = 65_000L, playing = true)).isEmpty())

        // Resume accumulating from 4s across small ticks until >= 10s real listening.
        var actions = emptyList<PlayAction>()
        var pos = 4_000L
        var now = 65_000L
        repeat(8) {
            pos += 1_000L
            now += 1_000L
            actions = actions + tracker.onSnapshot(snap(a, pos = pos, now = now))
        }
        assertTrue(actions.any { it is PlayAction.MarkHeard && it.track.id == "a" })
        val inserted = actions.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(ListenOutcome.EarlySkip, inserted.outcome)
    }

    @Test fun seekScrubToEndDoesNotFakeSubstantialListen() {
        val tracker = PlayTracker()
        val a = song("a", durationMs = 200_000L)

        tracker.onSnapshot(snap(a, pos = 0L, now = 1_000L))
        tracker.onSnapshot(snap(a, pos = 1_500L, now = 2_500L))
        // Huge forward scrub jump to 190s must NOT credit 188.5s of real listening.
        val scrubbed = tracker.onSnapshot(snap(a, pos = 190_000L, now = 3_500L))
        assertFalse(scrubbed.any { it is PlayAction.MarkHeard })
        assertFalse(scrubbed.any { it is PlayAction.TrackCompleted })
        assertFalse(scrubbed.any { it is PlayAction.InsertEvent })

        val finished = tracker.onSnapshot(snap(song("b"), pos = 0L, now = 4_500L))
        val event = finished.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(ListenOutcome.InstantSkip, event.outcome)
        assertEquals(1_500L, event.playTimeMs)
    }

    @Test fun fullPlayPromotesEarlySkipToPartialSubstantialCompleteAndDetectsReplay() {
        val tracker = PlayTracker()
        val a = song("a", durationMs = 100_000L)

        val collected = mutableListOf<PlayAction>()
        collected += tracker.onSnapshot(snap(a, pos = 0L, now = 0L))
        for (sec in 1..95) {
            collected += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = sec * 1_000L))
        }

        assertEquals(1, collected.count { it is PlayAction.MarkHeard })
        assertEquals(1, collected.count { it is PlayAction.InsertEvent })
        assertEquals(1, collected.count { it is PlayAction.NotifyScrobble })
        assertEquals(1, collected.count { it is PlayAction.TrackCompleted })

        val outcomes = collected.filterIsInstance<PlayAction.UpdateEvent>().map { it.outcome }
        assertTrue(ListenOutcome.Partial in outcomes)
        assertTrue(ListenOutcome.Substantial in outcomes)
        assertTrue(ListenOutcome.Complete in outcomes)

        // Wrap back to start on the same track -> replay detected.
        val replay = tracker.onSnapshot(snap(a, pos = 0L, now = 96_000L))
        assertTrue(replay.any { it is PlayAction.NotifyNowPlaying })

        val replayActions = mutableListOf<PlayAction>()
        for (sec in 1..12) {
            replayActions += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = 96_000L + sec * 1_000L))
        }
        val replayEvent = replayActions.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertTrue(replayEvent.isReplay)
    }

    @Test fun sessionRollsOverAfterThirtyMinutesAndPauseHistoryEmitsNothing() {
        val tracker = PlayTracker()
        val a = song("a")
        val b = song("b")

        tracker.onSnapshot(snap(a, pos = 0L, now = 10_000L))
        tracker.onSnapshot(snap(a, pos = 2_000L, now = 12_000L))
        val afterGap = tracker.onSnapshot(snap(b, pos = 0L, now = 12_000L + PlayTracker.SESSION_GAP_MS))
        val skippedA = afterGap.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(10_000L, skippedA.sessionId)

        // Build >= 10s on B to observe rolled session ID.
        var bInsert: PlayRecord? = null
        for (sec in 1..11) {
            val actions = tracker.onSnapshot(snap(b, pos = sec * 1_000L, now = 12_000L + PlayTracker.SESSION_GAP_MS + sec * 1_000L))
            actions.filterIsInstance<PlayAction.InsertEvent>().firstOrNull()?.let { bInsert = it.record }
        }
        assertNotNull(bInsert)
        assertTrue(bInsert!!.sessionId > skippedA.sessionId)

        // Paused history emits nothing.
        assertTrue(tracker.onSnapshot(snap(a, pos = 0L, now = 5_000_000L, pauseHistory = true)).isEmpty())
        assertTrue(tracker.onSnapshot(snap(a, pos = 2_000L, now = 5_002_000L, pauseHistory = true)).isEmpty())
        assertTrue(tracker.onSnapshot(snap(b, pos = 0L, now = 5_005_000L, pauseHistory = true)).isEmpty())
    }
}
