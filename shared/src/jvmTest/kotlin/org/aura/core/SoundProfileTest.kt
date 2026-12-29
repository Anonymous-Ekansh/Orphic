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
}
