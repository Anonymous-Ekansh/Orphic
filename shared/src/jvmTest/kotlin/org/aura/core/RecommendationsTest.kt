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

        // Top artists and explicit languages personalize remix/mashup queries.
        val prefs = Listening(setupComplete = true, preferredLanguages = setOf("Punjabi"))
        val top = listOf(RankedArtist("Karan Aujla", plays = 8, totalMs = 1_600_000), RankedArtist("Diljit Dosanjh", plays = 5, totalMs = 1_000_000))
        val mixQueries = RecommendationEngine.remixQueries(prefs, topArtists = top)
        assertTrue(mixQueries.any { it.contains("Karan Aujla") && it.contains("remix") })
        assertTrue(mixQueries.any { it.contains("Karan Aujla") && it.contains("mashup") })
        assertTrue(mixQueries.any { it.contains("Punjabi") })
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

    @Test fun dayPeriodsAndSubstantialListenThresholdWork() {
        assertEquals(DayPeriod.Morning, dayPeriodForHour(7))
        assertEquals(DayPeriod.Afternoon, dayPeriodForHour(14))
        assertEquals(DayPeriod.Evening, dayPeriodForHour(20))
        assertEquals(DayPeriod.Night, dayPeriodForHour(23))
        assertEquals(DayPeriod.Night, dayPeriodForHour(2))

        assertFalse(RecommendationEngine.isSubstantialListen(30_000L, 200_000L))
        assertTrue(RecommendationEngine.isSubstantialListen(120_000L, 200_000L))
        assertFalse(RecommendationEngine.isSubstantialListen(45_000L, 0L))
        assertTrue(RecommendationEngine.isSubstantialListen(60_000L, 0L))

        assertTrue(RecommendationEngine.needsTasteRefresh(0L, 10_000L, 0))
        assertFalse(RecommendationEngine.needsTasteRefresh(10_000L, 10_000L + 60_000L, 2))
        assertTrue(RecommendationEngine.needsTasteRefresh(10_000L, 10_000L + 60_000L, 3))
        assertTrue(RecommendationEngine.needsTasteRefresh(10_000L, 10_000L + RecommendationEngine.FOUR_HOURS_MS, 0))
    }

    @Test fun fourSlotTasteSeedsUseCompletedListensTimeOfDayAndForgotten() {
        val now = 100L * 24L * 60L * 60L * 1000L
        val day = 24L * 60L * 60L * 1000L
        fun song(id: String, artist: String = "Band $id") =
            Track(id, "YouTube", "Title $id", Artist(artist), durationMs = 200_000L, availability = Availability.Stream)

        val skipped = song("skip")
        val fresh1 = song("f1")
        val fresh2 = song("f2")
        val weekly = song("w1")
        val nightFav = song("n1")
        val oldFav = song("old")

        val records = listOf(
            // Short skip must NOT become a seed.
            PlayRecord(skipped, now - 1000L, 20_000L, hourOfDay = 23),
            // Recent completed listens.
            PlayRecord(fresh1, now - 2_000L, 180_000L, hourOfDay = 14),
            PlayRecord(fresh2, now - 3_000L, 180_000L, hourOfDay = 14),
            // Weekly top by total play time.
            PlayRecord(weekly, now - 2 * day, 190_000L, hourOfDay = 13),
            PlayRecord(weekly, now - 3 * day, 190_000L, hourOfDay = 13),
            // Night bucket favourite.
            PlayRecord(nightFav, now - 10 * day, 195_000L, hourOfDay = 23),
            // Forgotten (>30d old, untouched recently).
            PlayRecord(oldFav, now - 45 * day, 190_000L, hourOfDay = 18),
        )

        val seeds = RecommendationEngine.selectTasteSeeds(records, Listening(), nowMs = now, currentHour = 23)
        assertEquals(DayPeriod.Night, seeds.period)
        assertEquals(listOf("f1", "f2"), seeds.fresh.map { it.id })
        assertEquals("w1", seeds.weeklyTop?.id)
        assertEquals("n1", seeds.periodTop?.id)
        assertEquals("old", seeds.forgotten?.id)
        assertEquals(5, seeds.ordered().size)

        // When history is paused, records are ignored and only explicit favourites apply.
        val paused = RecommendationEngine.selectTasteSeeds(
            records, Listening(pauseHistory = true, favourites = listOf(oldFav)), nowMs = now, currentHour = 23,
        )
        assertEquals(listOf("old"), paused.fresh.map { it.id })
        assertNull(paused.weeklyTop)
        assertNull(paused.periodTop)
    }

    @Test fun negativeFeedbackHidesTracksAndArtistsAcrossRankingAndSpotlight() {
        val good = Track("g1", "YouTube", "Clear Sky", Artist("Horizon"), artwork = "https://art/g1", durationMs = 200_000, availability = Availability.Stream)
        val blockedSong = Track("b1", "YouTube", "Noisy Track", Artist("Other"), artwork = "https://art/b1", durationMs = 200_000, availability = Availability.Stream)
        val blockedArtistSong = Track("b2", "Spotify", "Another One", Artist("Blocked Band, Guest"), artwork = "https://art/b2", durationMs = 200_000, availability = Availability.Stream)

        assertFalse(RecommendationEngine.isHideableArtist("YouTube"))
        assertFalse(RecommendationEngine.isHideableArtist("Spotify"))
        assertTrue(RecommendationEngine.isHideableArtist("Blocked Band"))

        val profile = Listening().hideTrack(blockedSong).hideArtist("Blocked Band")
        assertTrue(profile.isHidden(blockedSong))
        assertTrue(profile.isHidden(blockedArtistSong))
        assertFalse(profile.isHidden(good))

        val ranked = RecommendationEngine.rank(listOf(good, blockedSong, blockedArtistSong), profile)
        assertEquals(listOf(good), ranked)

        val spots = RecommendationEngine.pickSpotlight(listOf(good, blockedSong, blockedArtistSong), profile)
        assertEquals(listOf(good), spots)

        assertFalse(profile.resetHidden().isHidden(blockedSong))
        assertFalse(profile.resetHidden().isHidden(blockedArtistSong))
    }

    @Test fun aggregateArtistsSplitsCollaborationsAndExcludesSkips() {
        val now = 50L * 24L * 60L * 60L * 1000L
        val collab = Track("c1", "YouTube", "Duet", Artist("Artist A, Artist B"), durationMs = 200_000L, availability = Availability.Stream)
        val solo = Track("c2", "YouTube", "Solo", Artist("Artist A"), durationMs = 180_000L, availability = Availability.Stream)
        val skip = Track("c3", "YouTube", "Bad Skip", Artist("Artist B"), durationMs = 180_000L, availability = Availability.Stream)

        val aggregated = RecommendationEngine.aggregateArtists(
            listOf(
                PlayRecord(collab, now - 1_000L, 180_000L, outcome = ListenOutcome.Complete),
                PlayRecord(solo, now - 2_000L, 160_000L, outcome = ListenOutcome.Substantial),
                PlayRecord(skip, now - 3_000L, 2_000L, outcome = ListenOutcome.InstantSkip),
            )
        )
        val byName = aggregated.associateBy { it.name }
        assertEquals(2L, byName["Artist A"]?.plays)
        assertEquals(340_000L, byName["Artist A"]?.totalMs)
        assertEquals(1L, byName["Artist B"]?.plays)
        assertEquals(180_000L, byName["Artist B"]?.totalMs)
    }

    @Test fun forgottenTracksAndReplaysBoostCandidatesAndSkipCooldownDampensAfterPositivePlay() {
        val now = 90L * 24L * 60L * 60L * 1000L
        val oldGem = Track("old1", "YouTube", "Old Gem", Artist("Old Artist"), artwork = "https://art/old", durationMs = 200_000L, availability = Availability.Stream)
        val replayed = Track("rep1", "YouTube", "Replay Song", Artist("Rep Artist"), artwork = "https://art/rep", durationMs = 200_000L, availability = Availability.Stream)
        val neutral = Track("neu1", "YouTube", "Neutral", Artist("Neutral Artist"), artwork = "https://art/neu", durationMs = 200_000L, availability = Availability.Stream)
        val spotifySeed = Track("sp1", "Spotify", "Imported Track", Artist("Imported Artist"), artwork = "https://art/sp", durationMs = 200_000L, availability = Availability.Stream)

        val events = listOf(
            PlayRecord(replayed, now - 2_000L, 190_000L, outcome = ListenOutcome.Complete, isReplay = true),
            PlayRecord(Track("s1", "YouTube", "One Skip", Artist("Rep Artist"), durationMs = 200_000L, availability = Availability.Stream), now - 5_000L, 2_500L, outcome = ListenOutcome.InstantSkip),
            PlayRecord(spotifySeed, now - 1_000L, 180_000L, outcome = ListenOutcome.Complete),
        )
        val seeds = RecommendationEngine.selectTasteSeeds(events, Listening(), nowMs = now, currentHour = 15)
        assertTrue(seeds.ordered().any { it.provider == "Spotify" && it.id == "sp1" }, "Spotify seeds must be preserved")

        val ranked = RecommendationEngine.rank(
            candidates = listOf(neutral, oldGem, replayed),
            listening = Listening(),
            forgotten = listOf(oldGem),
            recentEvents = events,
            nowMs = now,
        )
        assertEquals("rep1", ranked.first().id)
        assertEquals("old1", ranked[1].id)
        assertEquals("neu1", ranked[2].id)
    }

    @Test fun replayBoostIsLogScaledInsteadOfLinear() {
        val now = 100L * 24L * 60L * 60L * 1000L
        val song = Track("loop1", "YouTube", "Loop Song", Artist("Loop Artist"), durationMs = 200_000L, availability = Availability.Stream)
        val oneReplay = listOf(
            PlayRecord(song, now - 1_000L, 190_000L, outcome = ListenOutcome.Complete, isReplay = true),
        )
        val tenReplays = (1..10).map { idx ->
            PlayRecord(song, now - idx * 1_000L, 190_000L, outcome = ListenOutcome.Complete, isReplay = true)
        }
        val tenWithoutReplay = (1..10).map { idx ->
            PlayRecord(song, now - idx * 1_000L, 190_000L, outcome = ListenOutcome.Complete, isReplay = false)
        }

        val (profileOne, _) = RecommendationEngine.buildProfile(Listening(), recentEvents = oneReplay, nowMs = now)
        val (profileTen, _) = RecommendationEngine.buildProfile(Listening(), recentEvents = tenReplays, nowMs = now)
        val (profileTenBase, _) = RecommendationEngine.buildProfile(Listening(), recentEvents = tenWithoutReplay, nowMs = now)

        val tenReplayDelta = (profileTen.artistWeights["loop artist"] ?: 0.0) - (profileTenBase.artistWeights["loop artist"] ?: 0.0)
        assertEquals(0.9 * kotlin.math.ln(11.0), tenReplayDelta, 1e-6)
        assertTrue(tenReplayDelta < 3.0, "Expected log-scaled replay boost for 10 replays (< 3.0), got $tenReplayDelta")
        assertTrue((profileTen.artistWeights["loop artist"] ?: 0.0) > (profileOne.artistWeights["loop artist"] ?: 0.0))
    }
}
