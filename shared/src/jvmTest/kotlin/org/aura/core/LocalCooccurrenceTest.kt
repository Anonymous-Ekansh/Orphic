package org.aura.core

import kotlin.test.*

class LocalCooccurrenceTest {
    private fun song(id: String, artist: String) =
        Track(id, "YouTube", "Title $id", Artist(artist), durationMs = 200_000L, availability = Availability.Stream)

    @Test fun buildsEdgesFromPlaylistsAndSessionsExcludingSkipsAndRespectingPause() {
        val playlists = listOf(
            Playlist(
                name = "Late Night",
                tracks = listOf(
                    song("1", "Tame Impala"),
                    song("2", "MGMT"),
                    song("3", "Beach House"),
                ),
            ),
            Playlist(
                name = "Roadtrip",
                tracks = listOf(
                    song("4", "Tame Impala"),
                    song("5", "MGMT"),
                ),
            ),
        )
        val events = listOf(
            PlayRecord(song("6", "Tame Impala"), 1_000L, 180_000L, sessionId = 100L, outcome = ListenOutcome.Complete),
            PlayRecord(song("7", "Phoenix"), 2_000L, 180_000L, sessionId = 100L, outcome = ListenOutcome.Substantial),
            PlayRecord(song("8", "SkipBand"), 3_000L, 2_000L, sessionId = 100L, outcome = ListenOutcome.InstantSkip),
        )

        val edges = LocalCooccurrenceGraph.edgesForArtists(
            seedArtists = listOf("Tame Impala"),
            listening = Listening(playlists = playlists),
            recentEvents = events,
        )
        assertEquals("MGMT", edges.first().targetName)
        assertEquals(1.0, edges.first().weight, 0.001)
        assertTrue(edges.any { it.targetName == "Beach House" })
        assertTrue(edges.any { it.targetName == "Phoenix" })
        assertFalse(edges.any { it.targetName == "SkipBand" }, "Instant skips must never form edges")
        assertFalse(edges.any { it.targetName == "Tame Impala" }, "Self-loops must be excluded")

        // When pauseHistory is true, session edges are excluded while explicit playlists remain.
        val paused = LocalCooccurrenceGraph.edgesForArtists(
            seedArtists = listOf("Tame Impala"),
            listening = Listening(playlists = playlists, pauseHistory = true),
            recentEvents = events,
        )
        assertTrue(paused.any { it.targetName == "MGMT" })
        assertFalse(paused.any { it.targetName == "Phoenix" })
    }
}
