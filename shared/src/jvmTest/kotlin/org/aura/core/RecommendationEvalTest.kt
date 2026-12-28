package org.aura.core

import java.util.Locale
import kotlin.math.ln
import kotlin.test.*

/**
 * Deterministic offline evaluation harness for Orphic's recommendation engine.
 * Establishes a repeatable Phase 1 baseline across relevance, diversity, novelty,
 * skip suppression, and artist-cap compliance.
 */
class RecommendationEvalTest {
    private fun song(id: String, artist: String, title: String = "Track $id", provider: String = "YouTube") =
        Track(
            id = id,
            provider = provider,
            title = title,
            artist = Artist(artist),
            artwork = "https://art/$id",
            durationMs = 200_000L,
            availability = Availability.Stream,
        )

    private fun hitRateAtK(ranked: List<Track>, relevantIds: Set<String>, k: Int): Double =
        if (ranked.take(k).any { it.id in relevantIds }) 1.0 else 0.0

    private fun ndcgAtK(ranked: List<Track>, relevantIds: Set<String>, k: Int): Double {
        if (relevantIds.isEmpty()) return 0.0
        var dcg = 0.0
        ranked.take(k).forEachIndexed { idx, track ->
            if (track.id in relevantIds) dcg += 1.0 / (ln(idx + 2.0) / ln(2.0))
        }
        val idealHits = minOf(k, relevantIds.size)
        var idcg = 0.0
        for (i in 0 until idealHits) idcg += 1.0 / (ln(i + 2.0) / ln(2.0))
        return if (idcg == 0.0) 0.0 else dcg / idcg
    }

    private fun artistDiversity(ranked: List<Track>): Double {
        if (ranked.size <= 1) return 1.0
        var pairs = 0
        var diff = 0
        for (i in ranked.indices) {
            for (j in i + 1 until ranked.size) {
                pairs++
                if (RecommendationEngine.primaryArtistKey(ranked[i].artist.name) !=
                    RecommendationEngine.primaryArtistKey(ranked[j].artist.name)
                ) diff++
            }
        }
        return diff.toDouble() / pairs
    }

    private fun novelty(ranked: List<Track>, seenIds: Set<String>): Double =
        if (ranked.isEmpty()) 0.0 else ranked.count { it.id !in seenIds }.toDouble() / ranked.size

    private fun artistCapViolations(ranked: List<Track>, maxPerArtist: Int): Int =
        ranked.groupingBy { RecommendationEngine.primaryArtistKey(it.artist.name) }
            .eachCount()
            .count { (artist, count) -> artist.isNotEmpty() && count > maxPerArtist }

    @Test fun phase1OfflineBaselineMeetsQualityAndSkipSuppressionFloors() {
        val now = 120L * 24L * 60L * 60L * 1000L
        val hour = 60L * 60L * 1000L

        // Scenario 1: Global cold start
        val coldCandidates = (1..12).map { i -> song("c$i", "Global Artist $i", "Global Hit $i") }
        val coldRanked = RecommendationEngine.rank(coldCandidates, Listening(), limit = 10, maxPerArtist = 2)
        assertEquals(0, artistCapViolations(coldRanked, 2))
        assertEquals(1.0, artistDiversity(coldRanked))

        // Scenario 2: Skip-heavy session (Artist X skipped twice in 3s; Artist Y & Z enjoyed)
        val skipHistory = listOf(
            PlayRecord(song("x1", "SkipBand"), now - 1 * hour, 2_500L, outcome = ListenOutcome.InstantSkip),
            PlayRecord(song("x2", "SkipBand"), now - 2 * hour, 3_000L, outcome = ListenOutcome.InstantSkip),
            PlayRecord(song("y1", "FavIndie"), now - 3 * hour, 185_000L, outcome = ListenOutcome.Complete),
            PlayRecord(song("z1", "FavSynth"), now - 4 * hour, 175_000L, outcome = ListenOutcome.Substantial, isReplay = true),
        )
        val mixedPool = listOf(
            song("x1", "SkipBand"),
            song("x3", "SkipBand"),
            song("y2", "FavIndie"),
            song("y3", "FavIndie"),
            song("y4", "FavIndie"),
            song("z2", "FavSynth"),
            song("n1", "FreshA"),
            song("n2", "FreshB"),
            song("n3", "FreshC"),
            song("n4", "FreshD"),
        )
        val skipRanked = RecommendationEngine.rank(
            candidates = mixedPool,
            listening = Listening(),
            recentEvents = skipHistory,
            nowMs = now,
            limit = 8,
            maxPerArtist = 2,
        )
        val relevant = setOf("y2", "y3", "z2")
        val seenIds = skipHistory.map { it.track.id }.toSet()
        val skippedIds = setOf("x1")
        val skipSuppression = skippedIds.count { id -> skipRanked.take(5).none { it.id == id } }.toDouble() / skippedIds.size

        val hr = hitRateAtK(skipRanked, relevant, 5)
        val ndcg = ndcgAtK(skipRanked, relevant, 5)
        val ild = artistDiversity(skipRanked)
        val nov = novelty(skipRanked, seenIds)
        val violations = artistCapViolations(skipRanked, 2)

        assertEquals(1.0, hr, "Relevant tracks should hit top 5")
        assertTrue(ndcg >= 0.70, "Expected strong NDCG@5 even with diversity reranking, got $ndcg")
        assertEquals(1.0, skipSuppression, "Skipped tracks must stay out of top 5")
        assertTrue(ild >= 0.85, "Expected strong artist diversity, got $ild")
        assertTrue(nov >= 0.85, "Expected mostly unseen tracks, got $nov")
        assertEquals(0, violations)
        assertTrue(
            skipRanked.indexOfFirst { it.id == "x3" } > skipRanked.indexOfFirst { it.id == "n1" },
            "Repeatedly skipped artist should rank below fresh neutral tracks",
        )

        // Scenario 3: Playlist-bootstrap listener (zero play history, 1 imported Spotify playlist)
        val imported = Playlist(
            name = "Imported Indie",
            source = "SpotifyLink",
            tracks = listOf(
                song("sp1", "Tame Impala", provider = "Spotify"),
                song("sp2", "Beach House", provider = "Spotify"),
            ),
        )
        val bootstrapPool = listOf(
            song("p1", "Neutral One"),
            song("p2", "Tame Impala"),
            song("p3", "Beach House"),
            song("p4", "Neutral Two"),
        )
        val bootstrapRanked = RecommendationEngine.rank(bootstrapPool, Listening(playlists = listOf(imported)), limit = 4)
        assertEquals(setOf("p2", "p3"), bootstrapRanked.take(2).map { it.id }.toSet())

        println(
            String.format(
                Locale.US,
                "EVAL_BASELINE hr@5=%s ndcg@5=%.3f ild=%.3f novelty=%.3f skipSuppression=%s capViolations=%d",
                hr, ndcg, ild, nov, skipSuppression, violations,
            )
        )
    }

    @Test fun phase2GraphDiscoveryBreaksEchoChamberAndRewardsConsensus() {
        val now = 150L * 24L * 60L * 60L * 1000L
        val hour = 60L * 60L * 1000L

        // Heavy listener with high raw affinity for Tame Impala (would reach >10 raw weight in Phase 1).
        val heavyEvents = (1..12).map { i ->
            PlayRecord(
                song("ti$i", "Tame Impala"),
                now - i * hour,
                190_000L,
                outcome = ListenOutcome.Complete,
                isReplay = i <= 2,
            )
        }
        val listening = Listening(
            favourites = (1..4).map { song("fav$it", "Tame Impala") },
        )

        // Build consensus edges: MGMT endorsed by 2 graphs, Linkin Park is single-source hub noise.
        val consensus = RecommendationEngine.buildConsensusEdges(
            edges = listOf(
                ArtistEdge("MGMT", RecommendationSource.SpotifyRelated, 0.9, "Tame Impala"),
                ArtistEdge("MGMT", RecommendationSource.ListenBrainzSimilar, 0.85, "Tame Impala"),
                ArtistEdge("Linkin Park", RecommendationSource.ListenBrainzSimilar, 0.45, "Tame Impala"),
            ),
            excludeArtistKeys = setOf("tame impala"),
        )
        assertEquals("MGMT", consensus.first().displayName)
        assertEquals(2, consensus.first().sourceCount)

        val candidates = listOf(
            song("new_mgmt", "MGMT"),
            song("new_lp", "Linkin Park"),
            song("new_neutral", "Random Pop"),
            song("ti_extra1", "Tame Impala"),
            song("ti_extra2", "Tame Impala"),
            song("ti_extra3", "Tame Impala"),
            song("new_yt", "Unknown Mortal Orchestra"),
        )
        val graphPool = listOf(
            GraphCandidate(candidates[0], RecommendationSource.SpotifyRelated, edgeWeight = 0.95, seedLabel = "Tame Impala", sourceCount = 2),
            GraphCandidate(candidates[1], RecommendationSource.ListenBrainzSimilar, edgeWeight = 0.45, seedLabel = "Tame Impala", sourceCount = 1),
            GraphCandidate(candidates[2], RecommendationSource.SearchFallback, edgeWeight = 0.25, sourceCount = 1),
            GraphCandidate(candidates[3], RecommendationSource.SearchFallback, edgeWeight = 0.3, sourceCount = 1),
            GraphCandidate(candidates[4], RecommendationSource.SearchFallback, edgeWeight = 0.3, sourceCount = 1),
            GraphCandidate(candidates[5], RecommendationSource.SearchFallback, edgeWeight = 0.3, sourceCount = 1),
            GraphCandidate(candidates[6], RecommendationSource.YouTubeRadio, edgeWeight = 0.92, seedLabel = "Tame Impala", sourceCount = 1),
        )

        val ranked = RecommendationEngine.rankGraphCandidates(
            candidates = graphPool,
            listening = listening,
            recentEvents = heavyEvents,
            nowMs = now,
            limit = 6,
            maxPerArtist = 2,
        )
        val ids = ranked.map { it.track.id }
        val mgmtIdx = ids.indexOf("new_mgmt")
        val lpIdx = ids.indexOf("new_lp")
        val neutralIdx = ids.indexOf("new_neutral")
        val unseenInTop5 = ranked.take(5).count { RecommendationEngine.primaryArtistKey(it.track.artist.name) != "tame impala" }

        assertTrue(mgmtIdx in 0..2, "Consensus unseen neighbor MGMT should reach top 3, got index $mgmtIdx ($ids)")
        assertTrue(mgmtIdx < lpIdx, "2-source consensus MGMT should beat single-source hub noise Linkin Park")
        assertTrue(lpIdx < neutralIdx, "Graph neighbor should beat unlinked neutral track")
        assertTrue(unseenInTop5 >= 3, "Discovery balance must keep >=3 unseen tracks in top 5, got $unseenInTop5")
        assertTrue(ranked.first { it.track.id == "new_mgmt" }.reason.contains("2 graphs"))

        println("PHASE2_EVAL top=${ids.joinToString(",")} unseenInTop5=$unseenInTop5 mgmtReason='${ranked[mgmtIdx].reason}'")
    }

    @Test fun rankGraphCandidatesKeepsStrongerProvenanceOnDuplicateTitles() {
        val weak = Track("yt_weak", "YouTube", "Electric Feel", Artist("MGMT"), artwork = "https://art/w", durationMs = 220_000L, availability = Availability.Stream)
        val strong = Track("yt_strong", "YouTube", "Electric Feel (Official)", Artist("MGMT"), artwork = "https://art/s", durationMs = 220_000L, availability = Availability.Stream)

        val ranked = RecommendationEngine.rankGraphCandidates(
            candidates = listOf(
                GraphCandidate(weak, RecommendationSource.SearchFallback, edgeWeight = 0.25, sourceCount = 1),
                GraphCandidate(strong, RecommendationSource.SpotifyRelated, edgeWeight = 0.95, seedLabel = "Tame Impala", sourceCount = 1),
            ),
            listening = Listening(),
            limit = 5,
        )

        val winner = ranked.single()
        assertEquals("yt_strong", winner.track.id)
        assertEquals(RecommendationSource.SpotifyRelated, winner.source)
        assertTrue(winner.reason.contains("2 graphs"), "Expected combined sourceCount=2 in reason, got '${winner.reason}'")
    }

    @Test fun phase3CalibrationAndSessionPivotBeatUncalibratedRanking() {
        val now = 200L * 24L * 60L * 60L * 1000L
        val listening = Listening(
            favourites = listOf(
                song("p1", "Indie 1"),
                song("p2", "Indie 2"),
                song("p3", "Jazz 1"),
            ),
        )
        val genres = mapOf(
            "indie 1" to setOf("indie rock"),
            "indie 2" to setOf("indie rock"),
            "indie 3" to setOf("indie rock"),
            "indie 4" to setOf("indie rock"),
            "jazz 1" to setOf("jazz"),
            "jazz 2" to setOf("jazz"),
            "trap 1" to setOf("trap"),
            "trap 2" to setOf("trap"),
        )
        val events = listOf(
            PlayRecord(song("sk1", "Trap 1"), now - 20_000L, 2_000L, sessionId = 77L, outcome = ListenOutcome.InstantSkip),
            PlayRecord(song("sk2", "Trap 2"), now - 10_000L, 3_000L, sessionId = 77L, outcome = ListenOutcome.InstantSkip),
        )
        val (profile, _) = RecommendationEngine.buildProfile(listening, recentEvents = events, nowMs = now)
        val target = TasteProfileV3.targetGenreDistribution(profile, genres)
        val session = TasteProfileV3.buildSessionContext(events, genres, listening, nowMs = now, currentHour = 21)

        val pool = listOf(
            GraphCandidate(song("i1", "Indie 1"), RecommendationSource.YouTubeRadio, 0.95, "Indie 1"),
            GraphCandidate(song("i2", "Indie 2"), RecommendationSource.YouTubeRadio, 0.94, "Indie 2"),
            GraphCandidate(song("i3", "Indie 3"), RecommendationSource.YouTubeRadio, 0.92, "Indie 1"),
            GraphCandidate(song("i4", "Indie 4"), RecommendationSource.YouTubeRadio, 0.90, "Indie 2"),
            GraphCandidate(song("j2", "Jazz 2"), RecommendationSource.SpotifyRelated, 0.75, "Jazz 1", sourceCount = 2),
            GraphCandidate(song("t1", "Trap 1"), RecommendationSource.YouTubeRadio, 0.85, "Trap 1"),
        )
        val ranked = CalibratedReranker.rank(
            candidates = pool,
            listening = listening,
            artistGenres = genres,
            session = session,
            recentEvents = events,
            nowMs = now,
            limit = 5,
            lambdaMmr = 0.22,
            lambdaCal = 0.35,
            banditWeight = 0.4,
            seed = 42L,
        )
        val kl = CalibratedReranker.calibrationError(ranked.map { it.track }, target, genres)
        val ids = ranked.map { it.track.id }
        assertTrue("j2" in ids.take(3), "Consensus minority genre Jazz 2 must reach top 3, got $ids")
        assertTrue(ids.indexOf("t1") == ids.lastIndex || "t1" !in ids, "Session-skipped trap must pivot to bottom/out, got $ids")
        assertTrue(kl < 0.25, "Expected tight KL calibration error < 0.25, got $kl")
        println(String.format(java.util.Locale.US, "PHASE3_EVAL top=${ids.joinToString(",")} kl=%.3f jazzReason='${ranked.first { it.track.id == "j2" }.reason}'", kl))
    }
}
