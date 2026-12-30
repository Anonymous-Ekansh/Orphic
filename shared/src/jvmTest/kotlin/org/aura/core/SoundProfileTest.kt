package org.aura.core

import kotlin.math.*
import kotlin.test.*

class SoundProfileTest {
    @Test fun autoEqIsAtomicAndMatchesTheSpecifiedGain() {
        val input = "Preamp: -6 dB\nFilter 1: ON PK Fc 1000 Hz Gain 3 dB Q 1.41"
        val profile = AutoEq.import(input, "Headphones", SoundProfile())
        assertEquals(profile, SoundProfile.decode(profile.encode()))
        assertFails { AutoEq.import(input + "\nFilter 2: ON PK", "Broken", profile) }
        assertFails { AutoEq.import(input.replace("1.41", "0"), "Bad Q", profile) }
        val filter = ToneFilter(profile, 48000)
        var peak = 0.0
        repeat(4800) {
            filter.process(sin(it * PI / 24), 0.0)
            if (it > 2400) peak = max(peak, abs(filter.left))
            assertEquals(0.0, filter.right)
        }
        assertEquals(-3.0, 20 * log10(peak), .01)
    }

    @Test fun monoPrecedesBalanceAndContainersAreNotCodecClaims() {
        val filter = ToneFilter(SoundProfile(mono = true, balance = -50), 44100)
        filter.process(10.0, 30.0)
        assertEquals(20.0, filter.left)
        assertEquals(10.0, filter.right)
        assertEquals("Unknown", AudioSignal(mimeType = "audio/wav").qualityClass)
        assertNull(AudioSignal(mimeType = "audio/mp4").badge())
    }

    @Test fun savedHeadphoneCurvesPreserveTheCurrentRoute() {
        val wired = SoundProfile(balance = 40, fadeSeconds = 8, mono = true)
        val imported = AutoEq.import("Preamp: -4 dB\nFilter 1: ON PK Fc 450 Hz Gain 3 dB Q 1", "Studio", SoundProfile())
        val applied = wired.withHeadphone(imported)
        assertEquals(40, applied.balance)
        assertEquals(8, applied.fadeSeconds)
        assertTrue(applied.mono && applied.enabled)
        assertEquals(imported.bands, applied.bands)
        assertEquals("Studio", applied.headphone)
    }

    @Test fun untaggedAudioAttenuatesWithoutBoostingQuietPassagesOrClippingEq() {
        assertEquals(-5.5f, replayGainDb("-5.50 dB"))
        assertNull(replayGainDb("NaN"))
        assertNull(replayGainDb("6 dB gain"))
        val levels = StereoLeveler(8000)
        // Three full 400 ms windows. Avoid mixing the quiet and loud test signals in one block.
        repeat(9600) { assertEquals(1.0, levels.scale(100.0, 100.0, true)) }
        // Include the measured sample in the eighth full loud window.
        repeat(8 * 3200 - 1) { levels.scale(16500.0, -16500.0, true) }
        val gain = levels.scale(16500.0, -16500.0, true)
        assertEquals(0.25, gain, 0.002)
        repeat(16000) { levels.scale(0.0, 0.0, true) }
        assertEquals(gain, levels.scale(0.0, 0.0, true), 0.002)
        val limiter = StereoLeveler(48000)
        assertTrue(limiter.scale(70000.0, -140000.0, false) * 140000.0 <= 32767.01)
    }
}
