package org.aura.core

import kotlin.test.*

class MoodsTest {
    @Test fun allMoodsHaveUniqueIdsLabelsAndGlobalQueries() {
        val moods = Mood.entries
        assertEquals(10, moods.size)
        assertEquals(moods.size, moods.map { it.id }.distinct().size)
        assertEquals(moods.size, moods.map { it.label }.distinct().size)

        for (mood in moods) {
            assertTrue(mood.tagline.isNotBlank(), "${mood.name} tagline blank")
            assertTrue(mood.queries.size >= 3, "${mood.name} should have at least 3 distinct queries")
            assertEquals(mood.queries.size, mood.queries.distinctBy { it.lowercase() }.size)
            val joined = mood.queries.joinToString(" ").lowercase()
            for (term in listOf("bollywood", "hindi", "punjabi", "india", "desi")) {
                assertFalse(term in joined, "Unexpected regional term '$term' in mood ${mood.name}")
            }
        }
    }

    @Test fun queryRotationDeliversFreshDistinctQueriesPerRound() {
        val chill = Mood.Chill
        val round0 = chill.queriesFor(round = 0, count = 2)
        val round1 = chill.queriesFor(round = 1, count = 2)
        val round2 = chill.queriesFor(round = 2, count = 2)

        assertEquals(2, round0.size)
        assertEquals(2, round0.distinct().size)
        assertNotEquals(round0, round1)
        assertNotEquals(round1, round2)
        assertTrue(round0.intersect(round2.toSet()).isEmpty())
    }

    @Test fun negativeRoundWrapsSafely() {
        val wrapped = Mood.Focus.queriesFor(round = -1, count = 2)
        assertEquals(2, wrapped.size)
        assertEquals(2, wrapped.distinct().size)
    }

    @Test fun moodCandidatesRankWithStreamFilteringDeduplicationAndDiversity() {
        val candidates = listOf(
            Track("1", "YouTube", "Night Air", Artist("Velvet"), artwork = "https://art/1", durationMs = 200_000, availability = Availability.Stream),
            Track("2", "Spotify", "Night Air (Single)", Artist("Velvet"), artwork = "https://art/2", durationMs = 200_000, availability = Availability.Stream),
            Track("3", "YouTube", "Slow Horizon", Artist("Velvet"), artwork = "https://art/3", durationMs = 210_000, availability = Availability.Stream),
            Track("4", "YouTube", "Afterglow", Artist("Velvet"), artwork = "https://art/4", durationMs = 220_000, availability = Availability.Stream),
            Track("5", "YouTube", "Neon Rain", Artist("Drift"), artwork = "https://art/5", durationMs = 195_000, availability = Availability.Stream),
            Track("6", "YouTube", "Blue Hour", Artist("Loom"), artwork = "https://art/6", durationMs = 205_000, availability = Availability.Stream),
            Track("7", "Spotify", "Locked Track", Artist("Locked"), availability = Availability.MetadataOnly),
            Track("8", "YouTube", "Calm (Slowed + Reverb)", Artist("Spammer"), artwork = "https://art/8", durationMs = 200_000, availability = Availability.Stream),
        )
        val mix = RecommendationEngine.rank(candidates, Listening(), limit = 4, maxPerArtist = 2)
        assertEquals(4, mix.size)
        assertFalse(mix.any { it.availability == Availability.MetadataOnly })
        assertTrue(mix.count { it.artist.name == "Velvet" } <= 2)
        assertFalse(mix.any { it.id == "8" })
    }
}
