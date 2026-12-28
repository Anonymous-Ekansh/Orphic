package org.aura.core

import kotlin.test.*

class CalibratedRerankerTest {
    private fun song(id: String, artist: String) =
        Track(id, "YouTube", "Track $id", Artist(artist), artwork = "https://art/$id", durationMs = 200_000L, availability = Availability.Stream)

    @Test fun calibrationKeepsMinorityGenreRepresentedInsteadOfFloodingTopGenre() {
        val listening = Listening(
            favourites = listOf(
                song("f1", "Indie A"),
                song("f2", "Indie B"),
                song("f3", "Jazz A"),
            ),
        )
        val artistGenres = mapOf(
            "indie a" to setOf("indie rock"),
            "indie b" to setOf("indie rock"),
            "indie c" to setOf("indie rock"),
            "indie d" to setOf("indie rock"),
            "jazz a" to setOf("jazz"),
            "jazz b" to setOf("jazz"),
        )
        val candidates = listOf(
            GraphCandidate(song("c1", "Indie A"), RecommendationSource.YouTubeRadio, 0.95, "Indie A"),
            GraphCandidate(song("c2", "Indie B"), RecommendationSource.YouTubeRadio, 0.94, "Indie B"),
            GraphCandidate(song("c3", "Indie C"), RecommendationSource.YouTubeRadio, 0.93, "Indie A"),
            GraphCandidate(song("c4", "Indie D"), RecommendationSource.YouTubeRadio, 0.92, "Indie B"),
            GraphCandidate(song("c5", "Jazz B"), RecommendationSource.SpotifyRelated, 0.65, "Jazz A"),
        )
        val (profile, _) = RecommendationEngine.buildProfile(listening)
        val target = TasteProfileV3.targetGenreDistribution(profile, artistGenres)

        val calibrated = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening,
            artistGenres = artistGenres,
            limit = 4,
            lambdaMmr = 0.25,
            lambdaCal = 0.45,
            banditWeight = 0.0,
            seed = 7L,
        )
        val uncalibrated = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening,
            artistGenres = artistGenres,
            limit = 4,
            lambdaMmr = 0.0,
            lambdaCal = 0.0,
            banditWeight = 0.0,
            seed = 7L,
        )
        assertTrue(calibrated.any { it.track.id == "c5" }, "Calibrated slate must preserve minority jazz genre")
        val calErr = CalibratedReranker.calibrationError(calibrated.map { it.track }, target, artistGenres)
        val uncalErr = CalibratedReranker.calibrationError(uncalibrated.map { it.track }, target, artistGenres)
        assertTrue(calErr <= uncalErr, "Expected calibrated KL ($calErr) <= uncalibrated KL ($uncalErr)")
    }

    @Test fun moodGenreAlignmentRewardsMatchesPenalizesConflictsAndStaysNeutralIfUnknown() {
        assertTrue(Mood.Sleep.genreAlignment(setOf("ambient", "piano")) > 0.5)
        assertTrue(Mood.Sleep.genreAlignment(setOf("heavy metal", "trap")) < -1.0)
        assertEquals(0.0, Mood.Sleep.genreAlignment(emptySet()))
        assertTrue(Mood.Workout.genreAlignment(setOf("hip-hop", "electronic")) > 0.5)
        assertTrue(Mood.Workout.genreAlignment(setOf("ambient", "lullaby")) < -1.0)
    }

    @Test fun duplicateTitlesKeepStrongerProvenanceAndCombinedSourceCount() {
        val weak = Track("yt_weak", "YouTube", "Electric Feel", Artist("MGMT"), artwork = "https://art/w", durationMs = 220_000L, availability = Availability.Stream)
        val strong = Track("yt_strong", "YouTube", "Electric Feel (Official)", Artist("MGMT"), artwork = "https://art/s", durationMs = 220_000L, availability = Availability.Stream)

        val ranked = CalibratedReranker.rank(
            candidates = listOf(
                GraphCandidate(weak, RecommendationSource.SearchFallback, edgeWeight = 0.25, sourceCount = 1),
                GraphCandidate(strong, RecommendationSource.SpotifyRelated, edgeWeight = 0.95, seedLabel = "Tame Impala", sourceCount = 1),
            ),
            listening = Listening(),
            limit = 5,
            banditWeight = 0.0,
        )
        assertEquals(1, ranked.size)
        val winner = ranked.single()
        assertEquals("yt_strong", winner.track.id)
        assertEquals(RecommendationSource.SpotifyRelated, winner.source)
        assertTrue(winner.reason.contains("2 graphs"), "Expected combined sourceCount=2 in reason, got '${winner.reason}'")
    }
}
