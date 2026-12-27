package org.aura.core

import java.io.File
import java.nio.file.Files
import kotlin.test.*

class RecommendationsTest {
    @Test fun supportEmailIsConfigured() {
        assertEquals("helloworldiamekansh@gmail.com", RecommendationEngine.SUPPORT_EMAIL)
    }

    @Test fun coldStartQueriesHaveNoRegionalBollywoodBias() {
        val allDefaults = (
            RecommendationEngine.GLOBAL_DISCOVERY_QUERIES +
                RecommendationEngine.GLOBAL_REMIX_QUERIES +
                YouTubeProvider.DISCOVERY_QUERIES
            ).joinToString(" ").lowercase()
        for (term in listOf("bollywood", "hindi", "punjabi", "india", "desi")) {
            assertFalse(term in allDefaults, "Unexpected regional term '$term' in global defaults")
        }
        assertEquals(4, SpotifyProvider.DISCOVERY_PLAYLISTS.size)
        assertFalse("37i9dQZF1DX0XUfTFmNBRM" in SpotifyProvider.DISCOVERY_PLAYLISTS) // Hot Hits Hindi
        assertFalse("37i9dQZEVXbLZ52XmnySJg" in SpotifyProvider.DISCOVERY_PLAYLISTS) // Top 50 - India
    }

    @Test fun newListenerGetsNoForcedPersonalizedSeedsAndGlobalRemixes() {
        val fresh = Listening(setupComplete = true)
        assertTrue(RecommendationEngine.personalizedSeedQueries(fresh).isEmpty())
        assertEquals(
            RecommendationEngine.GLOBAL_REMIX_QUERIES,
            RecommendationEngine.remixQueries(fresh),
        )
    }

    @Test fun seedsAdaptToExplicitStyleAndHistoryRespectingPause() {
        val weeknd = Track("w1", "YouTube", "Blinding Lights", Artist("The Weeknd"), artwork = "https://art", durationMs = 200_000)
        val profile = Listening(setupComplete = true, discoveryStyle = "Indie").heard(weeknd)
        val seeds = RecommendationEngine.personalizedSeedQueries(
            profile,
            topArtists = listOf(RankedArtist("Tame Impala", plays = 12, totalMs = 2_400_000)),
        )
        assertEquals("Indie music", seeds.first())
        assertTrue(seeds.any { it.contains("Tame Impala") })

        // Paused history ignores recent plays & stats, keeping only explicit style.
        val pausedSeeds = RecommendationEngine.personalizedSeedQueries(
            profile.copy(pauseHistory = true),
            topArtists = listOf(RankedArtist("Tame Impala", plays = 12, totalMs = 2_400_000)),
        )
        assertEquals(listOf("Indie music"), pausedSeeds)

        // Users who intentionally pick Bollywood still receive Bollywood recommendations.
        val optedIn = Listening(setupComplete = true, discoveryStyle = "Bollywood")
        assertEquals(listOf("Bollywood music"), RecommendationEngine.personalizedSeedQueries(optedIn))
        assertEquals("Bollywood official remix", RecommendationEngine.remixQueries(optedIn).first())
    }

    @Test fun rankingFiltersMetadataDeduplicatesAndEnforcesDiversity() {
        val sameArtist = (1..5).map { i ->
            Track("a$i", "YouTube", "Track $i", Artist("Fav Band"), artwork = "https://art/$i", durationMs = 210_000, availability = Availability.Stream)
        }
        val other1 = Track("b1", "YouTube", "Horizon", Artist("Nova"), artwork = "https://art/b1", durationMs = 195_000, availability = Availability.Stream)
        val other1Dup = Track("s1", "Spotify", "Horizon (Radio Edit)", Artist("Nova"), artwork = "https://art/s1", durationMs = 196_000, availability = Availability.Stream)
        val other2 = Track("c1", "YouTube", "City Lights", Artist("Echo"), artwork = "https://art/c1", durationMs = 205_000, availability = Availability.Stream)
        val other3 = Track("d1", "YouTube", "Drift", Artist("Pulse"), artwork = "https://art/d1", durationMs = 190_000, availability = Availability.Stream)
        val other4 = Track("e1", "YouTube", "Neon", Artist("Orbit"), artwork = "https://art/e1", durationMs = 200_000, availability = Availability.Stream)
        val metaOnly = Track("m1", "Spotify", "Unplayable", Artist("Fav Band"), availability = Availability.MetadataOnly)
        val spam = Track("sp1", "YouTube", "Horizon (Slowed + Reverb 8D Audio)", Artist("Fav Band"), artwork = "https://art/sp", durationMs = 210_000, availability = Availability.Stream)

        val listening = Listening(favourites = listOf(sameArtist.first().copy(id = "liked-old")))
        val ranked = RecommendationEngine.rank(
            candidates = sameArtist + listOf(other1, other1Dup, other2, other3, other4, metaOnly, spam),
            listening = listening,
            limit = 6,
            maxPerArtist = 2,
        )

        assertEquals(6, ranked.size)
        assertFalse(ranked.any { it.availability == Availability.MetadataOnly })
        assertEquals(1, ranked.count { it.artist.name == "Nova" }) // cross-provider dup collapsed
        assertEquals(2, ranked.count { it.artist.name == "Fav Band" }) // artist diversity cap enforced
        assertFalse(ranked.any { it.id == "sp1" }) // spam track ranked below clean tracks
    }

    @Test fun spotlightPicksDistinctArtistsWithArtworkAndCleanTitles() {
        val t1 = Track("1", "YouTube", "Midnight", Artist("Artist A"), artwork = "https://a", durationMs = 200_000, availability = Availability.Stream)
        val t2 = Track("2", "YouTube", "Midnight Pt 2", Artist("Artist A"), artwork = "https://a2", durationMs = 200_000, availability = Availability.Stream)
        val t3 = Track("3", "YouTube", "Daylight", Artist("Artist B"), artwork = "https://b", durationMs = 210_000, availability = Availability.Stream)
        val t4 = Track("4", "YouTube", "Skyline", Artist("Artist C"), artwork = "https://c", durationMs = 195_000, availability = Availability.Stream)
        val noArt = Track("5", "YouTube", "Plain", Artist("Artist D"), artwork = null, durationMs = 195_000, availability = Availability.Stream)

        val spots = RecommendationEngine.pickSpotlight(listOf(t1, t2, t3, t4, noArt), Listening(), limit = 3)
        assertEquals(3, spots.size)
        assertEquals(3, spots.map { it.artist.name }.distinct().size)
        assertFalse(spots.any { it.id == "5" })
    }

    @Test fun homeFeedCacheDropsLegacyVersion1Snapshot() {
        val dir = Files.createTempDirectory("orphic-cache-v2").toFile()
        try {
            val file = File(dir, "home_cache.json")
            file.writeText(
                """{"savedAtMs":100,"tracks":[{"id":"v1","provider":"YouTube","title":"Old Song","artist":{"name":"Old"}}],"collections":[]}"""
            )
            val cache = HomeFeedCache(file)
            assertNull(cache.load())
            assertFalse(file.exists())

            val fresh = Feed(tracks = listOf(Track("g1", "YouTube", "Global Hit", Artist("Star"), availability = Availability.Stream)))
            cache.save(fresh, nowMs = 200L)
            assertEquals(fresh.tracks, cache.load()?.tracks)
        } finally {
            dir.deleteRecursively()
        }
    }
}
