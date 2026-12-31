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

    @Test fun parsesEnhancedWordTimingAndPreservesUnicodeAndRtl() {
        val lrc = """
            [00:10.00]<00:10.00>Quiet <00:10.50>lanterns, <00:11.10>bright!
            [00:14.00]<00:14.00>مرحبا <00:14.60>بالليل
            [00:18.00]<00:18.00>धीमी <00:18.55>धुन
        """.trimIndent()
        val lines = LrcParser.parse(lrc)
        assertEquals(3, lines.size)
        val first = lines[0]
        assertEquals("Quiet lanterns, bright!", first.text)
        assertEquals(3, first.words.size)
        assertEquals(0, first.reachedCharOffset(9_999L))
        assertEquals("Quiet", first.text.substring(0, first.reachedCharOffset(10_200L)))
        assertEquals("Quiet lanterns,", first.text.substring(0, first.reachedCharOffset(10_700L)))
        assertEquals("Quiet lanterns, bright!", first.text.substring(0, first.reachedCharOffset(11_500L)))
        assertEquals("مرحبا بالليل", lines[1].text)
        assertEquals(2, lines[1].words.size)
        assertEquals("धीमी धुन", lines[2].text)
        assertEquals(2, lines[2].words.size)
    }

    @Test fun malformedWordTimingsFallBackCleanlyToLineSync() {
        val lrc = """
            [00:10.00]<00:11.00>Back <00:10.20>order
            [00:15.00]<00:12.00>Too <00:15.50>early
            [00:20.00]<00:20.00>Clean <00:20.40>line
            [00:25.00][00:40.00]<00:25.00>Repeated <00:25.50>line
        """.trimIndent()
        val lines = LrcParser.parse(lrc)
        assertEquals(5, lines.size)
        assertEquals("Back order", lines[0].text)
        assertTrue(lines[0].words.isEmpty(), "Descending word timestamps must fall back to line sync")
        assertEquals("Too early", lines[1].text)
        assertTrue(lines[1].words.isEmpty(), "Word timestamp earlier than line must fall back")
        assertEquals(2, lines[2].words.size)
        assertEquals("Repeated line", lines[3].text)
        assertTrue(lines[3].words.isEmpty(), "Multi-stamp repeated line must not reuse one word clock")
        assertEquals("Repeated line", lines[4].text)
        assertTrue(lines[4].words.isEmpty())
    }

    @Test fun diskCacheReadsLegacyJsonWithoutWordsField() {
        val dir = Files.createTempDirectory("orphic-lyrics-legacy").toFile()
        val file = dir.resolve("lyrics_cache.json")
        try {
            file.writeText("""{"YouTube:old":{"lines":[{"timeMs":1000,"text":"Legacy line"}],"synced":true,"plain":"Legacy line"}}""")
            val cached = assertNotNull(LyricsDiskCache(file).get("YouTube:old"))
            assertTrue(cached.synced)
            assertEquals("Legacy line", cached.lines.single().text)
            assertTrue(cached.lines.single().words.isEmpty())
        } finally {
            file.delete()
            dir.delete()
        }
    }

    @Test fun fetchesRealWordTimingsFromLyricsPlusSyllabusAndRejectsMalformed() = runBlocking {
        val engine = MockEngine { request ->
            if (request.url.host.contains("lrclib")) {
                respond("[]", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond(
                    """{
                      "lyrics": [
                        {
                          "time": 1000,
                          "text": "Silver rain",
                          "syllabus": [
                            {"time": 1000, "duration": 400, "text": "Silver "},
                            {"time": 1400, "duration": 500, "text": "rain"}
                          ]
                        },
                        {
                          "time": 3000,
                          "text": "Broken order",
                          "syllabus": [
                            {"time": 3500, "duration": 300, "text": "Broken "},
                            {"time": 3100, "duration": 300, "text": "order"}
                          ]
                        }
                      ]
                    }""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        try {
            val track = Track("lp1", "YouTube", "Original Song", Artist("Synthetic Artist"),
                durationMs = 60_000L, availability = Availability.Stream)
            val result = assertNotNull(LyricsClient(client, { 0L }).forTrack(track))
            assertTrue(result.synced)
            assertTrue(result.hasWordTiming)
            assertEquals(2, result.lines[0].words.size)
            assertEquals("Silver", result.lines[0].text.substring(0, result.lines[0].reachedCharOffset(1_200L)))
            assertEquals("Silver rain", result.lines[0].text.substring(0, result.lines[0].reachedCharOffset(1_500L)))
            assertTrue(result.lines[1].words.isEmpty(), "Malformed syllabus must fall back cleanly to line sync")
        } finally {
            client.close()
        }
        Unit
    }
}
