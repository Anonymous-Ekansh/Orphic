package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.aura.db.AuraDatabase
import kotlin.test.*

class DiscoveryEngineV2Test {
    private fun freshDb(): AuraDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AuraDatabase.Schema.create(driver)
        return AuraDatabase(driver)
    }

    private fun song(id: String, artist: String, title: String, album: String? = "Album A") = Track(
        id = id,
        provider = "YouTube",
        title = title,
        artist = Artist(artist),
        album = album?.let { Album(it) },
        durationMs = 200_000L,
        artwork = "https://art/$id",
        availability = Availability.Stream,
    )

    @Test fun lifetimeMemoryClassifiesVariantsDeduplicatesUploadsAndEnforcesStrictMode() {
        val db = freshDb()
        val memory = DiscoveryMemoryStore(db)
        val original = song("yt1", "Nova", "Starlight (Official Video)")
        val altUpload = song("yt2", "Nova", "Starlight (Lyrics)")
        val remix = song("yt3", "Nova", "Starlight (Club Remix)")
        val brandNew = song("yt4", "Orbit", "New Horizon")

        assertEquals(DiscoveryVariant.recordingKey(original), DiscoveryVariant.recordingKey(altUpload))
        assertNotEquals(DiscoveryVariant.recordingKey(original), DiscoveryVariant.recordingKey(remix))
        assertEquals(DiscoveryVariant.baseKey(original), DiscoveryVariant.baseKey(remix))

        memory.recordPlay(original, 1_000L, ListenOutcome.Complete)
        memory.recordPlay(original, 1_000L, ListenOutcome.Complete) // idempotent per playedAtMs
        assertEquals(1L, memory.entry(original)?.plays)
        assertTrue(memory.isFamiliar(altUpload, includeAlternateVersions = false))
        assertFalse(memory.isFamiliar(remix, includeAlternateVersions = false))
        assertTrue(memory.isFamiliar(remix, includeAlternateVersions = true))

        memory.recordImpressions(listOf(brandNew), 2_000L)
        assertTrue(memory.entry(brandNew)!!.isIgnored)
        assertFalse(memory.isFamiliar(brandNew))

        memory.recordSaved(listOf(brandNew), 3_000L)
        assertTrue(memory.entry(brandNew)!!.isSavedUnplayed)
        assertTrue(memory.isFamiliar(brandNew))

        val req = SectionRequest(SmartSection.DiscoverWeekly, "discover_weekly", "Discover Weekly", "")
        val strict = Listening(strictDiscoveryMode = true)
        val snap = TasteEngine.snapshot(strict, emptyList(), nowMs = 5_000L, hourOfDay = 12)
        val ranked = SmartSectionPlanner.rank(
            req,
            candidates = listOf(altUpload, remix, brandNew),
            snapshot = snap,
            listening = strict,
            nowMs = 5_000L,
            hourOfDay = 12,
            memoryKeys = memory.familiarRecordingKeys(),
        )
        assertEquals(listOf("yt3"), ranked.map { it.track.id })

        memory.clear()
        assertTrue(memory.all().isEmpty())
    }

    @Test fun migrationFromV3PreservesPlayEventsAndCreatesDiscoveryMemory() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(
            null,
            """CREATE TABLE play_event (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                provider TEXT NOT NULL,
                track_id TEXT NOT NULL,
                title TEXT NOT NULL,
                artist TEXT NOT NULL,
                album TEXT,
                duration_ms INTEGER NOT NULL,
                artwork TEXT,
                played_at_ms INTEGER NOT NULL,
                play_time_ms INTEGER NOT NULL,
                hour_of_day INTEGER NOT NULL DEFAULT -1
            );""",
            0,
        )
        driver.execute(
            null,
            "INSERT INTO play_event(provider, track_id, title, artist, album, duration_ms, artwork, played_at_ms, play_time_ms, hour_of_day) VALUES ('YouTube', 'v3song', 'V3 Song', 'Legacy Artist', NULL, 200000, NULL, 10000, 150000, 20);",
            0,
        )
        AuraDatabase.Schema.migrate(driver, 3, AuraDatabase.Schema.version)
        val db = AuraDatabase(driver)
        assertEquals("v3song", HistoryStore(db).recentEvents(10).single().track.id)
        val memory = DiscoveryMemoryStore(db)
        memory.recordPlay(song("v1", "Echo", "Dawn"), 10_000L, ListenOutcome.Complete)
        assertEquals(1, memory.all().size)
    }

    @Test fun deepCutsPrefersUnplayedAlbumTracksOverTopHitsAndSkips() {
        val db = freshDb()
        val memory = DiscoveryMemoryStore(db)
        val hit = song("h1", "Nova", "Big Hit", album = "LP1")
        val playedTwice = song("h2", "Nova", "Radio Single", album = "LP1")
        val skipped = song("h3", "Nova", "Bad Fit", album = "LP1")
        val deepAlbum = song("d1", "Nova", "Track Seven", album = "LP1")
        val deepSingle = song("d2", "Nova", "B-Side", album = null)
        memory.recordPlay(playedTwice, 1L, ListenOutcome.Complete)
        memory.recordPlay(playedTwice, 2L, ListenOutcome.Complete)
        memory.recordPlay(skipped, 3L, ListenOutcome.EarlySkip)

        val memMap = memory.all().associateBy { it.recordingKey }
        val picks = DeepCuts.pick(
            lovedArtists = setOf("Nova"),
            topTrackKeys = setOf(RecommendationEngine.trackKey(hit)),
            candidates = listOf(hit, playedTwice, skipped, deepSingle, deepAlbum),
            memoryByKey = memMap,
            listening = Listening(),
            limit = 4,
        )
        assertEquals(listOf("d1", "d2"), picks.map { it.id })
    }

    @Test fun historyAndMemoryRollbackTogetherAndReconcileOlderPages() {
        val db = freshDb()
        val history = HistoryStore(db)
        val memory = DiscoveryMemoryStore(db)
        val metadata = song("source", "A", "Unknown").copy(provider = "Import", availability = Availability.MetadataOnly)
        val row = PlayRecord(metadata, 1000, 40_000)
        assertFails {
            history.importRecords(listOf(row)) { records ->
                memory.recordPlays(records)
                error("interrupted")
            }
        }
        assertTrue(history.recentEvents().isEmpty())
        assertTrue(memory.familiarRecordingKeys().isEmpty())
        history.importRecords(listOf(row))
        assertFalse(history.recentEvents().single().track.hasPlaybackSource())
        val recent = row.copy(track = song("second", "B", "Known"))
        history.importRecords((1L..5001L).map { recent.copy(playedAtMs = 1000 + it) })
        memory.recordPlay(recent.track, 6001, ListenOutcome.Legacy)
        repeat(2) { memory.backfillIfEmpty(history, Listening(), 7000L) }
        assertEquals(1L, memory.entry(metadata)?.plays)
        assertEquals(5001L, memory.entry(recent.track)?.plays)
    }

    @Test fun historyImportersParseAllFourFormatsRejectJunkAndDeduplicate() {
        val spotify = """[
            {"ts":"2026-01-02T10:15:30Z","ms_played":180000,"master_metadata_track_name":"One","master_metadata_album_artist_name":"Nova","master_metadata_album_album_name":"LP","spotify_track_uri":"spotify:track:sp1"},
            {"ts":"2026-01-02T10:20:00Z","ms_played":4000,"master_metadata_track_name":"Skip Me","master_metadata_album_artist_name":"Nova","skipped":true}
        ]"""
        val spRes = HistoryImport.parse(spotify, "Streaming_History_Audio.json").getOrThrow()
        assertEquals(HistoryImportFormat.SpotifyExtended, spRes.format)
        assertEquals(2, spRes.records.size)
        assertEquals(0L, spRes.records.first().track.durationMs)
        assertEquals(180_000L, spRes.records.first().playTimeMs)
        assertEquals(ListenOutcome.InstantSkip, spRes.records[1].outcome)

        val yt = """[
            {"header":"YouTube","title":"Watched Daylight","titleUrl":"https://music.youtube.com/watch?v=abcdefghijk","subtitles":[{"name":"Aura"}],"time":"2026-01-03T12:00:00Z"},
            {"header":"YouTube","title":"Watched Cooking Video","subtitles":[{"name":"Chef"}],"time":"2026-01-03T12:05:00Z"}
        ]"""
        val ytRes = HistoryImport.parse(yt, "watch-history.json").getOrThrow()
        assertEquals(HistoryImportFormat.YouTubeTakeout, ytRes.format)
        assertEquals(1, ytRes.records.size)
        assertEquals("Aura", ytRes.records.single().track.artist.name)

        val lastFmCsv = "\uFEFF" + """artist,album,track,uts
Nova,LP,"Two, Please",1700000000
"""
        val lfRes = HistoryImport.parse(lastFmCsv, "recenttracks.csv").getOrThrow()
        assertEquals(HistoryImportFormat.LastFm, lfRes.format)
        assertEquals("Two, Please", lfRes.records.single().track.title)

        val lb = """{"listened_at":1700000100,"track_metadata":{"artist_name":"Echo","track_name":"Three","release_name":"EP"}}
not-json-line"""
        val lbRes = HistoryImport.parse(lb, "listens.jsonl").getOrThrow()
        assertEquals(HistoryImportFormat.ListenBrainz, lbRes.format)
        assertEquals("Three", lbRes.records.single().track.title)
        assertEquals(1, lbRes.skippedRows)

        assertTrue(HistoryImport.parse("""{"unrelated":true}""").isFailure)
        assertTrue(HistoryImport.parse("").isFailure)

        val db = freshDb()
        val store = HistoryStore(db)
        val inserted = store.importRecords(spRes.records)
        assertEquals(2, inserted.size)
        assertTrue(store.importRecords(spRes.records).isEmpty()) // idempotent re-import

        val memory = DiscoveryMemoryStore(db)
        memory.recordPlays(inserted)
        assertEquals(2, memory.familiarRecordingKeys().size)
        assertEquals(1L, memory.entry(spRes.records[1].track)?.skips)

        val oldHistory = HistoryStore(freshDb())
        oldHistory.importRecords(spRes.records.map { it.copy(track = it.track.copy(provider = "Spotify")) })
        assertTrue(oldHistory.importRecords(spRes.records).isEmpty())
        val upgradeDb = freshDb()
        val upgradeHistory = HistoryStore(upgradeDb)
        upgradeHistory.importRecords(listOf(spRes.records.first()))
        val upgradeMemory = DiscoveryMemoryStore(upgradeDb)
        upgradeMemory.backfillIfEmpty(upgradeHistory, Listening(favourites = listOf(song("fav1", "Echo", "Saved Song"))), 99_000L)
        assertEquals(2, upgradeMemory.familiarRecordingKeys().size)
    }

    @Test fun sessionMoodShiftAndInternalDiscoveryMetricsRespectPauseHistory() {
        val now = 100L * TasteEngine.DAY_MS
        val study1 = song("s1", "Calm Trio", "Rain")
        val study2 = song("s2", "Quiet Keys", "Pages")
        val study3 = song("s3", "Soft Room", "Desk")
        val events = listOf(
            PlayRecord(study1, now - 30_000L, 180_000L, sessionId = 9L, outcome = ListenOutcome.Complete),
            PlayRecord(study2, now - 20_000L, 180_000L, sessionId = 9L, outcome = ListenOutcome.Complete),
            PlayRecord(study3, now - 10_000L, 180_000L, sessionId = 9L, outcome = ListenOutcome.Complete),
        )
        val genres = mapOf(
            "calm trio" to setOf("ambient"),
            "quiet keys" to setOf("ambient"),
            "soft room" to setOf("ambient"),
        )
        val session = TasteProfileV3.buildSessionContext(
            events, genres, Listening(), nowMs = now, currentHour = 14,
            longTermGenres = mapOf("rock" to 0.8, "ambient" to 0.05),
        )
        assertTrue(session.isTemporaryMoodShift)
        assertEquals(setOf("ambient"), session.temporaryMoodTags)

        val quality = RecommendationQuality(overall = QualityCounters(impressions = 20, saves = 4))
        val metrics = DiscoveryMetrics.compute(events, emptyList(), quality, nowMs = now, paused = false, truncated = true)
        assertEquals(1.0, metrics.firstSessionAcceptanceRate)
        assertEquals(20.0, metrics.savesPer100Recommendations)
        assertEquals(1.0, metrics.longTermArtistDiversity)
        assertTrue(metrics.truncated)
        assertTrue(metrics.exportJson().contains("savesPer100Recommendations"))

        val pausedMetrics = DiscoveryMetrics.compute(events, emptyList(), quality, nowMs = now, paused = true)
        assertEquals(0, pausedMetrics.evaluatedPlays)
    }
}
