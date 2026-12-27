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
}
