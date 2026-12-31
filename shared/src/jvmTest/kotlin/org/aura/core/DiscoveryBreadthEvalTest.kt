package org.aura.core

import kotlin.test.*

/**
 * Deterministic time-ordered discovery breadth evaluation.
 *
 * Uses fixed timestamps and held-out future events (strict past -> future split) with
 * ground-truth listener preferences defined independently of the ranker's scoring rules.
 * Never claims real-world retention gains from simulated replay.
 */
class DiscoveryBreadthEvalTest {
    private val day = TasteEngine.DAY_MS
    private val hour = TasteEngine.HOUR_MS
    private val baseNow = 400L * day
    private val evalHour = 20

    private fun song(
        id: String,
        artist: String,
        title: String,
        durationMs: Long = 200_000L,
        availability: Availability = Availability.Stream,
        provider: String = "YouTube",
        artwork: String? = "https://art/$id",
    ) = Track(
        id = id,
        provider = provider,
        title = title,
        artist = Artist(artist),
        artwork = artwork,
        durationMs = durationMs,
        availability = availability,
    )

    private fun play(
        track: Track,
        atMs: Long,
        outcome: ListenOutcome = ListenOutcome.Complete,
        playTimeMs: Long = 190_000L,
        sessionId: Long = 1L,
        hourOfDay: Int = evalHour,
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

    private data class SlateStats(
        val label: String,
        val requestedSlots: Int,
        val eligibleSupply: Int,
        val filledSlots: Int,
        val uniqueTracks: Int,
        val distinctArtists: Int,
        val repeatedRecordings: Int,
        val heldOutHits: Int,
        val heldOutTotal: Int,
        val junkOrUnrelated: Int,
        val topArtistsSample: String,
    ) {
        val fillRate: Double get() = if (requestedSlots == 0) 0.0 else filledSlots.toDouble() / requestedSlots
        val coverage: Double get() = if (eligibleSupply == 0) 0.0 else uniqueTracks.toDouble() / eligibleSupply
        val hitRate: Double get() = if (heldOutTotal == 0) 0.0 else heldOutHits.toDouble() / heldOutTotal

        fun format(): String =
            "$label: fill=$filledSlots/$requestedSlots (${pct(fillRate)}) unique=$uniqueTracks/$eligibleSupply " +
                "(${pct(coverage)}) artists=$distinctArtists repeats=$repeatedRecordings " +
                "heldOut=$heldOutHits/$heldOutTotal (${pct(hitRate)}) junk=$junkOrUnrelated [$topArtistsSample]"

        private fun pct(v: Double): String = "${"%.1f".format(v * 100.0)}%"
    }

    private fun measureSingle(
        label: String,
        request: SectionRequest,
        pool: List<Track>,
        snapshot: TasteSnapshot,
        listening: Listening,
        nowMs: Long,
        k: Int,
        heldOutLikedKeys: Set<String>,
        isJunk: (Track) -> Boolean = { false },
    ): SlateStats {
        val eligible = pool.filter {
            it.hasPlaybackSource() && !snapshot.coolingDown(it) &&
                (request.localOnly || it.availability == Availability.Stream) &&
                !listening.isHidden(it)
        }.distinctBy(DiscoveryRotation::recording)
        val cards = SmartSectionPlanner.rank(request, pool, snapshot, listening, nowMs, evalHour, limit = k)
        val recKeys = cards.map { DiscoveryRotation.recording(it.track) }
        val unique = recKeys.toSet()
        val artists = cards.map { RecommendationEngine.primaryArtistKey(it.track.artist.name) }.toSet()
        val hits = unique.count { it in heldOutLikedKeys }
        val junk = cards.count { isJunk(it.track) }
        return SlateStats(
            label = label,
            requestedSlots = k,
            eligibleSupply = eligible.size,
            filledSlots = cards.size,
            uniqueTracks = unique.size,
            distinctArtists = artists.size,
            repeatedRecordings = cards.size - unique.size,
            heldOutHits = hits,
            heldOutTotal = heldOutLikedKeys.size,
            junkOrUnrelated = junk,
            topArtistsSample = cards.take(4).joinToString(", ") { "${it.track.artist.name}:${it.track.id}" },
        )
    }

    /** Exact reproduction & stage-by-stage trace of the 16/11 vs 24/17 SmartRecommendationEvalTest clue. */
    @Test fun traceSmartEvalCandidateLosses() {
        val coreArtists = listOf("Arijit Singh", "Shreya Ghoshal", "Diljit Dosanjh", "Karan Aujla", "Prateek Kuhad", "Seedhe Maut")
        val catalog = listOf(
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
        val now = 220L * day
        val artistSongs = mapOf(
            "Arijit Singh" to listOf(song("h-a1", "Arijit Singh", "Tum Hi Ho Bollywood"), song("h-a2", "Arijit Singh", "Kesariya Bollywood"), song("h-a3", "Arijit Singh", "Channa Mereya Bollywood")),
            "Shreya Ghoshal" to listOf(song("h-s1", "Shreya Ghoshal", "Sun Raha Hai Bollywood"), song("h-s2", "Shreya Ghoshal", "Teri Ore Bollywood")),
            "Diljit Dosanjh" to listOf(song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola"), song("h-d2", "Diljit Dosanjh", "Punjabi GOAT")),
            "Karan Aujla" to listOf(song("h-k1", "Karan Aujla", "Punjabi Tauba Tauba"), song("h-k2", "Karan Aujla", "Punjabi Mexico")),
            "Prateek Kuhad" to listOf(song("h-p1", "Prateek Kuhad", "Hindi Indie Kasoor")),
            "Seedhe Maut" to listOf(song("h-n1", "Seedhe Maut", "Indian Hip Hop Nanchaku")),
        )
        val offSongs = listOf(song("h-x1", "Metal Band", "Loud Metal Song"), song("h-x2", "EDM Act", "EDM Festival Drop"), song("h-x3", "Podcast Daily", "Podcast Episode 4"))
        val events = ArrayList<PlayRecord>()
        val artists = artistSongs.keys.toList()
        var session = 100L
        var sessionIndex = 0
        for (dayOffset in 0 until 42 step 2) {
            session++
            val dayMs = now - dayOffset * day - evalHour * hour
            for (slot in 0 until 3) {
                val artist = artists[(sessionIndex + slot) % artists.size]
                val t = artistSongs.getValue(artist)[sessionIndex % artistSongs.getValue(artist).size]
                events += play(t, dayMs - slot * hour, sessionId = session)
                if (slot == 0 && sessionIndex % 2 == 0) events += play(t, dayMs - slot * hour + 20 * hour, sessionId = session, isReplay = true)
            }
            if (sessionIndex % 3 == 0) {
                events += play(offSongs[sessionIndex % offSongs.size], dayMs - 4 * hour, outcome = ListenOutcome.EarlySkip, playTimeMs = 4_000L, sessionId = session)
            }
            sessionIndex++
        }
        val listening = Listening(
            favourites = listOf(song("h-a1", "Arijit Singh", "Tum Hi Ho Bollywood"), song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola")),
            playlists = listOf(Playlist("Punjabi Drive", listOf(song("h-d1", "Diljit Dosanjh", "Punjabi Proper Patola"), song("h-k1", "Karan Aujla", "Punjabi Tauba Tauba"), song("h-k2", "Karan Aujla", "Punjabi Mexico")), description = "Punjabi bhangra drive")),
            searchHistory = listOf("Arijit Singh songs", "Punjabi hits"),
            setupComplete = true,
            discoveryStyle = "Bollywood",
        )
        val warm = TasteEngine.snapshot(listening, events, nowMs = now, hourOfDay = evalHour)
        val cold = TasteEngine.snapshot(Listening(), emptyList(), nowMs = now, hourOfDay = evalHour)
        val requests = SmartSectionPlanner.requests(warm, listening, nowMs = now, hourOfDay = evalHour)

        println("=== STAGE-BY-STAGE TRACE (K=6 per section) ===")
        println("Warm favArtistTokens=${listening.favourites.flatMap { RecommendationEngine.splitArtistTokens(it.artist.name) }.toSet()}")
        println("Warm topArtists=${warm.topArtists}")
        val warmUnion = LinkedHashSet<String>()
        val coldUnion = LinkedHashSet<String>()
        var warmTotalSlots = 0
        var coldTotalSlots = 0
        for (req in requests) {
            val pool = if (req.localOnly) req.seeds else catalog
            val wCards = SmartSectionPlanner.rank(req, pool, warm, listening, now, evalHour, limit = 6)
            val cCards = SmartSectionPlanner.rank(req, pool, cold, Listening(), now, evalHour, limit = 6)
            warmTotalSlots += wCards.size
            coldTotalSlots += cCards.size
            wCards.forEach { warmUnion += it.track.id }
            cCards.forEach { coldUnion += it.track.id }
            println("  ${req.key.padEnd(22)} local=${req.localOnly.toString().padEnd(5)} supply=${pool.size.toString().padEnd(2)} " +
                "warm=${wCards.size} [${wCards.joinToString { it.track.id }}] | " +
                "cold=${cCards.size} [${cCards.joinToString { it.track.id }}]")
        }
        println("TOTAL slots: warm=$warmTotalSlots cold=$coldTotalSlots | UNIQUE cards: warm=${warmUnion.size} cold=${coldUnion.size}")
        println("Missing from warm union: ${catalog.map { it.id }.filter { it !in warmUnion }}")
        assertTrue(warm.topArtists.size >= 4)
        assertTrue(requests.any { it.kind == SmartSection.FreshReleases })
    }

    /** FreshReleases must not drop top-played non-favourited artists that its own request queried. */
    @Test fun freshReleasesIncludesTopPlayedArtists() {
        val playedArtistTrack = song("top-1", "Karan Aujla", "New Punjabi Single")
        val unfavouredTop = song("top-2", "Shreya Ghoshal", "New Bollywood Ballad")
        val stranger = song("str-1", "Random Act", "Unrelated Song")
        val history = listOf(
            play(song("h-k", "Karan Aujla", "Old Track"), baseNow - 3 * day, sessionId = 1L),
            play(song("h-k2", "Karan Aujla", "Old Track 2"), baseNow - 2 * day, sessionId = 2L),
            play(song("h-s", "Shreya Ghoshal", "Old Ballad"), baseNow - 1 * day, sessionId = 3L),
        )
        val listening = Listening(favourites = emptyList(), setupComplete = true)
        val snapshot = TasteEngine.snapshot(listening, history, baseNow, evalHour)
        val req = SmartSectionPlanner.requests(snapshot, listening, baseNow, evalHour)
            .first { it.kind == SmartSection.FreshReleases }
        val ranked = SmartSectionPlanner.rank(req, listOf(playedArtistTrack, unfavouredTop, stranger), snapshot, listening, baseNow, evalHour, limit = 6)
        println("=== FRESH RELEASES === queries=${req.queries} ranked=${ranked.map { "${it.track.artist.name}:${it.track.id}" }}")
        assertEquals(2, ranked.size, "FreshReleases should keep queried top-played artists, got ${ranked.map { it.track.id }}")
        assertTrue(ranked.none { it.track.id == "str-1" })
    }

    /** Time-ordered held-out replay across 4 scenarios with fixed seeds and independent ground truth. */
    @Test fun timeOrderedHeldOutReplayAcrossFourScenarios() {
        val k = 8
        println("=== TIME-ORDERED HELD-OUT REPLAY (K=$k) ===")

        // 1. Cold start -> 1 genuine positive signal (no future leakage).
        run {
            val pool = listOf(
                song("p1", "Indie Echo", "Indie Morning Walk"),
                song("p2", "Indie Echo", "Indie Night Train"),
                song("p3", "Indie Harbor", "Indie Coastline"),
                song("p4", "Pop Pulse", "Pop Bright Lights"),
                song("p5", "Rock Ridge", "Rock Canyon"),
                song("p6", "Jazz Lane", "Jazz Blue Room"),
                song("p7", "Lo-Fi Desk", "Lo-Fi Rainy Notes"),
                song("p8", "Folk Pine", "Folk Wooden Road"),
                song("j1", "Ringtone Co", "Slowed Reverb Ringtone"),
                song("j2", "Loop Channel", "1 Hour Bass Boosted"),
            )
            // Held-out future: listener gravitates to indie tracks.
            val heldOut = setOf("p1", "p2", "p3").mapTo(HashSet()) { id -> DiscoveryRotation.recording(pool.first { it.id == id }) }
            val coldSnap = TasteEngine.snapshot(Listening(), emptyList(), baseNow, evalHour)
            val oneLikeTrack = song("seed-indie", "Indie Echo", "Indie First Song")
            val oneLikeListening = Listening(favourites = listOf(oneLikeTrack))
            val oneLikeSnap = TasteEngine.snapshot(oneLikeListening, listOf(play(oneLikeTrack, baseNow - 5 * 60_000L, sessionId = 1L)), baseNow, evalHour)
            val reqCold = SmartSectionPlanner.requests(coldSnap, Listening(), baseNow, evalHour).first { it.kind == SmartSection.MadeForYou }
            val reqWarm = SmartSectionPlanner.requests(oneLikeSnap, oneLikeListening, baseNow, evalHour).first { it.kind == SmartSection.MadeForYou }
            val sCold = measureSingle("cold-start[0 plays]", reqCold, pool, coldSnap, Listening(), baseNow, k, heldOut) { "j" in it.id }
            val sOne = measureSingle("cold-start[1 like]", reqWarm, pool, oneLikeSnap, oneLikeListening, baseNow, k, heldOut) { "j" in it.id }
            println(sCold.format())
            println(sOne.format())
            // Check first card changed after 1 genuine positive signal.
            val coldFirst = SmartSectionPlanner.rank(reqCold, pool, coldSnap, Listening(), baseNow, evalHour, limit = k).firstOrNull()?.track?.id
            val oneFirst = SmartSectionPlanner.rank(reqWarm, pool, oneLikeSnap, oneLikeListening, baseNow, evalHour, limit = k).firstOrNull()?.track?.id
            println("  decision changed: coldTop=$coldFirst -> oneLikeTop=$oneFirst")
            assertTrue(sOne.heldOutHits >= sCold.heldOutHits)
        }

        // 2. Bilingual listener (Hindi + English) + language preference switch doesn't erase history.
        run {
            val pool = listOf(
                song("hi1", "Arijit Singh", "Hindi Dusk Song"),
                song("hi2", "Shreya Ghoshal", "Hindi Moonlight"),
                song("hi3", "Anuv Jain", "Hindi Indie Coast"),
                song("hi4", "Prateek Kuhad", "Hindi Indie Letters"),
                song("en1", "Tame Impala", "Indie Borderline"),
                song("en2", "Phoebe Bridgers", "Indie Garden Song"),
                song("en3", "Coldplay", "Rock Sky Lights"),
                song("en4", "The Weeknd", "Pop Starlight"),
                song("pa1", "Diljit Dosanjh", "Punjabi Night Drive"),
                song("pa2", "Karan Aujla", "Punjabi Weekend"),
                song("j1", "Noise Lab", "Slowed Reverb 1 Hour Loop"),
            )
            // Past: bilingual Hindi + English listens. Held-out future: listener plays both Hindi Indie & English Indie.
            val past = listOf(
                play(song("h-hi", "Arijit Singh", "Hindi Past"), baseNow - 5 * day, sessionId = 1L),
                play(song("h-en", "Tame Impala", "Indie Past"), baseNow - 4 * day, sessionId = 2L),
                play(song("h-hi2", "Anuv Jain", "Hindi Indie Past"), baseNow - 2 * day, sessionId = 3L),
                // One accidental skip on an English artist must not wipe history.
                play(song("en2", "Phoebe Bridgers", "Indie Garden Song"), baseNow - 60_000L, outcome = ListenOutcome.InstantSkip, playTimeMs = 1_500L, sessionId = 4L),
            )
            val heldOut = setOf("hi1", "hi2", "hi3", "en1", "en4").mapTo(HashSet()) { id -> DiscoveryRotation.recording(pool.first { it.id == id }) }
            val beforeSwitch = Listening(preferredLanguages = setOf("Hindi", "English"))
            val afterSwitch = Listening(preferredLanguages = setOf("Punjabi"))
            val snapBefore = TasteEngine.snapshot(beforeSwitch, past, baseNow, evalHour)
            val snapAfter = TasteEngine.snapshot(afterSwitch, past, baseNow, evalHour)
            val reqBefore = SmartSectionPlanner.requests(snapBefore, beforeSwitch, baseNow, evalHour).first { it.kind == SmartSection.MadeForYou }
            val reqAfter = SmartSectionPlanner.requests(snapAfter, afterSwitch, baseNow, evalHour).first { it.kind == SmartSection.MadeForYou }
            println(measureSingle("bilingual[Hi+En]", reqBefore, pool, snapBefore, beforeSwitch, baseNow, k, heldOut) { it.id == "j1" }.format())
            println(measureSingle("bilingual[switch->Pa]", reqAfter, pool, snapAfter, afterSwitch, baseNow, k, heldOut) { it.id == "j1" }.format())
            assertTrue(snapAfter.artistWeights.containsKey("arijit singh"), "Language switch must not erase history")
            assertTrue(snapAfter.artistWeights.containsKey("tame impala"), "Language switch must not erase history")
            assertEquals(3, snapAfter.totalPlays, "Single accidental skip must not remove prior plays")
        }

        // 3. Single-artist fan over a month: discovery still turns up unfamiliar artists.
        run {
            val pool = (1..4).map { song("fan-$it", "Solo Star", "Pop Track $it") } +
                (1..6).map { song("new-$it", "Fresh Artist $it", "Pop Discovery $it") } +
                listOf(song("spam-1", "Spam Co", "Karaoke Ringtone 1 Hour"))
            val past = (0 until 28 step 2).map { d ->
                play(song("old-${d % 3}", "Solo Star", "Pop Old ${d % 3}"), baseNow - d * day, sessionId = d.toLong() + 1L)
            }
            val heldOut = (1..4).mapTo(HashSet()) { i -> DiscoveryRotation.recording(pool.first { it.id == "new-$i" }) }
            val listening = Listening(setupComplete = true)
            val rotation = RotationHistory().remember(pool.filter { "fan" in it.id }, baseNow - 2 * day)
            val snap = TasteEngine.snapshot(listening, past, baseNow, evalHour, rotation = rotation)
            val req = SmartSectionPlanner.requests(snap, listening, baseNow, evalHour).first { it.kind == SmartSection.DiscoverWeekly }
            val stats = measureSingle("single-artist-fan[Discover]", req, pool, snap, listening, baseNow, k, heldOut) { it.id == "spam-1" }
            println(stats.format())
            assertTrue(stats.distinctArtists >= 4, "Expected unfamiliar artists after a month, got ${stats.distinctArtists}")
            assertEquals(0, stats.junkOrUnrelated, "Discover Weekly must not leak low-quality spam when clean songs exist")
        }

        // 4. Sparse offline library + junk pressure: must NOT pick negative junk over relevant over-cap tracks!
        run {
            val pool = listOf(
                song("ok-1", "Quiet Artist", "Acoustic Song 1", provider = "Device"),
                song("ok-2", "Quiet Artist", "Acoustic Song 2", provider = "Device"),
                song("ok-3", "Quiet Artist", "Acoustic Song 3", provider = "Device"),
                song("ok-4", "Second Artist", "Acoustic Song 4", provider = "Device"),
                song("junk-1", "Spam 1", "Slowed Reverb Ringtone", provider = "Device"),
                song("junk-2", "Spam 2", "Karaoke 1 Hour Bass Boosted", provider = "Device"),
                song("junk-3", "Spam 3", "Nightcore Sped Up Ringtone", provider = "Device"),
                song("meta-1", "Blocked", "Metadata Only Song", availability = Availability.MetadataOnly),
                song("hid-1", "Hidden Act", "Hidden Song", provider = "Device"),
            )
            val past = listOf(play(song("ok-0", "Quiet Artist", "Acoustic Intro", provider = "Device"), baseNow - 3 * day, sessionId = 1L))
            val listening = Listening(hiddenArtists = setOf("hidden act"))
            val snap = TasteEngine.snapshot(listening, past, baseNow, evalHour)
            val req = SectionRequest(SmartSection.MadeForYou, SmartSection.MadeForYou.id, "Made for You", "", localOnly = true, seeds = pool)
            val stats = measureSingle("sparse-offline[localOnly]", req, pool, snap, listening, baseNow, k = 6, heldOutLikedKeys = emptySet()) { "junk" in it.id }
            println(stats.format())
            assertEquals(4, stats.filledSlots, "Should keep all 4 valid songs and stop before padding with spam")
            assertEquals(0, stats.junkOrUnrelated, "Must not pad sparse discovery shelves with low-quality spam")
            // Check Pause History and Clear Stats behavior.
            val paused = TasteEngine.snapshot(Listening(pauseHistory = true), past, baseNow, evalHour, rotation = RotationHistory().remember(pool, baseNow))
            assertEquals(0, paused.totalPlays)
            assertTrue(paused.rotation.visible.isEmpty())
        }
    }
}
