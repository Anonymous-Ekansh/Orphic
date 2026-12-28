package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.aura.db.AuraDatabase
import kotlin.test.*

class HistoryTest {
    private fun freshDb(): AuraDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AuraDatabase.Schema.create(driver)
        return AuraDatabase(driver)
    }

    @Test
    fun recordsPlaysAggregatesStatsAndComputesForgottenFavorites() {
        val db = freshDb()
        val store = HistoryStore(db)
        val now = 100L * 24L * 60L * 60L * 1000L
        val fortyDaysAgo = now - 40L * 24L * 60L * 60L * 1000L
        val twoDaysAgo = now - 2L * 24L * 60L * 60L * 1000L

        val oldFav = Track("old1", "YouTube", "Midnight Echo", Artist("Aria"), durationMs = 200_000L, availability = Availability.Stream)
        val activeSong = Track("act1", "Spotify", "Daylight", Artist("Nova"), durationMs = 180_000L, availability = Availability.Stream)

        // Short skip under 10s must be ignored.
        store.recordPlay(oldFav, twoDaysAgo, 3_000L)
        // Old favourite heavily played 40 days ago, quiet recently -> appears in Forgotten Favourites.
        store.recordPlay(oldFav, fortyDaysAgo, 180_000L)
        store.recordPlay(oldFav, fortyDaysAgo, 180_000L)
        // Active song played recently -> excluded from Forgotten Favourites.
        store.recordPlay(activeSong, twoDaysAgo, 180_000L)
        store.recordPlay(activeSong, fortyDaysAgo, 120_000L)

        val monthStats = store.stats(now - HistoryStore.THIRTY_DAYS_MS, now)
        assertEquals(1L, monthStats.totalPlays)
        assertEquals(180_000L, monthStats.totalMs)
        assertEquals("Daylight", monthStats.topTracks.single().track.title)
        assertEquals("Nova", monthStats.topArtists.single().name)

        val allStats = store.stats(0L, now)
        assertEquals(4L, allStats.totalPlays)
        assertEquals(660_000L, allStats.totalMs)
        assertEquals("Midnight Echo", allStats.topTracks.first().track.title)
        assertEquals(listOf("old1"), allStats.forgotten.map { it.id })

        val share = allStats.recapShareText("All time")
        assertTrue(share.contains("My Orphic recap"))
        assertTrue(share.contains("Aria"))

        store.clear()
        assertEquals(0L, store.stats(0L, now).totalPlays)
    }

    @Test
    fun v1ToV2MigrationPreservesLocalFiles() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(
            null,
            "CREATE TABLE local_file (uri TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT, duration INTEGER NOT NULL, artwork TEXT);",
            0,
        )
        driver.execute(
            null,
            "INSERT INTO local_file VALUES ('content://keep', 'Saved WAV', 'Me', NULL, 12000, NULL);",
            0,
        )
        AuraDatabase.Schema.migrate(driver, 1, AuraDatabase.Schema.version)
        val db = AuraDatabase(driver)
        assertEquals(1, db.libraryQueries.listFiles().executeAsList().size)
        assertEquals(0L, HistoryStore(db).stats(0L, 1_000_000L).totalPlays)
    }

    @Test
    fun v2ToV3MigrationPreservesPlayEventsAndSupportsExtendAndHourOfDay() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(
            null,
            "CREATE TABLE local_file (uri TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT, duration INTEGER NOT NULL, artwork TEXT);",
            0,
        )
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
                play_time_ms INTEGER NOT NULL
            );""",
            0,
        )
        driver.execute(
            null,
            "INSERT INTO play_event(provider, track_id, title, artist, album, duration_ms, artwork, played_at_ms, play_time_ms) VALUES ('YouTube', 'legacy1', 'Legacy Song', 'Artist', NULL, 200000, NULL, 50000, 120000);",
            0,
        )
        AuraDatabase.Schema.migrate(driver, 2, AuraDatabase.Schema.version)
        val store = HistoryStore(AuraDatabase(driver))
        val legacy = store.recentEvents(10).single()
        assertEquals("legacy1", legacy.track.id)
        assertEquals(-1, legacy.hourOfDay)
        assertEquals(120_000L, legacy.playTimeMs)

        // New play records hourOfDay and updatePlayTime extends without double-counting plays.
        val track = Track("t1", "YouTube", "Night Song", Artist("Echo"), durationMs = 200_000L, availability = Availability.Stream)
        store.recordPlay(track, 90_000L, 30_000L, hourOfDay = 23)
        store.updatePlayTime(track, 90_000L, 175_000L)
        store.updatePlayTime(track, 90_000L, 45_000L) // MAX prevents shrinking
        val updated = store.recentEvents(10).first()
        assertEquals("t1", updated.track.id)
        assertEquals(23, updated.hourOfDay)
        assertEquals(175_000L, updated.playTimeMs)
        assertEquals(ListenOutcome.Legacy, updated.outcome)
        assertFalse(updated.isReplay)
        assertEquals(2L, store.stats(0L, 100_000L).totalPlays)
    }

    @Test
    fun v3ToV4MigrationPreservesRowsAndExcludesSkipsFromStats() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(
            null,
            "CREATE TABLE local_file (uri TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT, duration INTEGER NOT NULL, artwork TEXT);",
            0,
        )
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
        val store = HistoryStore(AuraDatabase(driver))

        val legacy = store.recentEvents(10).single()
        assertEquals("v3song", legacy.track.id)
        assertEquals(ListenOutcome.Legacy, legacy.outcome)
        assertEquals(-1, legacy.dayOfWeek)
        assertEquals(0L, legacy.sessionId)
        assertFalse(legacy.isReplay)

        // InstantSkip (<10s) and EarlySkip (10-30s) must be persisted in recentEvents
        // for recommendations, but excluded from Your recap stats & Forgotten Favourites.
        val skipped = Track("sk1", "YouTube", "Skipped Fast", Artist("Skipper"), durationMs = 200_000L, availability = Availability.Stream)
        val early = Track("sk2", "YouTube", "Skipped Early", Artist("Skipper"), durationMs = 200_000L, availability = Availability.Stream)
        val real = Track("r1", "YouTube", "Loved Song", Artist("Fav"), durationMs = 200_000L, availability = Availability.Stream)

        store.recordEvent(PlayRecord(skipped, 20_000L, 2_500L, hourOfDay = 21, dayOfWeek = 4, sessionId = 55L, outcome = ListenOutcome.InstantSkip))
        store.recordEvent(PlayRecord(early, 25_000L, 14_000L, hourOfDay = 21, dayOfWeek = 4, sessionId = 55L, outcome = ListenOutcome.EarlySkip))
        store.recordEvent(PlayRecord(real, 30_000L, 12_000L, hourOfDay = 21, dayOfWeek = 4, sessionId = 55L, outcome = ListenOutcome.EarlySkip, isReplay = true))
        store.updatePlayOutcome(real, 30_000L, 190_000L, ListenOutcome.Complete, isReplay = true)

        assertEquals(4, store.recentEvents(10).size)
        val stats = store.stats(0L, 50_000L)
        assertEquals(2L, stats.totalPlays) // legacy + real only
        assertEquals(340_000L, stats.totalMs)
        assertEquals(setOf("v3song", "r1"), stats.topTracks.map { it.track.id }.toSet())
        val updatedReal = store.recentEvents(10).first { it.track.id == "r1" }
        assertEquals(ListenOutcome.Complete, updatedReal.outcome)
        assertTrue(updatedReal.isReplay)
        assertEquals(4, updatedReal.dayOfWeek)
        assertEquals(55L, updatedReal.sessionId)
    }

    @Test
    fun lateResolvedDurationPersistsViaMax() {
        val db = freshDb()
        val store = HistoryStore(db)
        val unknown = Track("u1", "YouTube", "Interlude", Artist("Artist"), durationMs = 0L, availability = Availability.Stream)
        val resolved = unknown.copy(durationMs = 18_000L)

        store.recordEvent(PlayRecord(unknown, 10_000L, 10_000L, outcome = ListenOutcome.EarlySkip))
        assertEquals(0L, store.recentPositiveEvents(10).size.toLong())
        store.updatePlayOutcome(resolved, 10_000L, 18_000L, ListenOutcome.Complete, isReplay = false)

        val stored = store.recentPositiveEvents(10).single()
        assertEquals(18_000L, stored.track.durationMs)
        assertEquals(18_000L, stored.playTimeMs)
        assertEquals(ListenOutcome.Complete, stored.outcome)

        // Passing 0 duration later must never overwrite a known duration.
        store.updatePlayOutcome(unknown, 10_000L, 18_000L, ListenOutcome.Complete, isReplay = false)
        assertEquals(18_000L, store.recentPositiveEvents(10).single().track.durationMs)
    }

    @Test
    fun heavySkippingDoesNotEvictOlderPositiveEvents() {
        val db = freshDb()
        val store = HistoryStore(db)
        val now = 20L * 24L * 60L * 60L * 1000L
        val weekAgo = now - RecommendationEngine.WEEK_MS

        val oldReal = Track("real1", "YouTube", "Loved Classic", Artist("Fav"), durationMs = 200_000L, availability = Availability.Stream)
        store.recordEvent(PlayRecord(oldReal, weekAgo - 5_000L, 190_000L, outcome = ListenOutcome.Complete))

        // Insert 1 old skip outside the window and 12 recent skips inside the window.
        val oldSkip = Track("oldsk", "YouTube", "Old Skip", Artist("Old"), durationMs = 200_000L, availability = Availability.Stream)
        store.recordEvent(PlayRecord(oldSkip, weekAgo - 1_000L, 2_000L, outcome = ListenOutcome.InstantSkip))
        for (i in 1..12) {
            val skip = Track("sk$i", "YouTube", "Skip $i", Artist("Spam"), durationMs = 200_000L, availability = Availability.Stream)
            store.recordEvent(PlayRecord(skip, now - (13 - i) * 1_000L, 2_500L, outcome = ListenOutcome.InstantSkip))
        }

        // Combined recentEvents(10) drops the older real listen, whereas recentHistoryForRanking keeps both.
        assertFalse(store.recentEvents(10).any { it.track.id == "real1" })
        val combined = store.recentHistoryForRanking(skipSinceMs = weekAgo, positiveLimit = 10L, skipLimit = 10L)
        assertTrue(combined.any { it.track.id == "real1" && it.outcome == ListenOutcome.Complete })
        assertFalse(combined.any { it.track.id == "oldsk" }, "Skips older than skipSinceMs must be excluded")
        assertEquals(10, combined.count { it.outcome.isSkip })
        assertEquals(1, combined.count { it.outcome.isPositive })
    }
}
