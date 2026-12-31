package org.aura.core

import kotlin.test.*

class SideBPlannerTest {
    private val now = 300L * TasteEngine.DAY_MS

    private fun song(
        id: String,
        artist: String,
        title: String,
        durationMs: Long = 200_000L,
        provider: String = "YouTube",
        availability: Availability = Availability.Stream,
    ) = Track(
        id = id,
        provider = provider,
        title = title,
        artist = Artist(artist),
        artwork = "https://art/$id",
        durationMs = durationMs,
        availability = availability,
    )

    @Test fun twoGenreTransitionBuildsTenTracksAndChangesMiddleWithDestination() {
        val opener = song("op", "Indie Opener", "Indie Rock Sunrise")
        val electronicCloser = song("el-end", "Synth Closer", "Electronic Midnight")
        val jazzCloser = song("jz-end", "Brass Closer", "Jazz Blue Room")

        val pool = listOf(
            // Indie side
            song("i1", "Indie A", "Indie Rock Walk"),
            song("i2", "Indie B", "Indie Alternative Sky"),
            song("i3", "Indie C", "Indie Dream Pop"),
            // Indie + Electronic bridges
            song("b1", "Bridge One", "Indie Electronic Pulse"),
            song("b2", "Bridge Two", "Synth Pop Indie Glow"),
            // Electronic side
            song("e1", "Elec A", "Electronic House Wave"),
            song("e2", "Elec B", "Electronic Techno Drift"),
            song("e3", "Elec C", "Electronic Ambient Flow"),
            // Indie + Jazz bridges & Jazz side
            song("jb1", "Jazz Bridge One", "Indie Jazz Coffee"),
            song("jb2", "Jazz Bridge Two", "Acoustic Jazz Folk"),
            song("j1", "Jazz A", "Jazz Swing Avenue"),
            song("j2", "Jazz B", "Jazz Bebop Night"),
            song("j3", "Jazz C", "Jazz Blues Hour"),
            song("j4", "Jazz D", "Jazz Lounge Room"),
            // Duplicates / spam / hidden / unavailable that must never appear
            song("op-alias", "Indie Opener", "Indie Rock Sunrise (Official Audio)"),
            song("spam", "Spam Act", "Indie Electronic Slowed Reverb Ringtone"),
            song("hid", "Hidden Act", "Indie Electronic Secret"),
            song("sp", "Spotify Act", "Indie Electronic Meta", provider = "Spotify", availability = Availability.MetadataOnly),
        )
        val listening = Listening(hiddenArtists = setOf("hidden act"))

        val toElectronic = SideBPlanner.plan(opener, electronicCloser, pool, listening)
        val toJazz = SideBPlanner.plan(opener, jazzCloser, pool, listening)
        assertIs<SideBOutcome.Ready>(toElectronic)
        assertIs<SideBOutcome.Ready>(toJazz)

        val elPlan = toElectronic.plan
        val jzPlan = toJazz.plan
        assertEquals(10, elPlan.tracks.size)
        assertEquals(opener, elPlan.tracks.first())
        assertEquals(electronicCloser, elPlan.tracks.last())
        assertEquals(opener, jzPlan.tracks.first())
        assertEquals(jazzCloser, jzPlan.tracks.last())
        assertEquals(SideBConnection.Strong, elPlan.connection)
        assertEquals(10, elPlan.tracks.map(DiscoveryRotation::recording).distinct().size)
        assertTrue(elPlan.tracks.none { it.id in setOf("op-alias", "spam", "hid", "sp") })
        assertTrue(elPlan.intermediates.any { it.id in setOf("b1", "b2") })
        assertNotEquals(
            elPlan.intermediates.map { it.id },
            jzPlan.intermediates.map { it.id },
            "Changing the destination must change the middle tracks",
        )
        assertEquals(2_000_000L, elPlan.totalDurationMs)
        assertFalse(elPlan.hasUnknownDuration)
        // Check editable preview keeps exact endpoints and recomputes duration.
        val trimmed = elPlan.withIntermediates(elPlan.intermediates.dropLast(1))
        assertEquals(9, trimmed.tracks.size)
        assertEquals(opener, trimmed.tracks.first())
        assertEquals(electronicCloser, trimmed.tracks.last())
        assertEquals(1_800_000L, trimmed.totalDurationMs)
    }

    @Test fun boundedSearchAvoidsGreedyDeadEndTrap() {
        val opener = song("op", "Start Artist", "Start Track")
        val closer = song("end", "End Artist", "End Track")
        // Greedy trap: "trap" links heavily to opener via explicit graph edge, then hits a dead end.
        val trap = song("trap", "Trap Artist", "Dead End Song")
        val bridge1 = song("b1", "Bridge One", "Step One")
        val bridge2 = song("b2", "Bridge Two", "Step Two")
        val graphEdges = mapOf(
            "YouTube:op" to setOf("YouTube:trap", "YouTube:b1"),
            "YouTube:b1" to setOf("YouTube:b2"),
            "YouTube:b2" to setOf("YouTube:end"),
        )
        val listening = Listening()
        val snapshot = TasteEngine.snapshot(
            listening,
            listOf(PlayRecord(trap, now - 1_000L, 190_000L, outcome = ListenOutcome.Complete)),
            nowMs = now,
        )
        val greedy = SideBPlanner.planGreedy(
            opener, closer, listOf(trap, bridge1, bridge2), listening,
            snapshot = snapshot, nowMs = now, graphEdges = graphEdges, targetSize = 4,
        )
        val beam = SideBPlanner.plan(
            opener, closer, listOf(trap, bridge1, bridge2), listening,
            snapshot = snapshot, nowMs = now, graphEdges = graphEdges, targetSize = 4,
        )
        assertIs<SideBOutcome.Ready>(greedy)
        assertIs<SideBOutcome.Ready>(beam)
        assertTrue(greedy.plan.intermediates.first().id == "trap", "Trap fixture should lure greedy baseline")
        assertEquals(
            listOf("op", "b1", "b2", "end"),
            beam.plan.tracks.map { it.id },
            "Beam search should follow the connected bridge path instead of the greedy dead end",
        )
        assertTrue(beam.plan.pathScore > greedy.plan.pathScore)
    }

    @Test fun sparseLocalLibraryAndUnrelatedSongsReportHonestly() {
        val opener = song("loc-1", "Local One", "Morning Sketch", durationMs = 150_000L, provider = "Device", availability = Availability.Local)
        val mid = song("loc-2", "Local Two", "Evening Notes", durationMs = 0L, provider = "Device", availability = Availability.Local)
        val closer = song("loc-3", "Local Three", "Night Sketch", durationMs = 180_000L, provider = "Device", availability = Availability.Local)

        val shortMix = SideBPlanner.plan(opener, closer, listOf(mid), Listening(), targetSize = 10)
        assertIs<SideBOutcome.Ready>(shortMix)
        assertEquals(listOf("loc-1", "loc-2", "loc-3"), shortMix.plan.tracks.map { it.id })
        assertEquals(SideBConnection.Weak, shortMix.plan.connection)
        assertEquals(0, shortMix.plan.sharedEdgeCount)
        assertEquals(330_000L, shortMix.plan.totalDurationMs)
        assertTrue(shortMix.plan.hasUnknownDuration)

        val endpointsOnly = SideBPlanner.plan(opener, closer, emptyList(), Listening(), targetSize = 10)
        assertIs<SideBOutcome.Ready>(endpointsOnly)
        assertEquals(SideBConnection.Insufficient, endpointsOnly.plan.connection)
        assertEquals(2, endpointsOnly.plan.tracks.size)
    }

    @Test fun rejectsIdenticalAliasAndUnavailableEndpointsAndRespectsPauseHistory() {
        val opener = song("a1", "Artist A", "Song One")
        val alias = song("a2", "Artist A", "Song One (Official Video)")
        val meta = song("sp1", "Artist B", "Song Two", provider = "Catalogue", availability = Availability.MetadataOnly)
        val closer = song("c1", "Artist C", "Song Three")

        assertIs<SideBOutcome.Rejected>(SideBPlanner.plan(opener, opener, emptyList(), Listening()))
        assertIs<SideBOutcome.Rejected>(SideBPlanner.plan(opener, alias, emptyList(), Listening()))
        assertIs<SideBOutcome.Rejected>(SideBPlanner.plan(meta, closer, emptyList(), Listening()))
        assertIs<SideBOutcome.Rejected>(SideBPlanner.plan(opener, meta, emptyList(), Listening()))

        val mid = song("m1", "Artist M", "Unrelated Track")
        val events = listOf(
            PlayRecord(opener, now - 5_000L, 190_000L, sessionId = 1L, outcome = ListenOutcome.Complete),
            PlayRecord(mid, now - 4_000L, 190_000L, sessionId = 1L, outcome = ListenOutcome.Complete),
            PlayRecord(closer, now - 3_000L, 190_000L, sessionId = 1L, outcome = ListenOutcome.Complete),
        )
        val snap = TasteEngine.snapshot(Listening(), events, nowMs = now)
        val active = assertIs<SideBOutcome.Ready>(SideBPlanner.plan(opener, closer, listOf(mid), Listening(), snapshot = snap, targetSize = 3)).plan
        val paused = assertIs<SideBOutcome.Ready>(SideBPlanner.plan(opener, closer, listOf(mid), Listening(pauseHistory = true), snapshot = snap, targetSize = 3)).plan
        assertTrue(active.sharedEdgeCount > 0)
        assertEquals(0, paused.sharedEdgeCount)
        assertTrue(paused.pausedHistory)
    }

    @Test fun collisionSafeSaveAndPinnedAutoplayAndPlaybackNotices() {
        val a = song("1", "A", "Start")
        val b = song("2", "B", "Middle")
        val c = song("3", "C", "Finish")
        val plan = assertIs<SideBOutcome.Ready>(SideBPlanner.plan(a, c, listOf(b), Listening(), targetSize = 3)).plan
        val base = plan.defaultPlaylistName()

        val firstName = Listening().uniquePlaylistName(base)
        val afterFirst = Listening().saveQueueAsPlaylist(firstName, plan.tracks)
        val secondName = afterFirst.uniquePlaylistName(base)
        val afterSecond = afterFirst.saveQueueAsPlaylist(secondName, plan.tracks)
        assertNotEquals(firstName, secondName)
        assertEquals(2, afterSecond.playlists.size)
        assertEquals(listOf("1", "2", "3"), afterSecond.playlists[0].tracks.map { it.id })
        assertEquals(listOf("1", "2", "3"), afterSecond.playlists[1].tracks.map { it.id })

        val listening = Listening(autoplayEnabled = true)
        val coordinator = AutoplayCoordinator()
        val playback = Playback(queue = plan.tracks, index = 2, queueMode = QueueMode.SideB)
        assertNull(coordinator.maybeRequest(playback, listening))
        assertNull(coordinator.maybeRequest(playback.copy(queueMode = QueueMode.Offline), listening))
        assertNotNull(coordinator.maybeRequest(playback.copy(queueMode = QueueMode.Standard), listening))
        assertTrue(listening.autoplayEnabled, "Global autoplay setting must remain untouched")
        val otherQueue = listOf(song("9", "Z", "Other"))
        assertNotNull(coordinator.maybeRequest(Playback(queue = otherQueue, index = 0), listening))

        assertNull(SideBPlanner.playbackNotice(Playback()))
        assertNotNull(SideBPlanner.playbackNotice(Playback(shuffle = true)))
        assertNotNull(SideBPlanner.playbackNotice(Playback(repeat = Repeat.One)))
        assertNotNull(SideBPlanner.playbackNotice(Playback(repeat = Repeat.All)))
    }

    @Test fun swapReplacesOnlyOneInteriorTrackUndoRestoresAndNeverDislikesGlobally() {
        val opener = song("op", "Indie A", "Indie Rock Sunrise")
        val closer = song("end", "Elec Z", "Electronic Midnight")
        val m1 = song("m1", "Bridge One", "Indie Electronic Pulse")
        val m2 = song("m2", "Bridge Two", "Indie Electronic Wave")
        val m3 = song("m3", "Bridge Three", "Indie Electronic Glow")
        val alt = song("alt", "Bridge Alt", "Indie Electronic Spark")
        val listening = Listening(playlists = listOf(Playlist("Saved", listOf(m1, alt))))

        val initial = assertIs<SideBOutcome.Ready>(
            SideBPlanner.plan(opener, closer, listOf(m1, m2, m3), listening, targetSize = 5)
        ).plan
        assertEquals(5, initial.tracks.size)
        val beforeIds = initial.tracks.map { it.id }

        // Swap index 1 (middle of 3 intermediates).
        val swap = SideBPlanner.swapOne(
            plan = initial,
            intermediateIndex = 1,
            candidates = listOf(m1, m2, m3, alt),
            listening = listening,
        )
        val replaced = assertIs<SideBSwapResult.Replaced>(swap)
        assertEquals(beforeIds[0], replaced.plan.tracks[0].id)
        assertEquals(beforeIds[1], replaced.plan.tracks[1].id)
        assertNotEquals(beforeIds[2], replaced.plan.tracks[2].id)
        assertEquals(alt.id, replaced.plan.tracks[2].id)
        assertEquals(beforeIds[3], replaced.plan.tracks[3].id)
        assertEquals(beforeIds[4], replaced.plan.tracks[4].id)
        // Global library/hidden lists untouched.
        assertTrue(listening.hiddenTrackKeys.isEmpty())
        assertTrue(listening.hiddenArtists.isEmpty())

        // No eligible replacement left -> clear Unavailable without modifying mix.
        val blocked = setOf(DiscoveryRotation.recording(m2), DiscoveryRotation.recording(alt))
        val noneLeft = SideBPlanner.swapOne(
            plan = replaced.plan,
            intermediateIndex = 1,
            candidates = listOf(m1, m2, m3, alt),
            listening = listening,
            excludedRecordings = blocked,
        )
        assertIs<SideBSwapResult.Unavailable>(noneLeft)

        // Explanation uses real evidence with no numeric scores, BPM/key/acoustic claims.
        val reason = replaced.plan.reasonFor(alt)
        assertTrue(reason.isNotBlank())
        assertFalse(Regex("""\b(bpm|key|tempo|acoustic|score)\b|\d+\.\d+""", RegexOption.IGNORE_CASE).containsMatchIn(reason), reason)
    }

    @Test fun refreshRemainingPreservesKeptManualAndPlayedPositions() {
        val opener = song("op", "Indie A", "Indie Rock One")
        val closer = song("end", "Elec Z", "Electronic Ten")
        val playedMid = song("p1", "Indie B", "Indie Rock Two")
        val keptMid = song("k1", "Bridge One", "Indie Electronic Keep")
        val oldMid = song("o1", "Indie C", "Indie Rock Old")
        val fresh1 = song("f1", "Indie D", "Indie Rock Fresh")
        val fresh2 = song("f2", "Elec B", "Electronic Fresh")
        val pool = listOf(playedMid, keptMid, oldMid, fresh1, fresh2)
        val initial = assertIs<SideBOutcome.Ready>(
            SideBPlanner.plan(opener, closer, listOf(playedMid, keptMid, oldMid), Listening(), targetSize = 5)
        ).plan

        // Lock intermediate 0 (played) and 1 (kept); only slot 2 may refresh.
        val refreshed = SideBPlanner.refreshRemaining(
            plan = initial,
            lockedIntermediateIndices = setOf(0, 1),
            candidates = pool,
            listening = Listening(adventure = AdventureLevel.Explore),
        )
        assertEquals(opener, refreshed.tracks.first())
        assertEquals(closer, refreshed.tracks.last())
        assertEquals(initial.tracks[1].id, refreshed.tracks[1].id)
        assertEquals(initial.tracks[2].id, refreshed.tracks[2].id)
        assertNotEquals(initial.tracks[3].id, refreshed.tracks[3].id)
        assertTrue(refreshed.tracks[3].id in setOf("f1", "f2"))
    }
}
