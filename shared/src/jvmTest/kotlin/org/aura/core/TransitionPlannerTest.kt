package org.aura.core

import kotlin.test.*

class TransitionPlannerTest {
    @Test fun transitionsRespectGaplessAlbumsLiveLowPowerAndMeasuredSmartMix() {
        val a = AcousticProfile(bpm = 120.0, beatConfidence = 0.8, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8, introMs = 3_000L, outroMs = 5_000L)
        val b = AcousticProfile(bpm = 122.0, beatConfidence = 0.8, camelotNumber = 9, camelotMajor = true, keyConfidence = 0.8, introMs = 4_000L, outroMs = 4_000L)

        assertEquals(0L, TransitionPlanner.overlapMs(TransitionMode.Gapless, 5, a, b))
        assertEquals(5_000L, TransitionPlanner.overlapMs(TransitionMode.Crossfade, 5, a, b))
        assertEquals(0L, TransitionPlanner.overlapMs(TransitionMode.Crossfade, 5, a, b, sameAlbum = true))
        assertEquals(0L, TransitionPlanner.overlapMs(TransitionMode.SmartMix, 5, a, b, isLive = true))
        assertEquals(0L, TransitionPlanner.overlapMs(TransitionMode.SmartMix, 5, a, b, lowPower = true))

        val measured = TransitionPlanner.overlapMs(TransitionMode.SmartMix, 0, a, b)
        assertTrue(measured in 1_500L..8_000L)
        // Without measured data, SmartMix falls back honestly to the configured crossfade (0 = gapless).
        assertEquals(0L, TransitionPlanner.overlapMs(TransitionMode.SmartMix, 0, null, null))
        assertEquals(3_000L, TransitionPlanner.overlapMs(TransitionMode.SmartMix, 3, null, null))

        assertTrue(SoundProfile(transitionMode = TransitionMode.Gapless, fadeSeconds = 0).isGaplessActive)
        assertTrue(SoundProfile(transitionMode = TransitionMode.Crossfade, fadeSeconds = 0).isGaplessActive)
        assertFalse(SoundProfile(transitionMode = TransitionMode.Crossfade, fadeSeconds = 3).isGaplessActive)
        assertFalse(SoundProfile(transitionMode = TransitionMode.SmartMix, fadeSeconds = 0).isGaplessActive)
    }
}
