package org.aura.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class PersonalizationTest {
    private val now = 200L * TasteEngine.DAY_MS
    private val hour = TasteEngine.HOUR_MS

    private fun song(
        id: String,
        artist: String,
        title: String = "Track $id",
        provider: String = "YouTube",
        availability: Availability = Availability.Stream,
        durationMs: Long = 200_000L,
    ) = Track(
        id = id,
        provider = provider,
        title = title,
        artist = Artist(artist),
        artwork = "https://art/$id",
        durationMs = durationMs,
        availability = availability,
    )

    private fun record(
        track: Track,
        atMs: Long,
        playTimeMs: Long = 190_000L,
        hourOfDay: Int = 14,
        sessionId: Long = 0L,
        outcome: ListenOutcome = ListenOutcome.Complete,
        isReplay: Boolean = false,
    ) = PlayRecord(
        track = track,
        playedAtMs = atMs,
        playTimeMs = playTimeMs,
        hourOfDay = hourOfDay,
        sessionId = sessionId,
        outcome = outcome,
        isReplay = isReplay,
    )

    private fun goodFeatures() = doubleArrayOf(
        0.9, 0.8, 0.8, 0.5, 1.0, 0.9, 0.6, 0.0, 0.0, 0.7, 0.8, 1.0, 0.6, 0.8, 0.7, 0.5,
    )

    private fun badFeatures() = doubleArrayOf(
        0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.9, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    )

    @Test fun taggerRecognizesIndianScriptsLanguagesAndGenres() {
        val arijit = TasteTagger.tagsFor(song("h1", "Arijit Singh", "Tum Hi Ho"))
        assertTrue(MusicLanguage.Hindi in arijit.languages, "Arijit Singh should tag Hindi: $arijit")
        assertTrue(MusicGenre.Bollywood in arijit.genres, "Arijit Singh should tag Bollywood: $arijit")

        val diljit = TasteTagger.tagsFor(song("p1", "Diljit Dosanjh", "Proper Patola"))
        assertTrue(MusicLanguage.Punjabi in diljit.languages)
        assertTrue(MusicGenre.Punjabi in diljit.genres)

        val hiphop = TasteTagger.tagsFor(song("i1", "Seedhe Maut", "Nanchaku"))
        assertTrue(MusicLanguage.Hindi in hiphop.languages)
        assertTrue(MusicGenre.IndianHipHop in hiphop.genres)

        val indie = TasteTagger.tagsFor(song("i2", "Anuv Jain", "Baarishein"))
        assertTrue(MusicLanguage.Hindi in indie.languages)
        assertTrue(MusicGenre.HindiIndie in indie.genres)

        val tamil = TasteTagger.tagsFor("Tamil hits")
        assertTrue(MusicLanguage.Tamil in tamil.languages)
        assertTrue(MusicGenre.IndianRegional in tamil.genres)

        val hindiScript = TasteTagger.tagsFor("हिंदी गाना")
        assertTrue(MusicLanguage.Hindi in hindiScript.languages)
        val punjabiScript = TasteTagger.tagsFor("ਪੰਜਾਬੀ ਗੀਤ")
        assertTrue(MusicLanguage.Punjabi in punjabiScript.languages)
        val tamilScript = TasteTagger.tagsFor("தமிழ் பாடல்")
        assertTrue(MusicLanguage.Tamil in tamilScript.languages)

        val english = TasteTagger.tagsFor(song("e1", "Ed Sheeran", "Shape of You"))
        assertTrue(MusicLanguage.English in english.languages)
        assertFalse(MusicLanguage.Hindi in english.languages)
        assertFalse(MusicGenre.Bollywood in english.genres)

        val bollywood = TasteTagger.tagsFor("Bollywood hits")
        assertTrue(MusicLanguage.Hindi in bollywood.languages)
        assertTrue(MusicGenre.Bollywood in bollywood.genres)
    }

    @Test fun snapshotWeightsRecencyCompletionSkipsTimeAndSessions() {
        val hindiHit = song("a1", "Hindi Singer", "Dil Track")
        val englishOld = song("b1", "English Band", "Bright Lights")
        val skipped = song("c1", "Skip Act", "Skipped Song")
        val events = listOf(
            record(hindiHit, now - 2 * TasteEngine.DAY_MS, hourOfDay = 22, sessionId = 7L),
            record(hindiHit, now - 3 * TasteEngine.DAY_MS, hourOfDay = 22, sessionId = 7L, isReplay = true),
            record(englishOld, now - 60 * TasteEngine.DAY_MS, hourOfDay = 14, sessionId = 3L),
            record(skipped, now - 1 * TasteEngine.DAY_MS, playTimeMs = 2_000L, outcome = ListenOutcome.InstantSkip, sessionId = 8L),
        )

        val snapshot = TasteEngine.snapshot(Listening(), events, nowMs = now, hourOfDay = 22)
        val hindiWeight = snapshot.artistWeights["hindi singer"] ?: 0.0
        val englishWeight = snapshot.artistWeights["english band"] ?: 0.0
        assertTrue(hindiWeight > englishWeight, "Recent completed plays must outweigh old plays ($hindiWeight vs $englishWeight)")
        assertNull(snapshot.artistWeights["skip act"], "Instant skips must not create positive artist affinity")
        assertTrue((snapshot.skipArtistPenalties["skip act"] ?: 0.0) > 0.0)
        assertTrue((snapshot.skipTrackPenalties["YouTube:c1"] ?: 0.0) > 0.0)
        assertEquals(3, snapshot.totalPlays, "Only positive plays count as plays")
        assertTrue(snapshot.hourListeningMs[22] > snapshot.hourListeningMs[14])
        assertTrue(snapshot.nightShare > 0.2, "Night listening share should be learned, got ${snapshot.nightShare}")
        assertEquals(setOf("a1"), snapshot.sessionEvents.map { it.track.id }.toSet(), "Latest session only")
        assertTrue(snapshot.sessionEvents.all { it.sessionId == 7L })
        assertTrue(snapshot.recentTrackKeys.first() == "YouTube:a1" || snapshot.recentTrackKeys.contains("YouTube:a1"))
        assertTrue(MusicLanguage.Hindi in snapshot.topLanguages)
        assertTrue(snapshot.isKnownArtist(hindiHit))
        assertFalse(snapshot.isKnownArtist(song("new", "Fresh Face")))

        // Pause history ignores plays, skips, sessions and search hints while keeping explicit data.
        val pausedListening = Listening(
            favourites = listOf(hindiHit),
            searchHistory = listOf("Diljit Dosanjh"),
            pauseHistory = true,
            preferredGenres = setOf("Punjabi"),
        )
        val paused = TasteEngine.snapshot(pausedListening, events, nowMs = now, hourOfDay = 22)
        assertEquals(0, paused.totalPlays)
        assertTrue(paused.sessionEvents.isEmpty())
        assertTrue(paused.recentTrackKeys.isEmpty())
        assertTrue(paused.skipTrackPenalties.isEmpty())
        assertEquals(0L, paused.hourListeningMs.sum())
        assertTrue((paused.genreWeights[MusicGenre.Punjabi] ?: 0.0) >= 3.0, "Explicit genre preference applies when paused")
        assertTrue((paused.artistWeights["hindi singer"] ?: 0.0) > 0.0, "Favourites still count when paused")
    }

    @Test fun explicitPreferencesBootstrapColdStartAndPlaylistsAddSoftSignals() {
        val cold = TasteEngine.snapshot(
            Listening(preferredLanguages = setOf("Hindi", "Punjabi"), preferredGenres = setOf("Bollywood")),
            emptyList(),
            nowMs = now,
        )
        assertTrue(cold.isColdStart)
        assertTrue((cold.languageWeights[MusicLanguage.Hindi] ?: 0.0) >= 3.0)
        assertTrue((cold.genreWeights[MusicGenre.Bollywood] ?: 0.0) >= 3.0)
        assertTrue(cold.genreMatch(song("x", "Arijit Singh", "Tum Hi Ho")) > 0.5)

        val playlistTrack = song("pl1", "Indie Band", "Indie Song", provider = "Spotify")
        val listening = Listening(
            playlists = listOf(Playlist("Punjabi Road Trip", listOf(playlistTrack), description = "Bhangra drive")),
        )
        val snapshot = TasteEngine.snapshot(listening, emptyList(), nowMs = now)
        assertTrue((snapshot.genreWeights[MusicGenre.Punjabi] ?: 0.0) > 0.0, "Playlist name should hint genre")
        assertTrue((snapshot.artistWeights["indie band"] ?: 0.0) > 0.0)
        assertEquals(1, snapshot.trackSignals["Spotify:pl1"]?.playlistAdds)
    }

    @Test fun adventureLevelChangesNoveltyShareInRanking() {
        val knownTrack = song("k1", "Known Artist", "Known Song")
        val events = listOf(
            record(knownTrack, now - hour, hourOfDay = 18),
            record(knownTrack, now - 2 * hour, hourOfDay = 18, isReplay = true),
            record(song("k2", "Known Two", "Known Two Song"), now - 3 * hour, hourOfDay = 18),
            record(song("k3", "Known Three", "Known Three Song"), now - 4 * hour, hourOfDay = 18),
            record(song("k4", "Known Four", "Known Four Song"), now - 5 * hour, hourOfDay = 18),
        )
        val candidates = buildList {
            add(knownTrack)
            (1..2).forEach { add(song("k-fam-$it", "Known Artist", "Familiar $it")) }
            (1..2).forEach { add(song("k-two-$it", "Known Two", "Familiar Two $it")) }
            (1..2).forEach { add(song("k-three-$it", "Known Three", "Familiar Three $it")) }
            (1..2).forEach { add(song("k-four-$it", "Known Four", "Familiar Four $it")) }
            (1..8).forEach { add(song("n-$it", "New Artist $it", "Fresh $it")) }
        }
        val snapshot = TasteEngine.snapshot(Listening(), events, nowMs = now, hourOfDay = 18)
        val request = SectionRequest(SmartSection.MadeForYou, "made_for_you", "Made for You", "", queries = emptyList())

        fun novelCount(level: AdventureLevel): Int = SmartSectionPlanner.rank(
            request = request,
            candidates = candidates,
            snapshot = snapshot,
            listening = Listening(adventure = level),
            nowMs = now,
            hourOfDay = 18,
            limit = 6,
        ).count { it.track.id.startsWith("n-") }

        val comfort = novelCount(AdventureLevel.Comfort)
        val balanced = novelCount(AdventureLevel.Balanced)
        val explore = novelCount(AdventureLevel.Explore)
        assertTrue(explore > comfort, "Explore must show more new artists than Comfort ($explore vs $comfort)")
        assertTrue(explore >= 3, "Explore target is ~65% unfamiliar, got $explore")
        assertTrue(comfort <= 2, "Comfort target is ~15% unfamiliar, got $comfort")
        assertTrue(balanced >= comfort && balanced <= explore)
    }

    @Test fun requestsSkipEmptySectionsAndStayNeutralForNewListeners() {
        val cold = TasteEngine.snapshot(Listening(), emptyList(), nowMs = now, hourOfDay = 12)
        val requests = SmartSectionPlanner.requests(cold, Listening(), nowMs = now, hourOfDay = 12)
        val kinds = requests.map { it.kind }
        assertTrue(SmartSection.MadeForYou in kinds)
        assertTrue(SmartSection.DiscoverWeekly in kinds)
        assertTrue(SmartSection.OnRepeat !in kinds)
        assertTrue(SmartSection.Rediscover !in kinds)
        assertTrue(SmartSection.HiddenGems !in kinds)
        assertTrue(SmartSection.BecauseYouPlayed !in kinds)
        assertTrue(SmartSection.FreshReleases !in kinds)
        assertTrue(SmartSection.YourDailyMix !in kinds, "No language or genre basis yet")
        assertTrue(SmartSection.ContinueTheVibe !in kinds)
        val text = requests.flatMap { it.queries }.joinToString(" ").lowercase()
        for (term in listOf("bollywood", "hindi", "punjabi", "india", "desi")) {
            assertFalse(term in text, "Cold-start sections must stay region-neutral, found '$term' in '$text'")
        }
    }

    @Test fun historySectionsRankLocalTracksWithReasons() {
        val repeatSong = song("r1", "Repeat Artist", "Repeat Song")
        val rediscoverSong = song("o1", "Old Favourite", "Old Gem")
        val nightSong = song("n1", "Night Artist", "Midnight Song")
        val gemSong = song("g1", "Small Artist", "Quiet Gem")
        val events = listOf(
            record(repeatSong, now - hour, hourOfDay = 15, sessionId = 2L),
            record(repeatSong, now - 2 * hour, hourOfDay = 15, sessionId = 2L),
            record(rediscoverSong, now - 45 * TasteEngine.DAY_MS, hourOfDay = 12, sessionId = 1L),
            record(nightSong, now - 2 * TasteEngine.DAY_MS, hourOfDay = 23, sessionId = 3L),
            record(gemSong, now - 3 * TasteEngine.DAY_MS, hourOfDay = 11, sessionId = 4L),
        )
        val listening = Listening(favourites = listOf(rediscoverSong))
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 23)
        val requests = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = 23).associateBy { it.kind }

        val repeat = requests.getValue(SmartSection.OnRepeat)
        assertTrue(repeat.localOnly)
        val repeatCards = SmartSectionPlanner.rankLocal(repeat, snapshot, listening, now, 23)
        assertEquals(listOf("r1"), repeatCards.map { it.track.id })
        assertTrue(repeatCards.first().reason.contains("Played 2 times"), repeatCards.first().reason)

        val rediscover = requests.getValue(SmartSection.Rediscover)
        assertTrue(rediscover.localOnly)
        val rediscoverCards = SmartSectionPlanner.rankLocal(rediscover, snapshot, listening, now, 23)
        assertTrue(rediscoverCards.any { it.track.id == "o1" && it.reason.contains("not played in 45 days") }, rediscoverCards.map { it.reason }.toString())

        val lateNight = requests.getValue(SmartSection.LateNight)
        assertTrue(lateNight.localOnly)
        val nightCards = SmartSectionPlanner.rankLocal(lateNight, snapshot, listening, now, 23)
        assertEquals(listOf("n1"), nightCards.map { it.track.id })
        assertEquals("A late night favourite", nightCards.first().reason)

        val gems = requests.getValue(SmartSection.HiddenGems)
        assertTrue(gems.localOnly)
        val gemCards = SmartSectionPlanner.rankLocal(gems, snapshot, listening, now, 23)
        assertTrue(gemCards.any { it.track.id == "g1" && it.reason.contains("Hidden gem from Small Artist") }, gemCards.map { it.reason }.toString())
    }

    @Test fun becauseYouPlayedExplainsAndFreshReleasesStayOnFavouriteArtists() {
        val seed = song("fav1", "Arijit Singh", "Tum Hi Ho")
        val similar = song("sim1", "Shreya Ghoshal", "Sun Raha Hai")
        val unrelated = song("unrel", "Some Metal Band", "Loud Noise")
        val listening = Listening(
            favourites = listOf(seed),
            preferredGenres = setOf("Bollywood"),
        )
        val events = listOf(record(seed, now - 3 * hour, hourOfDay = 18))
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 18)
        val requests = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = 18).associateBy { it.kind }

        val because = requests.getValue(SmartSection.BecauseYouPlayed)
        assertTrue(because.title.startsWith("Because you played "), because.title)
        assertTrue(because.queries.any { it.contains("Arijit Singh") })
        val cards = SmartSectionPlanner.rank(because, listOf(seed, similar, unrelated), snapshot, listening, now, 18)
        assertFalse(cards.any { it.track.id == "fav1" }, "Seed track must not be recommended back")
        val simCard = cards.first { it.track.id == "sim1" }
        assertTrue(simCard.reason.contains("Because you played"), simCard.reason)
        assertTrue(cards.indexOfFirst { it.track.id == "sim1" } < cards.indexOfFirst { it.track.id == "unrel" })

        val fresh = requests.getValue(SmartSection.FreshReleases)
        val year = TasteEngine.yearFor(now)
        assertTrue(fresh.queries.any { it.contains("Arijit Singh") && it.contains(year.toString()) }, fresh.queries.toString())
        val freshCards = SmartSectionPlanner.rank(
            fresh,
            listOf(seed, similar, unrelated),
            snapshot,
            listening,
            now,
            18,
        )
        assertTrue(freshCards.all { it.track.artist.name == "Arijit Singh" }, "Fresh Releases only uses favourite artists")
        assertEquals("New from Arijit Singh", freshCards.first().reason)
    }

    @Test fun dailyMixesUsePreferencesAndDetectedIndianTasteOnlyWhenPresent() {
        val punjabi = song("p1", "Diljit Dosanjh", "Proper Patola")
        val events = listOf(
            record(punjabi, now - hour, hourOfDay = 17),
            record(punjabi, now - 2 * hour, hourOfDay = 17),
        )
        val detectedListening = Listening()
        val detected = TasteEngine.snapshot(detectedListening, events, nowMs = now, hourOfDay = 17)
        val detectedRequests = SmartSectionPlanner.requests(detected, detectedListening, nowMs = now, hourOfDay = 17)
        val detectedMixes = detectedRequests.filter { it.kind == SmartSection.YourDailyMix }
        assertTrue(detectedMixes.any { it.title == "Punjabi Daily Mix" }, detectedMixes.map { it.title }.toString())
        assertTrue(detectedMixes.first { it.title == "Punjabi Daily Mix" }.queries.any { it.contains("punjabi") })

        val preferred = Listening(
            preferredLanguages = setOf("Punjabi", "Hindi"),
            preferredGenres = setOf("Punjabi", "Bollywood"),
        )
        val cold = TasteEngine.snapshot(preferred, emptyList(), nowMs = now)
        val mixRequests = SmartSectionPlanner.requests(cold, preferred, nowMs = now, hourOfDay = 17)
            .filter { it.kind == SmartSection.YourDailyMix }
        assertEquals(3, mixRequests.size)
        assertTrue(mixRequests.any { it.title == "Punjabi Daily Mix" })
        assertTrue(mixRequests.any { it.title == "Bollywood Daily Mix" })
        assertTrue(mixRequests.any { it.title == "Hindi Daily Mix" })

        val mix = mixRequests.first { it.title == "Punjabi Daily Mix" }
        val englishSong = song("e1", "Ed Sheeran", "Shape of You")
        val punjabiSong = song("p2", "Karan Aujla", "Tauba Tauba")
        val cards = SmartSectionPlanner.rank(mix, listOf(englishSong, punjabiSong), cold, preferred, now, 17)
        assertEquals("p2", cards.first().track.id)
        assertTrue(cards.first().reason.contains("Punjabi"), cards.first().reason)
    }

    @Test fun discoverWeeklyRotatesByWeekAndContinueTheVibeExcludesSessionTracks() {
        val cold = TasteEngine.snapshot(Listening(), emptyList(), nowMs = now, hourOfDay = 12)
        val week1 = SmartSectionPlanner.requests(cold, Listening(), nowMs = 100L * 7L * TasteEngine.DAY_MS, hourOfDay = 12)
            .first { it.kind == SmartSection.DiscoverWeekly }
        val week2 = SmartSectionPlanner.requests(cold, Listening(), nowMs = 101L * 7L * TasteEngine.DAY_MS, hourOfDay = 12)
            .first { it.kind == SmartSection.DiscoverWeekly }
        assertNotEquals(week1.queries, week2.queries, "Discover Weekly queries should rotate weekly")

        val first = song("s1", "Session Band", "First Song")
        val second = song("s2", "Session Band", "Second Song")
        val next = song("s3", "Similar Band", "Next Song")
        val events = listOf(
            record(first, now - 40 * 60_000L, hourOfDay = 20, sessionId = 11L),
            record(second, now - 35 * 60_000L, hourOfDay = 20, sessionId = 11L),
        )
        val listening = Listening()
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 20)
        val vibe = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = 20)
            .first { it.kind == SmartSection.ContinueTheVibe }
        assertEquals(listOf("s2", "s1"), vibe.seeds.map { it.id })
        val cards = SmartSectionPlanner.rank(vibe, listOf(first, second, next), snapshot, listening, now, 20)
        assertEquals(listOf("s3"), cards.map { it.track.id }, "Session tracks are not repeated in Continue the Vibe")
        assertTrue(cards.first().reason.startsWith("Continues "))
    }

    @Test fun hiddenFeedbackIsRespectedAcrossSections() {
        val good = song("ok1", "Good Artist", "Good Song")
        val hiddenTrack = song("h1", "Good Artist", "Hidden Song")
        val hiddenArtistTrack = song("h2", "Blocked Band", "Other Song")
        val listening = Listening()
            .hideTrack(hiddenTrack)
            .hideArtist("Blocked Band")
            .copy(preferredGenres = setOf("Pop"))
        val events = listOf(
            record(good, now - hour),
            record(hiddenArtistTrack, now - 2 * hour),
        )
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 18)
        val request = SectionRequest(SmartSection.MadeForYou, "made_for_you", "Made for You", "")
        val cards = SmartSectionPlanner.rank(
            request,
            listOf(good, hiddenTrack, hiddenArtistTrack),
            snapshot,
            listening,
            now,
            18,
        )
        assertEquals(listOf("ok1"), cards.map { it.track.id })
    }

    @Test fun onDeviceRankerLearnsFromFeedbackAndPersists() {
        val good = goodFeatures()
        val bad = badFeatures()
        assertFalse(OnDeviceRanker.untrained.isTrained)
        assertEquals(0.0, OnDeviceRanker.untrained.adjustment(good))

        var ranker = OnDeviceRanker.untrained
        repeat(20) {
            ranker = ranker.trainOne(good, 1.0)
            ranker = ranker.trainOne(bad, 0.0)
        }
        assertTrue(ranker.isTrained)
        assertTrue(ranker.samples == 40)
        assertTrue(ranker.predict(good) > 0.6, "Good features should predict engagement: ${ranker.predict(good)}")
        assertTrue(ranker.predict(bad) < 0.4, "Bad features should predict skip: ${ranker.predict(bad)}")
        assertTrue(ranker.adjustment(good) > ranker.adjustment(bad))

        val restored = OnDeviceRanker.fromState(ranker.toState())
        assertEquals(ranker.samples, restored.samples)
        assertEquals(ranker.predict(good), restored.predict(good), 1e-9)
        assertEquals(ranker.weight(0), restored.weight(0), 1e-9)

        // A corrupted or short state falls back to the safe untrained model.
        val broken = OnDeviceRanker.fromState(RankerState(weights = listOf(1.0), bias = 99.0, samples = 500))
        assertFalse(broken.isTrained)
        assertEquals(0.0, broken.adjustment(good))
        val nonFinite = OnDeviceRanker.fromState(
            RankerState(weights = List(OnDeviceRanker.FEATURE_COUNT) { Double.NaN }, bias = Double.POSITIVE_INFINITY, samples = 30),
        )
        assertTrue(nonFinite.predict(good).isFinite(), "Non-finite state must be sanitized")
    }

    @Test fun feedbackUpdatesQualityMetricsAndTrainsRanker() {
        val good = goodFeatures()
        val bad = badFeatures()
        var state = RecommendationTasteState()
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Impression, good, false)
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Play, good, false)
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Complete, good, true)
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Skip, bad, false)
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Repeat, good, true)
        state = RecommendationFeedback.apply(state, "made_for_you", RecommendationFeedbackKind.Save, good, true)
        state = RecommendationFeedback.apply(state, "discover_weekly", RecommendationFeedbackKind.NotForMe, bad, false)

        assertEquals(1, state.quality.overall.impressions)
        assertEquals(1, state.quality.overall.plays)
        assertEquals(1, state.quality.overall.completions)
        assertEquals(1, state.quality.overall.skips)
        assertEquals(1, state.quality.overall.repeats)
        assertEquals(1, state.quality.overall.saves)
        assertEquals(1, state.quality.overall.notForMe)
        assertEquals(1.0, state.quality.section("made_for_you").completionRate)
        assertEquals(1.0, state.quality.section("made_for_you").skipRate)
        assertEquals(1, state.quality.section("discover_weekly").notForMe)
        // Trainable events: Complete, Skip, Repeat, Save, NotForMe = 5 (Play/Impression do not train).
        assertEquals(5, state.ranker.samples)
        assertTrue(state.quality.summaryLine().contains("Completion 100%"))

        assertEquals(RecommendationFeedbackKind.Skip, RecommendationFeedback.kindFor(ListenOutcome.EarlySkip, false))
        assertEquals(RecommendationFeedbackKind.Repeat, RecommendationFeedback.kindFor(ListenOutcome.Complete, true))
        assertEquals(RecommendationFeedbackKind.Complete, RecommendationFeedback.kindFor(ListenOutcome.Substantial, false))
        assertNull(RecommendationFeedback.kindFor(ListenOutcome.Partial, false))
        assertTrue(RecommendationFeedback.goodOutcome(RecommendationFeedbackKind.Complete))
        assertFalse(RecommendationFeedback.goodOutcome(RecommendationFeedbackKind.Skip))
    }

    @Test fun recommendationStoresRoundTripOnDisk() {
        val dir = Files.createTempDirectory("orphic-recs").toFile()
        try {
            val store = RecommendationTasteStore(File(dir, "taste.json"))
            assertEquals(RecommendationTasteState(), store.load())
            val good = goodFeatures()
            val updated = store.update { state ->
                RecommendationFeedback.apply(state, "on_repeat", RecommendationFeedbackKind.Complete, good, true)
            }
            assertEquals(1, updated.quality.overall.completions)
            val loaded = store.load()
            assertEquals(updated, loaded)

            // Corrupt file is discarded, not trusted.
            File(dir, "taste.json").writeText("{not-json")
            assertEquals(RecommendationTasteState(), store.load())

            val cache = ForYouCache(File(dir, "for_you.json"))
            assertNull(cache.load())
            val sections = listOf(
                RecommendationSection(
                    id = "made_for_you",
                    kind = SmartSection.MadeForYou,
                    title = "Made for You",
                    cards = listOf(RecommendationCard(song("c1", "Artist"), "made_for_you", "Made for You", "Picked from your taste")),
                ),
            )
            cache.save(sections, nowMs = now, adventure = "Balanced")
            val cached = cache.load()
            assertNotNull(cached)
            assertEquals(1, cached.sections.size)
            assertEquals("c1", cached.sections.first().cards.first().track.id)
            assertEquals(TasteEngine.dayKey(now), cached.dayKey)
            cache.clear()
            assertNull(cache.load())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun oldBackupsWithoutRecommendationFieldsStillRestore() {
        val store = ListeningStore(File("unused"))
        val song = song("b1", "Artist", "Song")
        val listening = Listening(
            favourites = listOf(song),
            adventure = AdventureLevel.Explore,
            preferredGenres = setOf("Bollywood"),
        )
        val encoded = store.encodeBackup(listening, exportedAtMs = 1_700_000_000L)
        val json = Json { encodeDefaults = true; prettyPrint = false }
        val root = json.parseToJsonElement(encoded).jsonObject
        val library = root["library"]!!.jsonObject
        val oldLibrary = JsonObject(library.filterKeys { it !in setOf("adventure", "preferredLanguages", "preferredGenres") })
        val oldRoot = JsonObject(root + ("library" to oldLibrary))
        val restored = store.decodeBackup(oldRoot.toString()).getOrThrow()
        assertEquals(AdventureLevel.Balanced, restored.library.adventure, "Missing adventure field uses the safe default")
        assertEquals(emptySet(), restored.library.preferredLanguages)
        assertEquals(listOf("b1"), restored.library.favourites.map { it.id })

        // A full new backup keeps every preference.
        assertEquals(AdventureLevel.Explore, store.decodeBackup(encoded).getOrThrow().library.adventure)

        // Unknown preference keys are rejected instead of silently overwriting taste.
        val bad = encoded.replace("\"preferredGenres\":[\"Bollywood\"]", "\"preferredGenres\":[\"Martian Jazz\"]")
        assertTrue(store.decodeBackup(bad).isFailure)
        val badLanguage = encoded.replace("\"preferredLanguages\":[]", "\"preferredLanguages\":[\"Klingon\"]")
        assertTrue(store.decodeBackup(badLanguage).isFailure)
    }

    @Test fun oneRecommendedPlayHasOneTerminalOutcome() {
        val active = RecommendationPlayState()

        // The 10s insert can carry an early-skip label while listening continues. It must not count as a skip.
        val inserted = RecommendationOutcomeTracker.decide(
            active, ListenOutcome.EarlySkip, isReplay = false, fromInsert = true, playTimeMs = 10_000L,
        )
        assertTrue(inserted.kinds.isEmpty(), "Engaged insert must not record feedback")
        assertEquals(active, inserted.state)

        // The same play then completes: it counts as a completion and never as a skip.
        val substantial = RecommendationOutcomeTracker.decide(inserted.state, ListenOutcome.Substantial, isReplay = false)
        assertEquals(listOf(RecommendationFeedbackKind.Complete), substantial.kinds)
        val completed = RecommendationOutcomeTracker.decide(substantial.state, ListenOutcome.Complete, isReplay = false)
        assertTrue(completed.kinds.isEmpty(), "A second completion must not count twice")

        // A later skip on the same track key can't turn a completed play into a skip.
        val lateSkip = RecommendationOutcomeTracker.decide(completed.state, ListenOutcome.EarlySkip, isReplay = false)
        assertTrue(lateSkip.kinds.isEmpty())
        assertEquals(completed.state, lateSkip.state)

        // Partial listens stay open, and stay silent.
        val partial = RecommendationOutcomeTracker.decide(active, ListenOutcome.Partial, isReplay = false)
        assertTrue(partial.kinds.isEmpty())
        assertEquals(active, partial.state)

        // A quick skip before the engaged threshold is a real skip.
        val quickSkip = RecommendationOutcomeTracker.decide(
            active, ListenOutcome.EarlySkip, isReplay = false, fromInsert = true, playTimeMs = 4_000L,
        )
        assertEquals(listOf(RecommendationFeedbackKind.Skip), quickSkip.kinds)
        // A skipped play can't also complete or repeat.
        val afterSkip = RecommendationOutcomeTracker.decide(quickSkip.state, ListenOutcome.Substantial, isReplay = true)
        assertTrue(afterSkip.kinds.isEmpty())
        assertEquals(quickSkip.state, afterSkip.state)

        // Replays count once, after a completion, and stay complete-only afterwards.
        val replay = RecommendationOutcomeTracker.decide(completed.state, ListenOutcome.Substantial, isReplay = true)
        assertEquals(listOf(RecommendationFeedbackKind.Repeat), replay.kinds)
        val again = RecommendationOutcomeTracker.decide(replay.state, ListenOutcome.Complete, isReplay = true)
        assertTrue(again.kinds.isEmpty())
        assertEquals(RecommendationPlayStage.Completed, replay.state.stage)
        assertTrue(replay.state.repeated)

        // A track change closes an open play, so a later queue play cannot credit its completion.
        val closed = RecommendationOutcomeTracker.close(active)
        assertEquals(RecommendationPlayStage.Closed, closed.stage)
        val lateComplete = RecommendationOutcomeTracker.decide(closed, ListenOutcome.Substantial, isReplay = false)
        assertTrue(lateComplete.kinds.isEmpty(), "A closed play must not credit a later completion")
        val lateReplay = RecommendationOutcomeTracker.decide(closed, ListenOutcome.Complete, isReplay = true)
        assertTrue(lateReplay.kinds.isEmpty(), "A closed play must not credit a later repeat")
        assertTrue(RecommendationOutcomeTracker.decide(closed, ListenOutcome.EarlySkip, isReplay = false).kinds.isEmpty())
        // Closing an already finished play keeps its terminal state.
        assertEquals(completed.state, RecommendationOutcomeTracker.close(completed.state))
        assertEquals(quickSkip.state, RecommendationOutcomeTracker.close(quickSkip.state))
    }

    @Test fun forgottenFavouritesResurfaceWithoutRecentListening() {
        val oldGem = song("old", "Old Band", "Old Gem")
        val fresh = song("fresh", "Fresh Act", "Fresh Song")
        val events = listOf(
            record(oldGem, now - 45 * TasteEngine.DAY_MS, sessionId = 1L),
            record(oldGem, now - 46 * TasteEngine.DAY_MS, sessionId = 1L),
            record(fresh, now - hour, sessionId = 2L),
        )
        val listening = Listening()
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 14)
        assertTrue("YouTube:old" in snapshot.forgottenKeys, "Heavy past listening with no recent plays is forgotten")
        assertFalse("YouTube:fresh" in snapshot.forgottenKeys)

        val rediscover = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = 14)
            .first { it.kind == SmartSection.Rediscover }
        assertTrue(rediscover.seeds.any { it.id == "old" }, "A forgotten favourite returns to Rediscover")
        val card = SmartSectionPlanner.rankLocal(rediscover, snapshot, listening, now, 14)
            .first { it.track.id == "old" }
        assertTrue(card.reason.contains("You played this a lot before"), card.reason)

        // Recent heavy listening is not forgotten.
        val recentHeavy = listOf(
            record(oldGem, now - hour, sessionId = 3L),
            record(oldGem, now - 2 * hour, sessionId = 3L),
        )
        val recentSnapshot = TasteEngine.snapshot(Listening(), recentHeavy, nowMs = now, hourOfDay = 14)
        assertFalse("YouTube:old" in recentSnapshot.forgottenKeys)
    }

    @Test fun sessionTransitionsAndCoArtistSimilarityLiftRelatedTracks() {
        val a = song("a1", "Band A", "Song A")
        val b = song("b1", "Band B", "Song B")
        val unrelated = song("c1", "Band C", "Song C")
        val events = listOf(
            record(a, now - 20 * TasteEngine.DAY_MS, sessionId = 4L),
            record(b, now - 20 * TasteEngine.DAY_MS + 4 * 60_000L, sessionId = 4L),
            record(a, now - 30 * 60_000L, sessionId = 5L),
        )
        val listening = Listening()
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 14)
        assertTrue(snapshot.sessionTransitionScore(b) > snapshot.sessionTransitionScore(unrelated))
        val vibe = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = 14)
            .first { it.kind == SmartSection.ContinueTheVibe }
        val cards = SmartSectionPlanner.rank(vibe, listOf(a, b, unrelated), snapshot, listening, now, 14)
        assertEquals(listOf("b1", "c1"), cards.map { it.track.id }, "The track that followed earlier comes first")

        // Artists saved together in a playlist are similar even without network calls.
        val seed = song("x1", "Artist X", "X Song")
        val co = song("y1", "Artist Y", "Y Song")
        val playlistListening = Listening(playlists = listOf(Playlist("Evening Mix", listOf(seed, co))))
        val playlistSnapshot = TasteEngine.snapshot(
            playlistListening,
            listOf(record(seed, now - hour, sessionId = 9L)),
            nowMs = now,
            hourOfDay = 14,
        )
        assertEquals("Artist Y", playlistSnapshot.neighborArtists("Artist X").firstOrNull())
        assertTrue(playlistSnapshot.similarArtistAffinity("Artist Y") > 0.0)
        assertEquals(0.0, playlistSnapshot.similarArtistAffinity("Artist Z"))
        val request = SectionRequest(SmartSection.MadeForYou, "made_for_you", "Made for You", "")
        val yTrack = song("y2", "Artist Y", "Y New Song")
        val zTrack = song("z2", "Artist Z", "Z New Song")
        val ranked = SmartSectionPlanner.rank(request, listOf(zTrack, yTrack), playlistSnapshot, playlistListening, now, 14)
        assertEquals("y2", ranked.first().track.id, "The co-occurring artist comes first")
    }

    @Test fun rankingRewardsDiversityAndNarrowsExplorationWhenSkipsAreHigh() {
        val played = song("k0", "Known Artist", "Played Song")
        val events = listOf(record(played, now - hour, hourOfDay = 18))
        val snapshot = TasteEngine.snapshot(Listening(), events, nowMs = now, hourOfDay = 18)
        val request = SectionRequest(SmartSection.MadeForYou, "made_for_you", "Made for You", "")
        val candidates = buildList {
            add(played)
            (1..3).forEach { add(song("f-$it", "Known Artist", "Familiar $it")) }
            (1..6).forEach { add(song("n-$it", "New Artist $it", "Fresh $it")) }
        }
        val balanced = Listening(adventure = AdventureLevel.Balanced)

        val diverse = SmartSectionPlanner.rank(request, candidates, snapshot, balanced, now, 18, limit = 3)
        assertEquals(3, diverse.map { it.track.artist.name }.distinct().size, "Top 3 should not repeat one artist")

        val neutral = SmartSectionPlanner.rank(request, candidates, snapshot, balanced, now, 18, limit = 5)
        val heavySkips = RecommendationQuality(overall = QualityCounters(plays = 12, skips = 12))
        val cautious = SmartSectionPlanner.rank(
            request, candidates, snapshot, balanced, now, 18, limit = 5, quality = heavySkips,
        )
        assertTrue(neutral.first().track.id.startsWith("n-"), "Normal exploration puts a new artist first: ${neutral.first().track.id}")
        assertTrue(cautious.first().track.id.startsWith("f-"), "High skip rate favours familiar artists first: ${cautious.first().track.id}")
        assertTrue(
            cautious.count { it.track.id.startsWith("n-") } < neutral.count { it.track.id.startsWith("n-") },
            "High skip rate shows fewer new artists",
        )
    }

    @Test fun rankerFeaturesIncludeTransitionSimilarityAndForgottenSignals() {
        val played = song("a1", "Band A", "Song A")
        val next = song("b1", "Band B", "Song B")
        val listening = Listening(playlists = listOf(Playlist("Mix", listOf(played, next))))
        val events = listOf(
            record(played, now - 20 * TasteEngine.DAY_MS, sessionId = 4L),
            record(next, now - 20 * TasteEngine.DAY_MS + 4 * 60_000L, sessionId = 4L),
            record(played, now - 30 * 60_000L, sessionId = 5L),
        )
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = 20)
        val features = RankerFeatures.extract(next, snapshot, listening, 20)
        assertEquals(OnDeviceRanker.FEATURE_COUNT, features.size)
        assertEquals(1.0, features[13], 1e-9, "Session transition feature")
        assertTrue(features[14] > 0.0, "Co-artist similarity feature")
        assertTrue(snapshot.dayPartListeningMs[TasteEngine.dayPart(14)] > 0L)
        assertEquals(1.0, snapshot.dayPartAffinity(14), 1e-9, "Afternoon share covers the session at hour 14")
        assertTrue(snapshot.weekendShare in 0.0..1.0)
        assertTrue(snapshot.weekendAffinity(now) in 0.0..1.0)

        // A persisted ranker with the old 13-feature layout falls back to the safe untrained model.
        val old = OnDeviceRanker.fromState(RankerState(weights = List(13) { 0.1 }, bias = 0.0, samples = 40))
        assertFalse(old.isTrained)
    }

    @Test fun firstEngagedListenPersonalizesWithoutCountingAProvisionalSkip() {
        val seed = song("a", "Nova", "City Lights")
        val next = song("b", "Nova", "Clouds")
        val hidden = song("h", "Echo")
        val skipped = song("s", "Nova")
        val pending = record(seed, now - 100, 10_000, outcome = ListenOutcome.EarlySkip)
        val rejection = record(skipped, now - hour, 2_000, outcome = ListenOutcome.InstantSkip)
        val history = SessionPicks.settled(listOf(pending, rejection), pending)
        assertEquals(listOf(rejection), history)
        val saved = Listening().hideTrack(hidden)
        val snapshot = TasteEngine.snapshot(saved, history, now, 14)
        val related = listOf(seed, skipped, hidden, song("copy", "Nova", "City Lights (Live)"),
            song("meta", "Nova", provider = "Catalogue", availability = Availability.MetadataOnly))
        fun row(state: Listening) = SessionPicks.build(seed, related, listOf(next), state, snapshot, RecommendationTasteState())
        val live = assertNotNull(row(saved))
        assertEquals(listOf(next), live.cards.map { it.track })
        assertNull(row(saved.copy(pauseHistory = true)))
        assertTrue(SmartSectionPlanner.requests(snapshot, saved, now, 14).none { skipped in it.seeds })
        assertEquals(listOf(live), SessionPicks.distinctRows(listOf(live, live.copy(id = "other"))))
        assertTrue(snapshot.coolingDown(skipped))
        val replay = TasteEngine.snapshot(saved, listOf(record(skipped, now), rejection), now, 14)
        assertFalse(replay.coolingDown(skipped))
    }

    @Test fun firstFeedbackAlreadyChangesTheRanker() {
        val x = goodFeatures()
        val positive = OnDeviceRanker.untrained.trainOne(x, 1.0).adjustment(x)
        val negative = OnDeviceRanker.untrained.trainOne(x, 0.0).adjustment(x)
        assertTrue(positive > 0 && negative < 0)
        assertTrue(positive <= OnDeviceRanker.LEARNED_ADJUSTMENT / OnDeviceRanker.MIN_SAMPLES)
    }
}
