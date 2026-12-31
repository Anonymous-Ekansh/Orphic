package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioSignalTest {
    @Test fun losslessAndHiResSignalsReportHonestly() {
        val hiRes = AudioSignal(mimeType = "audio/flac", sampleRateHz = 96_000, bitDepth = 24, channels = 2)
        assertTrue(hiRes.isLossless)
        assertTrue(hiRes.isHiRes)
        assertEquals("Hi-Res lossless source", hiRes.qualityClass)
        assertTrue(hiRes.badge()!!.contains("HI-RES FLAC"))
        assertTrue(hiRes.badge()!!.contains("24-bit"))
        assertTrue(hiRes.badge()!!.contains("96 kHz"))

        val cd = AudioSignal(mimeType = "audio/flac", sampleRateHz = 44_100, bitDepth = 16, channels = 2)
        assertTrue(cd.isLossless)
        assertFalse(cd.isHiRes)
        assertEquals("Lossless source", cd.qualityClass)

        val opus = AudioSignal(mimeType = "audio/opus", bitrateKbps = 160, sampleRateHz = 48_000, channels = 2)
        assertFalse(opus.isLossless)
        assertFalse(opus.isHiRes)
        assertEquals("Lossy source", opus.qualityClass)
    }
}
