package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.aura.db.AuraDatabase
import kotlin.test.*

class DiscoveryRotationTest {
    private val now = 500 * TasteEngine.DAY_MS
    private fun track(id: String, artist: String = "Artist $id", title: String = "Title $id") =
        Track(id, "YouTube", title, Artist(artist), durationMs = 180_000L, availability = Availability.Stream)

    @Test fun durableFavouritesSurviveHeavyListeningWithoutInventingSessions() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            AuraDatabase.Schema.create(driver)
            val store = HistoryStore(AuraDatabase(driver))
            val old = track("old")
            val rejected = track("rejected")
            for (days in listOf(160, 130)) for (song in listOf(old, rejected)) {
                store.recordPlay(song, now - days * TasteEngine.DAY_MS, 175_000, outcome = ListenOutcome.Complete)
            }
            store.recordEvent(PlayRecord(rejected, now - 1, 2_000, outcome = ListenOutcome.InstantSkip))
            repeat(610) { store.recordPlay(track("loop"), now - 1000 - it, 170_000, outcome = ListenOutcome.Complete) }
            val durable = store.durableTracks(now)
            assertEquals(listOf(old), durable.map { it.track })
            val events = store.recentPositiveEvents(600)
            val snapshot = TasteEngine.snapshot(Listening(), events, now, durable = durable)
            assertEquals(600, snapshot.totalPlays)
            assertTrue(snapshot.sessionEvents.none { it.track == old })
            assertTrue(SmartSectionPlanner.requests(snapshot, Listening(), now, 12)
                .any { it.kind == SmartSection.Rediscover && old in it.seeds })
            assertTrue(TasteEngine.snapshot(Listening(pauseHistory = true), events, now, durable = durable).durableDays.isEmpty())
        } finally { driver.close() }
    }

    @Test fun timeOfDayChangesArtistPreferenceAndSkipHistoryIsNotPeakCompletion() {
        val morning = track("morning")
        val evening = track("evening")
        val records = listOf(
            PlayRecord(morning, now - 3, 180_000, 8, outcome = ListenOutcome.Complete),
            PlayRecord(evening, now - 2, 180_000, 19, outcome = ListenOutcome.Complete),
            PlayRecord(morning, now - 1, 1_000, 19, outcome = ListenOutcome.InstantSkip),
        )
        val taste = TasteEngine.snapshot(Listening(), records, now)
        assertTrue(taste.contextMatch(morning, 8) > taste.contextMatch(evening, 8))
        assertTrue(taste.contextMatch(morning, 19) < taste.contextMatch(evening, 19))
        assertEquals(0.5, taste.signal(morning)?.completionRate)
        assertTrue(taste.coolingDown(morning.copy(id = "other", title = morning.title + " (Official Audio)")))
    }

    @Test fun refreshRotatesSeenPicksAndPreservesDifferentVersionsAndArtists() {
        val songs = (1..24).map { track(it.toString()) }
        val request = SectionRequest(SmartSection.DiscoverWeekly, "weekly", "Weekly", "")
        fun rank(rotation: RotationHistory) = SmartSectionPlanner.rank(request, songs,
            TasteEngine.snapshot(Listening(), nowMs = now, rotation = rotation), Listening(), now, 12, limit = 8)
        val first = rank(RotationHistory()).map { it.track }
        val memory = RotationHistory().remember(first, now)
        assertTrue(rank(memory).none { it.track in first })
        val song = first.first()
        assertEquals(0.0, memory.penalty(song, now + DiscoveryRotation.WINDOW))
        assertEquals(0.0, memory.penalty(song.copy(artist = Artist("Another")), now))
        assertEquals(0.0, memory.penalty(song.copy(title = song.title + " (Live)"), now))
        val alias = song.copy(id = "copy", title = song.title + " (Official Video)")
        assertTrue(memory.penalty(alias, now) > 0)
        fun row(id: String, item: Track) = RecommendationSection(id, SmartSection.MadeForYou, id,
            cards = listOf(RecommendationCard(item, id)))
        assertEquals(1, SessionPicks.distinctRows(listOf(row("a", song), row("b", alias))).size)
    }

    @Test fun radioRemembersAcrossRestartsStopsOnTokenCyclesAndKeepsFreshTracks() = runBlocking {
        val file = Files.createTempDirectory("rotation").resolve("model.json").toFile()
        try {
            val old = track("old")
            val seed = track("seed")
            val fresh = track("fresh")
            RecommendationTasteStore(file).update { it.copy(rotation = it.rotation.remember(listOf(old), now, true)) }
            assertFalse(file.readText().contains(old.title))
            val memory = RecommendationTasteStore(file).load().rotation
            assertEquals(now, memory.lastQueued(old, now))
            val snapshot = TasteEngine.snapshot(Listening(), nowMs = now, rotation = memory)
            val tokens = mutableListOf<String?>()
            val page = assertNotNull(selectRadioPage(seed, listOf(seed), Listening(), snapshot,
                emptySet(), emptySet(), emptyList(), null, { true }) { token ->
                tokens += token
                when (token) {
                    null -> RadioPage(listOf(old), "more")
                    "more" -> RadioPage(listOf(seed, old), "again")
                    else -> RadioPage(listOf(fresh), "more")
                }
            })
            assertEquals(listOf(null, "more", "again"), tokens)
            assertNull(page.continuation)
            assertEquals(fresh, page.tracks.first())
            RecommendationTasteStore(file).clear()
            assertTrue(RecommendationTasteStore(file).load().rotation.radio.isEmpty())
        } finally { file.parentFile.deleteRecursively() }
    }
}
