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

        // Resume accumulating from 4s across small ticks until 10s real listening: EarlySkip inserted, no MarkHeard yet.
        var actions = emptyList<PlayAction>()
        var pos = 4_000L
        var now = 65_000L
        repeat(8) {
            pos += 1_000L
            now += 1_000L
            actions = actions + tracker.onSnapshot(snap(a, pos = pos, now = now))
        }
        assertFalse(actions.any { it is PlayAction.MarkHeard }, "10s listen on a 200s track must not emit MarkHeard")
        val inserted = actions.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(ListenOutcome.EarlySkip, inserted.outcome)

        // Continue to 30s real listening (2s pre-pause + 8s + 20s) -> MarkHeard fires and promotes to Partial.
        repeat(20) {
            pos += 1_000L
            now += 1_000L
            actions = actions + tracker.onSnapshot(snap(a, pos = pos, now = now))
        }
        assertTrue(actions.any { it is PlayAction.MarkHeard && it.track.id == "a" })
        assertTrue(actions.filterIsInstance<PlayAction.UpdateEvent>().any { it.outcome == ListenOutcome.Partial })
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

    @Test fun earlySkipAt12SecondsDoesNotEmitMarkHeard() {
        val tracker = PlayTracker()
        val a = song("a", durationMs = 200_000L)
        val b = song("b", durationMs = 200_000L)

        val collected = mutableListOf<PlayAction>()
        collected += tracker.onSnapshot(snap(a, pos = 0L, now = 0L))
        for (sec in 1..12) {
            collected += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = sec * 1_000L))
        }
        collected += tracker.onSnapshot(snap(b, pos = 0L, now = 13_000L))

        assertFalse(collected.any { it is PlayAction.MarkHeard }, "Early skip at 12s must never emit MarkHeard")
        val inserted = collected.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(ListenOutcome.EarlySkip, inserted.outcome)
        val updated = collected.filterIsInstance<PlayAction.UpdateEvent>().last()
        assertEquals(ListenOutcome.EarlySkip, updated.outcome)
        assertEquals(12_000L, updated.playTimeMs)
    }

    @Test fun shortTrackUnder30SecondsCompletesAndEmitsMarkHeard() {
        val tracker = PlayTracker()
        val interlude = song("short", durationMs = 20_000L)
        val next = song("next", durationMs = 200_000L)

        val collected = mutableListOf<PlayAction>()
        collected += tracker.onSnapshot(snap(interlude, pos = 0L, now = 0L))
        for (sec in 1..20) {
            collected += tracker.onSnapshot(snap(interlude, pos = sec * 1_000L, now = sec * 1_000L))
        }
        collected += tracker.onSnapshot(snap(next, pos = 0L, now = 21_000L))

        assertEquals(1, collected.count { it is PlayAction.MarkHeard && it.track.id == "short" })
        assertEquals(1, collected.count { it is PlayAction.TrackCompleted && it.track.id == "short" })
        val outcomes = collected.filterIsInstance<PlayAction.UpdateEvent>().map { it.outcome }
        assertTrue(ListenOutcome.Substantial in outcomes)
        assertTrue(ListenOutcome.Complete in outcomes)
        assertEquals(ListenOutcome.Complete, collected.filterIsInstance<PlayAction.UpdateEvent>().last().outcome)
        assertEquals(ListenOutcome.Complete, PlayTracker.classifyOutcome(20_000L, 20_000L))
        assertEquals(ListenOutcome.Substantial, PlayTracker.classifyOutcome(12_000L, 20_000L))
        assertEquals(ListenOutcome.EarlySkip, PlayTracker.classifyOutcome(11_000L, 20_000L))
    }

    @Test fun shortTrackUnder10SecondsCompletesWithoutRecordingInstantSkip() {
        val tracker = PlayTracker()
        val bumper = song("bumper", durationMs = 8_000L)
        val next = song("next", durationMs = 200_000L)

        val collected = mutableListOf<PlayAction>()
        collected += tracker.onSnapshot(snap(bumper, pos = 0L, now = 0L))
        for (sec in 1..8) {
            collected += tracker.onSnapshot(snap(bumper, pos = sec * 1_000L, now = sec * 1_000L))
        }
        collected += tracker.onSnapshot(snap(next, pos = 0L, now = 9_000L))

        assertTrue(collected.any { it is PlayAction.MarkHeard && it.track.id == "bumper" })
        assertFalse(collected.any { it is PlayAction.InsertEvent }, "Completing an 8s track must not record InstantSkip")
    }

    @Test fun rewindingFrom18SecondsToStartThenPausingDoesNotFinalizeEarlySkip() {
        val tracker = PlayTracker()
        val a = song("a", durationMs = 200_000L)

        val initial = mutableListOf<PlayAction>()
        initial += tracker.onSnapshot(snap(a, pos = 0L, now = 0L))
        for (sec in 1..18) {
            initial += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = sec * 1_000L))
        }
        assertFalse(initial.any { it is PlayAction.MarkHeard })
        assertEquals(ListenOutcome.EarlySkip, initial.filterIsInstance<PlayAction.InsertEvent>().single().record.outcome)

        // Rewind from 18s back to 0s and pause: must NOT finalize EarlySkip or trigger replay reset.
        val rewind = tracker.onSnapshot(snap(a, pos = 0L, now = 19_000L, playing = true))
        assertFalse(rewind.any { it is PlayAction.UpdateEvent })
        assertFalse(rewind.any { it is PlayAction.NotifyNowPlaying })
        val paused = tracker.onSnapshot(snap(a, pos = 0L, now = 20_000L, playing = false))
        assertTrue(paused.isEmpty())

        // Resume for 12s (total 30s real listening) -> promotes cleanly to Partial and emits MarkHeard.
        val resumed = mutableListOf<PlayAction>()
        resumed += tracker.onSnapshot(snap(a, pos = 0L, now = 25_000L, playing = true))
        for (sec in 1..12) {
            resumed += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = 25_000L + sec * 1_000L))
        }
        assertTrue(resumed.any { it is PlayAction.MarkHeard && it.track.id == "a" })
        val promoted = resumed.filterIsInstance<PlayAction.UpdateEvent>().last()
        assertEquals(ListenOutcome.Partial, promoted.outcome)
        assertFalse(promoted.isReplay)
    }

    @Test fun lateResolvedDurationIsCarriedInUpdateEvent() {
        val tracker = PlayTracker()
        val a = song("a", durationMs = 0L)

        val collected = mutableListOf<PlayAction>()
        collected += tracker.onSnapshot(snap(a, pos = 0L, now = 0L, durationMs = 0L))
        for (sec in 1..11) {
            collected += tracker.onSnapshot(snap(a, pos = sec * 1_000L, now = sec * 1_000L, durationMs = 0L))
        }
        val inserted = collected.filterIsInstance<PlayAction.InsertEvent>().single().record
        assertEquals(0L, inserted.track.durationMs)

        // Duration resolves at 12s to an 18s interlude -> promotes to Substantial with durationMs = 18_000L.
        val resolved = tracker.onSnapshot(snap(a, pos = 12_000L, now = 12_000L, durationMs = 18_000L))
        assertTrue(resolved.any { it is PlayAction.MarkHeard && it.track.id == "a" })
        val update = resolved.filterIsInstance<PlayAction.UpdateEvent>().single()
        assertEquals(18_000L, update.track.durationMs)
        assertEquals(ListenOutcome.Substantial, update.outcome)
    }

    @Test fun leavingAtTheExactEngagementTickSettlesThePendingSkip() {
        val tracker = PlayTracker()
        val a = song("a")
        for (i in 0..10) tracker.onSnapshot(snap(a, i * 1_000L, (i + 1) * 1_000L))
        val final = tracker.onSnapshot(snap(song("b"), 0L, 11_010L))
            .filterIsInstance<PlayAction.UpdateEvent>().single()
        assertEquals(ListenOutcome.EarlySkip, final.outcome)
        assertEquals(11_000L, final.playedAtMs)
    }
}
