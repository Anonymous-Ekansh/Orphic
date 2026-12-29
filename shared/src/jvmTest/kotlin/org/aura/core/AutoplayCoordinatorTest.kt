package org.aura.core

import kotlin.test.*

class AutoplayCoordinatorTest {
    private fun song(id: String, artist: String = "Artist $id", title: String = "Song $id") =
        Track(id, "YouTube", title, Artist(artist), durationMs = 200_000L, availability = Availability.Stream)

    @Test fun triggersOnlyWhenEnabledOffNotShuffledAndNearEnd() {
        val coord = AutoplayCoordinator(batchSize = 3, triggerRemaining = 1)
        val q = listOf(song("1"), song("2"), song("3"))

        assertNull(coord.maybeRequest(Playback(queue = q, index = 0), Listening(autoplayEnabled = true)))
        assertNull(coord.maybeRequest(Playback(queue = q, index = 2), Listening(autoplayEnabled = false)))
        assertNull(coord.maybeRequest(Playback(queue = q, index = 2, repeat = Repeat.All), Listening()))
        assertNull(coord.maybeRequest(Playback(queue = q, index = 2, shuffle = true), Listening()))

        val req = assertNotNull(coord.maybeRequest(Playback(queue = q, index = 1), Listening()))
        assertEquals("2", req.seedTrack.id)
        assertEquals("YouTube:3", req.expectedTailKey)
        // Duplicate tick while in-flight must return null.
        assertNull(coord.maybeRequest(Playback(queue = q, index = 2), Listening()))
    }

    @Test fun filtersQueueDuplicatesHiddenSkipsAndRejectsStaleQueue() {
        val coord = AutoplayCoordinator(batchSize = 3, triggerRemaining = 1)
        val now = 10_000_000L
        val q = listOf(song("1"), song("2"))
        val pb = Playback(queue = q, index = 1)
        val listening = Listening(hiddenArtists = setOf("blocked"))
        val skips = listOf(PlayRecord(song("skip1"), now - 1_000L, 2_000L, outcome = ListenOutcome.InstantSkip))

        val req = assertNotNull(coord.maybeRequest(pb, listening))
        val candidates = listOf(
            song("2"), // already in queue
            song("skip1"), // instant skipped recently
            song("h1", artist = "Blocked"), // hidden artist
            song("dup", title = "Song 1", artist = "Artist 1"), // duplicate title+artist
            song("ok1", artist = "Nova"),
            song("ok2", artist = "Echo"),
            song("ok3", artist = "Pulse"),
            song("ok4", artist = "Orbit"),
        )

        // Stale queue (user switched to song("99")) drops results.
        assertTrue(
            coord.acceptResults(
                req,
                Playback(queue = listOf(song("99")), index = 0),
                candidates,
                listening,
                skips,
                now,
            ).isEmpty()
        )

        // Fresh matching queue accepts batchSize=3 clean tracks.
        val freshCoord = AutoplayCoordinator(batchSize = 3, triggerRemaining = 1)
        val req2 = assertNotNull(freshCoord.maybeRequest(pb, listening))
        val accepted = freshCoord.acceptResults(req2, pb, candidates, listening, skips, now)
        assertEquals(listOf("ok1", "ok2", "ok3"), accepted.map { it.id })
    }

    @Test fun switchingQueuesAllowsPreviouslyAttemptedTailToTriggerAgain() {
        val coord = AutoplayCoordinator(batchSize = 3, triggerRemaining = 1)
        val firstQueue = listOf(song("a"), song("tail"))
        val req1 = assertNotNull(coord.maybeRequest(Playback(queue = firstQueue, index = 1), Listening()))
        coord.onRequestFailed(req1)
        // Same queue still suppresses duplicate retries for the same tail.
        assertNull(coord.maybeRequest(Playback(queue = firstQueue, index = 1), Listening()))

        // Switching to a new queue that happens to end with the same track clears attempted tail keys.
        val secondQueue = listOf(song("b"), song("tail"))
        val req2 = assertNotNull(coord.maybeRequest(Playback(queue = secondQueue, index = 1), Listening()))
        assertEquals("YouTube:tail", req2.expectedTailKey)
    }

    @Test fun preferNewRadioTracksAndRejectAnOlderRequestWithTheSameTail() {
        val coord = AutoplayCoordinator(batchSize = 1)
        val saved = Listening(autoplayEnabled = true)
        fun queue(id: String) = Playback(queue = listOf(song(id), song("tail")), index = 1)
        val first = assertNotNull(coord.maybeRequest(queue("a"), saved))
        val fresh = assertNotNull(coord.maybeRequest(queue("b"), saved))
        val tracks = listOf(song("x"), song("y"))
        fun accept(req: AutoplayCoordinator.Request, id: String) =
            coord.acceptResults(req, queue(id), tracks, saved, emptyList(), 1_000_000L)
        assertTrue(accept(first, "b").isEmpty())
        assertEquals("x", accept(fresh, "b").single().id)
        assertFalse(coord.hasFreshCandidate(listOf(song("x")), queue("c").queue, saved))
        val another = assertNotNull(coord.maybeRequest(queue("c"), saved))
        assertEquals("y", accept(another, "c").single().id)
    }
}
