package org.aura.core

import kotlin.test.*

class TasteProfileV3Test {
    private fun song(id: String, artist: String) =
        Track(id, "YouTube", "Song $id", Artist(artist), artwork = "https://art/$id", durationMs = 200_000L, availability = Availability.Stream)

    @Test fun clustersSeparateDistinctGenresAndBuildDailyMixes() {
        val listening = Listening(
            favourites = listOf(
                song("t1", "Tame Impala"),
                song("m1", "MGMT"),
                song("f1", "Future"),
                song("d1", "Drake"),
            ),
        )
        val genres = mapOf(
            "tame impala" to setOf("psychedelic rock", "indie rock"),
            "mgmt" to setOf("psychedelic rock", "indie pop"),
            "future" to setOf("trap", "hip-hop"),
            "drake" to setOf("hip-hop", "pop rap"),
        )
        val (profile, _) = RecommendationEngine.buildProfile(listening)
        val display = mapOf(
            "tame impala" to "Tame Impala",
            "mgmt" to "MGMT",
            "future" to "Future",
            "drake" to "Drake",
        )
        val clusters = TasteProfileV3.buildTasteClusters(profile, display, genres, listening, emptyList(), maxClusters = 4)
        assertEquals(2, clusters.size)
        assertTrue(clusters.any { "tame impala" in it.artistKeys && "mgmt" in it.artistKeys })
        assertTrue(clusters.any { "future" in it.artistKeys && "drake" in it.artistKeys })

        val candidates = listOf(
            GraphCandidate(song("b1", "Unknown Mortal Orchestra"), RecommendationSource.SpotifyRelated, edgeWeight = 0.9, seedLabel = "Tame Impala"),
            GraphCandidate(song("b2", "Metro Boomin"), RecommendationSource.SpotifyRelated, edgeWeight = 0.9, seedLabel = "Future"),
        )
        val mixes = TasteProfileV3.buildDailyMixes(clusters, candidates, genres, listening, maxMixes = 2, tracksPerMix = 6)
        assertEquals(2, mixes.size)
        assertTrue(mixes.all { it.tracks.size >= 2 })
    }

    @Test fun sessionContextCapturesMomentumAndSkipVelocityAndRespectsPause() {
        val now = 200_000_000L
        val genres = mapOf(
            "artist a" to setOf("ambient"),
            "artist b" to setOf("trap"),
        )
        val events = listOf(
            PlayRecord(song("s1", "Artist A"), now - 60_000L, 180_000L, sessionId = 99L, outcome = ListenOutcome.Complete),
            PlayRecord(song("s2", "Artist B"), now - 30_000L, 2_000L, sessionId = 99L, outcome = ListenOutcome.InstantSkip),
            PlayRecord(song("s3", "Artist B"), now - 10_000L, 3_000L, sessionId = 99L, outcome = ListenOutcome.InstantSkip),
        )
        val ctx = TasteProfileV3.buildSessionContext(events, genres, Listening(), nowMs = now, currentHour = 23)
        assertEquals(DayPeriod.Night, ctx.dayPeriod)
        assertEquals(1.0, ctx.recentGenres["ambient"] ?: 0.0, 0.001)
        assertEquals(2, ctx.sessionSkipGenres["trap"])

        val paused = TasteProfileV3.buildSessionContext(events, genres, Listening(pauseHistory = true), nowMs = now, currentHour = 23)
        assertFalse(paused.hasMomentum)
        assertTrue(paused.sessionSkipGenres.isEmpty())
    }
}
