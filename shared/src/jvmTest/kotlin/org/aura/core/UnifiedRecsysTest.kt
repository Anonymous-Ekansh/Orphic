package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnifiedRecsysTest {
    private val now = 1_735_000_000_000L

    private fun song(
        id: String,
        title: String,
        artist: String,
        availability: Availability = Availability.Stream,
        durationMs: Long = 210_000L,
        provider: String = "youtube",
    ) = Track(
        id = id,
        provider = provider,
        title = title,
        artist = Artist(artist),
        durationMs = durationMs,
        availability = availability,
    )

    @Test
    fun wikidataGenreMappingCoversKeyTaxonomyBranches() {
        val mapped = TasteTagger.mapWikidataGenres(
            listOf("psychedelic rock", "synth-pop", "trap", "indian classical", "ambient")
        )
        assertTrue(MusicGenre.Indie in mapped)
        assertTrue(MusicGenre.Electronic in mapped)
        assertTrue(MusicGenre.HipHop in mapped)
        assertTrue(MusicGenre.Classical in mapped)
        assertTrue(MusicGenre.Lofi in mapped)
        assertEquals(emptySet(), TasteTagger.mapWikidataGenres(emptyList()))
    }

    @Test
    fun tasteEngineEnrichesNeutralTrackUsingCachedWikidataGenres() {
        val neutral = song("t1", "Let It Happen", "Tame Impala")
        val unenriched = TasteTagger.tagsFor(neutral)
        assertEquals(setOf(MusicGenre.World), unenriched.genres)

        val artistGenres = mapOf(
            RecommendationEngine.primaryArtistKey("Tame Impala") to setOf("psychedelic rock", "neo-psychedelia", "synth-pop")
        )
        val enriched = TasteTagger.tagsFor(neutral, artistGenres)
        assertFalse(MusicGenre.World in enriched.genres)
        assertTrue(MusicGenre.Indie in enriched.genres)
        assertTrue(MusicGenre.Electronic in enriched.genres)

        val listening = Listening(favourites = listOf(neutral))
        val snapshot = TasteEngine.snapshot(
            listening = listening,
            events = emptyList(),
            nowMs = now,
            hourOfDay = 14,
            artistGenres = artistGenres,
        )
        assertTrue((snapshot.genreWeights[MusicGenre.Indie] ?: 0.0) > 0.0)
        assertEquals(0.0, snapshot.genreWeights[MusicGenre.World] ?: 0.0)
    }

    @Test
    fun calibratedRerankerHonorsAdventureLevel() {
        val familiar = song("f1", "Known Song", "Fav Artist")
        val discovery = song("d1", "Fresh Song", "New Artist")
        val listening = Listening(favourites = listOf(familiar))
        val candidates = listOf(
            GraphCandidate(familiar, RecommendationSource.YouTubeRadio, edgeWeight = 0.1),
            GraphCandidate(discovery, RecommendationSource.YouTubeRadio, edgeWeight = 1.0),
        )

        val comfort = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening.copy(adventure = AdventureLevel.Comfort),
            banditWeight = 0.0,
            lambdaCal = 0.0,
            lambdaMmr = 0.0,
            nowMs = now,
        )
        val explore = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening.copy(adventure = AdventureLevel.Explore),
            banditWeight = 0.0,
            lambdaCal = 0.0,
            lambdaMmr = 0.0,
            nowMs = now,
        )

        assertEquals(familiar.id, comfort.first().track.id)
        assertEquals(discovery.id, explore.first().track.id)
    }

    @Test
    fun calibratedRerankerAppliesPreferredLanguageBoostAndLeavesOtherNeutral() {
        val hindiTrack = song("h1", "Tum Ho", "Arijit Singh")
        val englishTrack = song("e1", "Morning Light", "Bright Band")
        val neutralTrack = song("o1", "12345", "???")
        val candidates = listOf(
            GraphCandidate(englishTrack, RecommendationSource.YouTubeRadio, edgeWeight = 0.6),
            GraphCandidate(neutralTrack, RecommendationSource.YouTubeRadio, edgeWeight = 0.6),
            GraphCandidate(hindiTrack, RecommendationSource.YouTubeRadio, edgeWeight = 0.6),
        )
        val listening = Listening(preferredLanguages = setOf("Hindi"))

        val ranked = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening,
            banditWeight = 0.0,
            lambdaCal = 0.0,
            lambdaMmr = 0.0,
            nowMs = now,
        )
        val byId = ranked.associateBy { it.track.id }
        assertTrue(byId.getValue("h1").score > byId.getValue("o1").score)
        assertTrue(byId.getValue("o1").score > byId.getValue("e1").score)
        assertEquals("h1", ranked.first().track.id)
    }

    @Test
    fun calibratedRerankerHighSkipBrakePullsBackTowardFamiliar() {
        val familiar = song("f1", "Trusted Song", "Fav Artist")
        val discovery = song("d1", "Risky Song", "Unknown Artist")
        val listening = Listening(favourites = listOf(familiar), adventure = AdventureLevel.Explore)
        val candidates = listOf(
            GraphCandidate(familiar, RecommendationSource.YouTubeRadio, edgeWeight = 0.1),
            GraphCandidate(discovery, RecommendationSource.YouTubeRadio, edgeWeight = 1.0),
        )

        val normal = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening,
            banditWeight = 0.0,
            lambdaCal = 0.0,
            lambdaMmr = 0.0,
            qualitySkipRate = 0.20,
            nowMs = now,
        )
        val braked = CalibratedReranker.rank(
            candidates = candidates,
            listening = listening,
            banditWeight = 0.0,
            lambdaCal = 0.0,
            lambdaMmr = 0.0,
            qualitySkipRate = 0.55,
            nowMs = now,
        )

        assertEquals(discovery.id, normal.first().track.id)
        assertEquals(familiar.id, braked.first().track.id)
    }

    @Test
    fun sleepMoodAllowsSoftRockAndExcludesHeavyMetal() {
        assertTrue(Mood.Sleep.genreAlignment(setOf("soft rock")) >= 0.0)
        assertTrue(Mood.Sleep.genreAlignment(setOf("folk rock")) >= 0.0)
        assertTrue(Mood.Sleep.genreAlignment(setOf("heavy metal")) < -1.0)
    }

    @Test
    fun dailyMixesIncludePlayableLocalTracksAndExcludeMetadataOnly() {
        val localAnchor = song(
            id = "loc1",
            title = "Local Calm",
            artist = "Home Artist",
            availability = Availability.Local,
            provider = "local",
        )
        val localBridge = song(
            id = "loc2",
            title = "Local Quiet",
            artist = "Home Artist",
            availability = Availability.Local,
            provider = "local",
        )
        val metaOnly = song(
            id = "meta1",
            title = "Unplayable",
            artist = "Home Artist",
            availability = Availability.MetadataOnly,
            provider = "Spotify",
        )
        val homeKey = RecommendationEngine.primaryArtistKey("Home Artist")
        val cluster = TasteCluster(
            id = "c1",
            label = "Calm Mix",
            artistKeys = setOf(homeKey),
            artists = listOf("Home Artist"),
            genres = setOf("ambient"),
            weight = 1.0,
            seedTracks = listOf(localAnchor),
        )
        val candidates = listOf(
            GraphCandidate(localBridge, RecommendationSource.LocalCooccurrence, edgeWeight = 0.9),
            GraphCandidate(metaOnly, RecommendationSource.SpotifyRelated, edgeWeight = 0.95),
        )

        val mixes = TasteProfileV3.buildDailyMixes(
            clusters = listOf(cluster),
            candidates = candidates,
            artistGenres = mapOf(homeKey to setOf("ambient")),
            nowMs = now,
            listening = Listening(),
        )
        assertEquals(1, mixes.size)
        val trackIds = mixes.first().tracks.map { it.id }
        assertTrue("loc1" in trackIds)
        assertTrue("loc2" in trackIds)
        assertFalse("meta1" in trackIds)
    }
}
