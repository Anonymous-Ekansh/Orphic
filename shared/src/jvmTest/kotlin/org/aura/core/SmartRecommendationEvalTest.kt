package org.aura.core

import java.io.File
import kotlin.test.*

/**
 * Deterministic offline evaluation of the For You engine on a fixed sample history.
 *
 * Builds a synthetic listener with a clear Hindi/Punjabi taste, builds the taste snapshot,
 * ranks the same candidate pool with a warm (learned) snapshot and with a cold (generic)
 * snapshot, simulates listening outcomes through the real outcome tracker and quality
 * counters, and reports skip rate, completion rate and artist diversity.
 *
 * No clock, network or random source is used. Numbers are written to
 * `build/reports/recommendation-eval.txt` and assertions guard against regressions.
 */
class SmartRecommendationEvalTest {
    private val now = 220L * TasteEngine.DAY_MS
    private val hour = TasteEngine.HOUR_MS
    private val evalHour = 20

    private fun song(
        id: String,
        artist: String,
        title: String,
        durationMs: Long = 200_000L,
    ) = Track(
        id = id,
        provider = "YouTube",
        title = title,
        artist = Artist(artist),
        artwork = "https://art/$id",
        durationMs = durationMs,
        availability = Availability.Stream,
    )

    private fun record(
        track: Track,
        atMs: Long,
        playTimeMs: Long = 190_000L,
        outcome: ListenOutcome = ListenOutcome.Complete,
        sessionId: Long,
        hourOfDay: Int = 20,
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

    private val coreArtists = listOf("Arijit Singh", "Shreya Ghoshal", "Diljit Dosanjh", "Karan Aujla", "Prateek Kuhad", "Seedhe Maut")

    /** Catalog: known hits plus adjacent and clearly off-taste tracks, deliberately unsorted. */
    private val catalog = listOf(
        song("off-1", "Metal Band", "Loud Metal Song"),
        song("taste-1", "Jubin Nautiyal", "Bollywood Raataan Lambiyan"),
        song("off-2", "EDM Act", "EDM Festival Drop"),
        song("taste-2", "Neha Kakkar", "Bollywood Dilbar Song"),
        song("taste-3", "AP Dhillon", "Punjabi Excuses"),
        song("off-3", "Podcast Daily", "Podcast Episode 12"),
        song("taste-4", "Shubh", "Punjabi Cheques"),
        song("adj-1", "Taylor Swift", "Pop Anthem"),
        song("taste-5", "Anuv Jain", "Hindi Indie Baarishein"),
        song("off-4", "Ringtone Co", "Slowed Reverb Ringtone"),
        song("taste-6", "DIVINE", "Indian Hip Hop Gully"),
        song("adj-2", "Lo-Fi Beats", "Lo-Fi Study Beats"),
        song("taste-7", "Arijit Singh", "Hindi New Song"),
        song("off-5", "Noise Project", "Metal Noise Wall"),
        song("taste-8", "Diljit Dosanjh", "Punjabi New Track"),
        song("adj-3", "Coldplay", "Rock Anthem"),
        song("taste-9", "Shreya Ghoshal", "Bollywood New Melody"),
        song("off-6", "EDM Act", "Electronic Techno Loop"),
        song("taste-10", "Karan Aujla", "Punjabi New Anthem"),
        song("adj-4", "Jazz Trio", "Jazz Night"),
        song("taste-11", "Prateek Kuhad", "Hindi Indie Cold Mess"),
        song("off-7", "Metal Band", "Metal 1 Hour Loop"),
        song("taste-12", "Seedhe Maut", "Indian Hip Hop Namastute"),
        song("adj-5", "R&B Soul", "RnB Soul Groove"),
    )

    private fun isLiked(track: Track): Boolean {
        if (track.artist.name in setOf("Metal Band", "EDM Act", "Podcast Daily", "Noise Project", "Ringtone Co")) return false
        val lower = track.title.lowercase()
        if (listOf("slowed", "reverb", "ringtone", "podcast", "karaoke", "1 hour").any { it in lower }) return false
        val tags = TasteTagger.tagsFor(track)
        return track.artist.name in coreArtists ||
            MusicGenre.Bollywood in tags.genres ||
            MusicGenre.Punjabi in tags.genres ||
            MusicGenre.HindiIndie in tags.genres ||
            MusicGenre.IndianHipHop in tags.genres
    }

    private fun sampleHistory(): Pair<Listening, List<PlayRecord>> {
        val artistSongs = mapOf(
            "Arijit Singh" to listOf(
                song("h-a1", "Arijit Singh", "Tum Hi Ho Bollywood"),
                song("h-a2", "Arijit Singh", "Kesariya Bollywood"),
                song("h-a3", "Arijit Singh", "Channa Mereya Bollywood"),
            ),
            "Shreya Ghoshal" to listOf(
                song("h-s1", "Shreya Ghoshal", "Sun Raha Hai Bollywood"),
                song("h-s2", "Shreya Ghoshal", "Teri Ore Bollywood"),
            ),
            "Diljit Dosanjh" to listOf(
                song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola"),
                song("h-d2", "Diljit Dosanjh", "Punjabi GOAT"),
            ),
            "Karan Aujla" to listOf(
                song("h-k1", "Karan Aujla", "Punjabi Tauba Tauba"),
                song("h-k2", "Karan Aujla", "Punjabi Mexico"),
            ),
            "Prateek Kuhad" to listOf(song("h-p1", "Prateek Kuhad", "Hindi Indie Kasoor")),
            "Seedhe Maut" to listOf(song("h-n1", "Seedhe Maut", "Indian Hip Hop Nanchaku")),
        )
        val offSongs = listOf(
            song("h-x1", "Metal Band", "Loud Metal Song"),
            song("h-x2", "EDM Act", "EDM Festival Drop"),
            song("h-x3", "Podcast Daily", "Podcast Episode 4"),
        )

        val events = ArrayList<PlayRecord>()
        val artists = artistSongs.keys.toList()
        var session = 100L
        var sessionIndex = 0
        // Six weeks of evening listening: core artists finish, off-taste artists get early skips.
        for (dayOffset in 0 until 42 step 2) {
            session++
            val dayMs = now - dayOffset * TasteEngine.DAY_MS - evalHour * hour
            for (slot in 0 until 3) {
                val artist = artists[(sessionIndex + slot) % artists.size]
                val songs = artistSongs.getValue(artist)
                val track = songs[sessionIndex % songs.size]
                events += record(track, dayMs - slot * hour, sessionId = session)
                if (slot == 0 && sessionIndex % 2 == 0) {
                    events += record(track, dayMs - slot * hour + 20 * hour, sessionId = session, isReplay = true)
                }
            }
            if (sessionIndex % 3 == 0) {
                val off = offSongs[sessionIndex % offSongs.size]
                events += record(
                    off,
                    dayMs - 4 * hour,
                    playTimeMs = 4_000L,
                    outcome = ListenOutcome.EarlySkip,
                    sessionId = session,
                )
            }
            sessionIndex++
        }

        val favourites = listOf(
            song("h-a1", "Arijit Singh", "Tum Hi Ho Bollywood"),
            song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola"),
        )
        val playlist = Playlist(
            "Punjabi Drive",
            listOf(
                song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola"),
                song("h-k1", "Karan Aujla", "Punjabi Tauba Tauba"),
                song("h-k2", "Karan Aujla", "Punjabi Mexico"),
            ),
            description = "Punjabi bhangra drive",
        )
        val listening = Listening(
            favourites = favourites,
            playlists = listOf(playlist),
            searchHistory = listOf("Arijit Singh songs", "Punjabi hits"),
            setupComplete = true,
            discoveryStyle = "Bollywood",
        )
        return listening to events
    }

    private data class Metrics(
        val plays: Int,
        val skips: Int,
        val completions: Int,
        val skipRate: Double,
        val completionRate: Double,
        val artistDiversity: Double,
        val cards: Int,
        val distinctArtists: Int,
        val cardsDroppedForMissingSections: Int = 0,
    )

    private fun simulatePlay(
        state: RecommendationTasteState,
        sectionId: String,
        track: Track,
        liked: Boolean,
        snapshot: TasteSnapshot,
        listening: Listening,
    ): RecommendationTasteState {
        val features = RankerFeatures.extract(track, snapshot, listening, evalHour)
        var next = state
        next = RecommendationFeedback.apply(next, sectionId, RecommendationFeedbackKind.Play, null, true)
        if (liked) {
            // The 10s engaged insert carries an early-skip label while the play continues.
            val inserted = RecommendationOutcomeTracker.decide(
                RecommendationPlayState(), ListenOutcome.EarlySkip, isReplay = false, fromInsert = true, playTimeMs = 10_000L,
            )
            var playState = inserted.state
            for (kind in inserted.kinds) {
                next = RecommendationFeedback.apply(next, sectionId, kind, features, RecommendationFeedback.goodOutcome(kind))
            }
            // Completion arrives as UpdateEvent then TrackCompleted; only one must count.
            for (outcome in listOf(ListenOutcome.Complete, ListenOutcome.Substantial)) {
                val decision = RecommendationOutcomeTracker.decide(playState, outcome, isReplay = false)
                playState = decision.state
                for (kind in decision.kinds) {
                    next = RecommendationFeedback.apply(next, sectionId, kind, features, RecommendationFeedback.goodOutcome(kind))
                }
            }
        } else {
            // Quick skip before the engaged threshold.
            val skipped = RecommendationOutcomeTracker.decide(
                RecommendationPlayState(), ListenOutcome.EarlySkip, isReplay = false, fromInsert = true, playTimeMs = 4_000L,
            )
            var playState = skipped.state
            for (kind in skipped.kinds) {
                next = RecommendationFeedback.apply(next, sectionId, kind, features, RecommendationFeedback.goodOutcome(kind))
            }
            // A later positive event must not turn the skip into a completion.
            val late = RecommendationOutcomeTracker.decide(playState, ListenOutcome.Substantial, isReplay = true)
            playState = late.state
            for (kind in late.kinds) {
                next = RecommendationFeedback.apply(next, sectionId, kind, features, RecommendationFeedback.goodOutcome(kind))
            }
        }
        return next
    }

    private fun evaluate(
        label: String,
        listening: Listening,
        warmSnapshot: TasteSnapshot,
        requests: List<SectionRequest>,
        rankSnapshot: TasteSnapshot,
        rankListening: Listening,
        ranker: OnDeviceRanker,
        quality: RecommendationQuality,
    ): Metrics {
        var state = RecommendationTasteState()
        val shown = LinkedHashMap<String, Pair<String, Track>>()
        for (request in requests) {
            val candidates = if (request.localOnly) request.seeds else catalog
            val cards = SmartSectionPlanner.rank(
                request = request,
                candidates = candidates,
                snapshot = rankSnapshot,
                listening = rankListening,
                nowMs = now,
                hourOfDay = evalHour,
                ranker = ranker,
                limit = 6,
                quality = quality,
            )
            for (card in cards) {
                val key = RecommendationEngine.trackKey(card.track)
                shown.putIfAbsent(key, request.key to card.track)
            }
        }
        for ((sectionId, track) in shown.values) {
            state = simulatePlay(state, sectionId, track, isLiked(track), warmSnapshot, listening)
        }
        val q = state.quality.overall
        val artists = shown.values.map { it.second }
        val distinctArtists = artists.map { RecommendationEngine.primaryArtistKey(it.artist.name) }.distinct().size
        val diversity = if (artists.isEmpty()) 0.0 else distinctArtists.toDouble() / artists.size
        val metrics = Metrics(
            plays = q.plays,
            skips = q.skips,
            completions = q.completions,
            skipRate = q.skipRate,
            completionRate = q.completionRate,
            artistDiversity = diversity,
            cards = artists.size,
            distinctArtists = distinctArtists,
        )
        println(
            "For You offline eval [$label]: cards=${metrics.cards} distinctArtists=${metrics.distinctArtists} " +
                "plays=${metrics.plays} skips=${metrics.skips} completions=${metrics.completions} " +
                "skipRate=${"%.3f".format(metrics.skipRate)} completionRate=${"%.3f".format(metrics.completionRate)} " +
                "artistDiversity=${"%.3f".format(metrics.artistDiversity)}",
        )
        return metrics
    }

    @Test fun offlineEvaluationOnSampleHistoryReportsSkipCompletionAndDiversity() {
        val (listening, events) = sampleHistory()
        val snapshot = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = evalHour)
        assertFalse(snapshot.isColdStart, "Sample history must build a real taste profile")
        assertTrue(snapshot.totalPlays > 30, "Sample history should have enough plays, got ${snapshot.totalPlays}")
        assertTrue(snapshot.forgottenKeys.isNotEmpty() || snapshot.artistNeighbors.isNotEmpty())

        val requests = SmartSectionPlanner.requests(snapshot, listening, nowMs = now, hourOfDay = evalHour)
        val kinds = requests.map { it.kind }.toSet()
        assertTrue(SmartSection.MadeForYou in kinds)
        assertTrue(SmartSection.DiscoverWeekly in kinds)
        assertTrue(SmartSection.YourDailyMix in kinds)
        assertTrue(SmartSection.BecauseYouPlayed in kinds)

        val coldSnapshot = TasteEngine.snapshot(Listening(), emptyList(), nowMs = now, hourOfDay = evalHour)
        val baseline = evaluate(
            label = "generic baseline",
            listening = listening,
            warmSnapshot = snapshot,
            requests = requests,
            rankSnapshot = coldSnapshot,
            rankListening = Listening(),
            ranker = OnDeviceRanker.untrained,
            quality = RecommendationQuality(),
        )
        val engine = evaluate(
            label = "For You engine",
            listening = listening,
            warmSnapshot = snapshot,
            requests = requests,
            rankSnapshot = snapshot,
            rankListening = listening,
            ranker = OnDeviceRanker.untrained,
            quality = RecommendationQuality(),
        )

        // Save the exact numbers next to the test report so they can be cited.
        val report = buildString {
            appendLine("Deterministic For You offline evaluation")
            appendLine("Sample history: ${events.size} play events, ${snapshot.totalPlays} positive plays, ${snapshot.artistWeights.size} artists")
            appendLine("Requests: ${requests.size} (${requests.joinToString { it.kind.id }})")
            appendLine("Simulated outcomes: liked tracks complete, off-taste tracks early-skip. Diversity = distinct artists / cards.")
            appendLine()
            appendLine("generic baseline: cards=${baseline.cards} artists=${baseline.distinctArtists} plays=${baseline.plays} skips=${baseline.skips} completions=${baseline.completions}")
            appendLine("  skipRate=${fmt(baseline.skipRate)} completionRate=${fmt(baseline.completionRate)} artistDiversity=${fmt(baseline.artistDiversity)}")
            appendLine("For You engine: cards=${engine.cards} artists=${engine.distinctArtists} plays=${engine.plays} skips=${engine.skips} completions=${engine.completions}")
            appendLine("  skipRate=${fmt(engine.skipRate)} completionRate=${fmt(engine.completionRate)} artistDiversity=${fmt(engine.artistDiversity)}")
        }
        val reportFile = File("build/reports/recommendation-eval.txt")
        reportFile.parentFile?.mkdirs()
        reportFile.writeText(report)

        // One play gives exactly one terminal outcome in the simulated session.
        assertEquals(engine.plays, engine.skips + engine.completions, "Every simulated play has one outcome")
        assertEquals(baseline.plays, baseline.skips + baseline.completions)

        // The learned engine must beat a generic cold ranking on the same catalog.
        assertTrue(engine.skipRate < baseline.skipRate, "Warm skip rate ${engine.skipRate} must be below baseline ${baseline.skipRate}")
        assertTrue(
            engine.completionRate > baseline.completionRate,
            "Warm completion ${engine.completionRate} must be above baseline ${baseline.completionRate}",
        )

        // Quality floors for the recommendation mix on this sample listener.
        assertTrue(engine.completionRate >= 0.80, "Completion rate ${engine.completionRate} should be at least 0.80")
        assertTrue(engine.skipRate <= 0.15, "Skip rate ${engine.skipRate} should be at most 0.15")
        // Warm ranking focuses on a smaller, liked artist set, so diversity is measured, not forced above baseline.
        assertTrue(engine.artistDiversity >= 0.60, "Artist diversity ${engine.artistDiversity} should be at least 0.60")
        assertTrue(
            engine.artistDiversity >= baseline.artistDiversity - 0.10,
            "Warm diversity ${engine.artistDiversity} should stay close to baseline ${baseline.artistDiversity}",
        )
        assertTrue(reportFile.readText().contains("For You engine"))
    }

    private fun fmt(value: Double): String = String.format("%.3f", value)
}
