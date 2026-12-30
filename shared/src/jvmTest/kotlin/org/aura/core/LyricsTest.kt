package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.*

class LyricsTest {
    @Test fun cardUsesSelectedOccurrenceAndStopsAtLastNonBlankLine() {
        val lyrics = Lyrics(listOf("A", "B", "A", " ", " C ", "D").map { LyricLine(null, it) }, false)
        assertEquals(listOf("A", "C"), lyrics.cardLines(2, 2))
        assertEquals(listOf("D"), lyrics.cardLines(5, 8))
        assertTrue(lyrics.cardLines(-1, 1).isEmpty())
        val synced = Lyrics(List(20) { LyricLine(it * 1000L, "row $it") }, true)
        assertEquals((4..11).map { "row $it" }, synced.cardLines(4, 20))
    }

    @Test fun parsesTimestampsMetadataAndRepeatedLines() {
        val lrc = """
            [ar:Arijit Singh]
            [ti:Kesariya]
            [00:12.34] First line
            [00:15.5] Second line
            [00:20.125][01:00.00] Repeated
            [00:25.00]
            [00:30] Third line
        """.trimIndent()
        val lines = LrcParser.parse(lrc)
        assertEquals(listOf(12_340L, 15_500L, 20_125L, 30_000L, 60_000L), lines.map { it.timeMs })
        assertEquals(listOf("First line", "Second line", "Repeated", "Third line", "Repeated"), lines.map { it.text })
    }

    @Test fun picksSyncedMatchWithClosestDuration() {
        val candidates = listOf(
            LyricCandidate("Kesariya", "Arijit Singh", 268.0, "[00:01.00] synced", null, false),
            LyricCandidate("Kesariya", "Arijit Singh", 100.0, "[00:01.00] wrong", null, false),
            LyricCandidate("Kesariya", "Other", 268.0, null, "plain only", false),
        )
        val best = assertNotNull(pickLyrics(candidates, 269_000L, "Kesariya", "Arijit Singh"))
        assertEquals("[00:01.00] synced", best.synced)
        assertTrue(best.usable)
        assertNull(pickLyrics(listOf(LyricCandidate("X", "Y", 1.0, null, " ", false)), 1000, "X", "Y"))
    }

    @Test fun fetchesSyncedLyricsAndCachesThem() = runBlocking {
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            when (request.url.parameters["track_name"]) {
                "Kesariya" -> respond(
                    """[{"trackName":"Kesariya","artistName":"Arijit Singh","duration":268.0,
                       "syncedLyrics":"[00:01.50] Line one\n[00:05.00] Line two","plainLyrics":"Line one\nLine two"}]""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
                else -> respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        try {
            var now = 1_000_000L
            val lyrics = LyricsClient(client, { now })
            val track = Track("v1", "YouTube", "Kesariya (From \"Brahmastra\")", Artist("Arijit Singh"),
                durationMs = 269_000L, availability = Availability.Stream)
            val result = assertNotNull(lyrics.forTrack(track))
            assertTrue(result.synced)
            assertEquals(listOf("Line one", "Line two"), result.lines.map { it.text })
            assertEquals(1_500L, result.lines.first().timeMs)
            lyrics.forTrack(track)
            assertEquals(1, requests)
            now += 3_600_001L
            lyrics.forTrack(track)
            assertEquals(2, requests)
        } finally {
            client.close()
        }
        Unit
    }

    @Test fun diskCacheServesLyricsOfflineAndEnforcesBound() = runBlocking {
        val dir = Files.createTempDirectory("orphic-lyrics").toFile()
        val file = dir.resolve("lyrics_cache.json")
        try {
            val cache = LyricsDiskCache(file, maxEntries = 2)
            val l1 = Lyrics(listOf(LyricLine(1000L, "Hello")), synced = true)
            val l2 = Lyrics(listOf(LyricLine(2000L, "World")), synced = true)
            val l3 = Lyrics(listOf(LyricLine(3000L, "Third")), synced = true)
            cache.put("YouTube:a", l1)
            cache.put("YouTube:b", l2)
            cache.put("YouTube:c", l3)
            val reopened = LyricsDiskCache(file, maxEntries = 2)
            assertEquals(2, reopened.count())
            assertNull(reopened.get("YouTube:a"))
            assertEquals(l2, reopened.get("YouTube:b"))
            assertEquals(l3, reopened.get("YouTube:c"))

            // Offline fallback returns cached lyrics even when network fails.
            val failingClient = HttpClient(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) }) {
                install(HttpTimeout)
            }
            try {
                val track = Track("b", "YouTube", "Song B", Artist("Artist"), availability = Availability.Stream)
                val served = LyricsClient(failingClient, { 0L }, reopened).forTrack(track)
                assertEquals(l2, served)
            } finally {
                failingClient.close()
            }
        } finally {
            file.delete()
            dir.delete()
        }
        Unit
    }
}
