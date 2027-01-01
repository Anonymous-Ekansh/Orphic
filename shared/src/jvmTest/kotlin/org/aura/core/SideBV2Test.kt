package org.aura.core

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.*

class SideBV2Test {
    private fun song(id: String, artist: String, title: String, durationMs: Long = 210_000L) = Track(
        id = id,
        provider = "YouTube",
        title = title,
        artist = Artist(artist),
        durationMs = durationMs,
        availability = Availability.Stream,
    )

    @Test fun acousticAnalyzerMeasuresSyntheticSignalAndScoresCompatibility() {
        val sr = 11_025
        val seconds = 8
        val samples = FloatArray(sr * seconds) { i ->
            val t = i.toDouble() / sr
            val beatPhase = (t * 2.0) % 1.0 // 120 BPM pulse
            val env = if (beatPhase < 0.08) 1.0 else 0.15
            (sin(2.0 * PI * 440.0 * t) * env * 0.5).toFloat()
        }
        val profile = assertNotNull(AcousticAnalyzer.analyzePcm(samples, sr, analyzedAtMs = 1L))
        assertTrue(profile.loudnessDb in -30.0..-3.0)
        assertTrue(profile.energy in 0.1..1.0)
        assertNull(AcousticAnalyzer.analyzePcm(FloatArray(500), sr)) // too short
        assertNull(AcousticAnalyzer.analyzePcm(FloatArray(sr * 3), sr)) // pure silence

        val a = AcousticProfile(bpm = 120.0, beatConfidence = 0.7, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8, loudnessDb = -10.0, energy = 0.4, introMs = 3_000L, outroMs = 4_000L)
        val b = AcousticProfile(bpm = 122.0, beatConfidence = 0.7, camelotNumber = 9, camelotMajor = true, keyConfidence = 0.8, loudnessDb = -10.5, energy = 0.8, introMs = 3_500L, outroMs = 4_000L)
        val tr = AcousticAnalyzer.transition(a, b)
        assertTrue(tr.bpmCompatible)
        assertTrue(tr.keyCompatible)
        assertTrue(tr.score > 0.85)
        assertEquals(1, AcousticAnalyzer.camelotDistance(12, true, 1, true))
    }

    @Test fun durationUsesActualShortTracksRatherThanAThreeMinuteAverage() {
        val tracks = (0..20).map { song("t$it", "Artist $it", "Track $it", durationMs = 90_000L) }
        val plan = assertIs<SideBOutcome.Ready>(SideBPlanner.plan(
            tracks.first(), tracks.last(), tracks.drop(1).dropLast(1), Listening(),
            options = SideBOptions(duration = SideBDuration.M15),
        )).plan
        assertEquals(900_000L, plan.totalDurationMs)
        val a = AcousticProfile(durationMs = 10_000, endBeatOffsetMs = 100, endBpm = 120.0, outroMeasured = true)
        val b = AcousticProfile(bpm = 120.0, beatOffsetMs = 0)
        assertEquals(1900L, AcousticAnalyzer.transition(a, b).recommendedOverlapMs)
    }

    @Test fun optionsFilterOfflineOnlyFollowEnergyCurveAndAvoidFakeAcousticClaims() {
        val opener = song("op", "Start", "Opening", durationMs = 200_000L)
        val closer = song("cl", "End", "Closing", durationMs = 200_000L)
        val low = song("lo", "Mid A", "Calm")
        val high = song("hi", "Mid B", "Peak")
        val offlineTrack = song("off", "Mid C", "Saved Offline")

        val metadataOnly = assertIs<SideBOutcome.Ready>(
            SideBPlanner.plan(
                opener, closer, listOf(low, high, offlineTrack), Listening(),
                options = SideBOptions(availability = SideBAvailability.DownloadedOnly),
                isOfflineAvailable = { it.id == "off" },
            ),
        ).plan
        assertEquals(listOf("op", "off", "cl"), metadataOnly.tracks.map { it.id })
        assertEquals(0, metadataOnly.acousticMatchCount)
        assertTrue(metadataOnly.reasons.values.none { it.contains("BPM") || it.contains("measured") })

        val acoustics = mapOf(
            downloadKey(opener) to AcousticProfile(bpm = 100.0, beatConfidence = 0.8, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8, energy = 0.25),
            downloadKey(low) to AcousticProfile(bpm = 105.0, beatConfidence = 0.8, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8, energy = 0.35),
            downloadKey(high) to AcousticProfile(bpm = 128.0, beatConfidence = 0.8, camelotNumber = 9, camelotMajor = true, keyConfidence = 0.8, energy = 0.85),
            downloadKey(closer) to AcousticProfile(bpm = 130.0, beatConfidence = 0.8, camelotNumber = 9, camelotMajor = true, keyConfidence = 0.8, energy = 0.90),
        )
        val rising = assertIs<SideBOutcome.Ready>(
            SideBPlanner.plan(
                opener, closer, listOf(high, low), Listening(),
                options = SideBOptions(energyCurve = SideBEnergyCurve.Rising),
                acoustic = acoustics,
            ),
        ).plan
        assertEquals(listOf("op", "lo", "hi", "cl"), rising.tracks.map { it.id })
        assertEquals(3, rising.acousticMatchCount)
        assertTrue(rising.reasons.values.any { it.contains("measured") })
        assertEquals(4, SideBOptions(duration = SideBDuration.M15).targetTrackCount(10))
        assertEquals(25, SideBOptions(duration = SideBDuration.M90).targetTrackCount(10))

        // swapOne and refreshRemaining must preserve plan.options (OfflineOnly) instead of falling back to Online.
        val onlineExtra = song("onl", "Mid D", "Online Only")
        val swapped = SideBPlanner.swapOne(
            plan = metadataOnly,
            intermediateIndex = 0,
            candidates = listOf(low, high, offlineTrack, onlineExtra),
            listening = Listening(),
            isOfflineAvailable = { it.id == "off" },
        )
        assertIs<SideBSwapResult.Unavailable>(swapped)
        val refreshed = SideBPlanner.refreshRemaining(
            plan = metadataOnly,
            lockedIntermediateIndices = emptySet(),
            candidates = listOf(low, high, offlineTrack, onlineExtra),
            listening = Listening(),
            isOfflineAvailable = { it.id == "off" },
        )
        assertEquals(listOf("op", "off", "cl"), refreshed.tracks.map { it.id })

        // Truncated 8s decode of a 240s track must NOT claim outroMeasured.
        val sr = 11_025
        val samples = FloatArray(sr * 8) { i -> (sin(2.0 * PI * 440.0 * i / sr) * 0.4).toFloat() }
        val trunc = assertNotNull(AcousticAnalyzer.analyzePcm(samples, sr, fullDurationMs = 240_000L, analyzedAtMs = 2L))
        assertFalse(trunc.outroMeasured)
        assertEquals(0L, trunc.outroMs)
        val full = assertNotNull(AcousticAnalyzer.analyzePcm(samples, sr, fullDurationMs = 8_000L, analyzedAtMs = 2L))
        assertTrue(full.outroMeasured)
    }
}
