package org.aura.core

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioSignalTest {
    @Test fun losslessAndHiResSignalsReportHonestly() {
        val hiRes = AudioSignal(
            mimeType = "audio/flac",
            sampleRateHz = 96_000,
            bitDepth = 24,
            channels = 2,
            outputSampleRateHz = 96_000,
            outputBitDepth = 24,
            outputChannels = 2,
            outputMixerVerified = true,
        )
        assertTrue(hiRes.isLossless)
        assertTrue(hiRes.isHiRes)
        assertEquals("Hi-Res lossless source", hiRes.qualityClass)
        assertEquals("24-bit · 96000 Hz · Stereo", hiRes.outputFormatLabel())
        assertTrue(hiRes.badge()!!.contains("HI-RES FLAC"))
        assertTrue(hiRes.badge()!!.contains("24-bit"))
        assertTrue(hiRes.badge()!!.contains("96 kHz"))

        val cd = AudioSignal(mimeType = "audio/flac", sampleRateHz = 44_100, bitDepth = 16, channels = 2)
        assertTrue(cd.isLossless)
        assertFalse(cd.isHiRes)
        assertEquals("Lossless source", cd.qualityClass)
        assertNull(cd.outputFormatLabel())

        val opus = AudioSignal(mimeType = "audio/opus", bitrateKbps = 160, sampleRateHz = 48_000, channels = 2)
        assertFalse(opus.isLossless)
        assertFalse(opus.isHiRes)
        assertEquals("Lossy source", opus.qualityClass)
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test fun independentWifiAndMobileAudioQualityAndLegacyDecode() {
        val legacy = json.decodeFromString(Listening.serializer(), """{"audioQuality":"PreferLossless"}""")
        assertEquals(AudioQuality.PreferLossless, legacy.audioQuality)
        assertNull(legacy.mobileAudioQuality)
        assertEquals(AudioQuality.PreferLossless, legacy.effectiveAudioQuality(metered = false))
        assertEquals(AudioQuality.PreferLossless, legacy.effectiveAudioQuality(metered = true))

        val split = legacy.copy(mobileAudioQuality = AudioQuality.DataSaver)
        assertEquals(AudioQuality.PreferLossless, split.effectiveAudioQuality(metered = false))
        assertEquals(AudioQuality.DataSaver, split.effectiveAudioQuality(metered = true))
    }

    @Test fun adaptiveNetworkTierAndTransientRecoveryClassification() {
        assertEquals(NetworkTier.Offline, NetworkTier.from(online = false, metered = false, bandwidthKbps = 50_000))
        assertEquals(NetworkTier.Constrained, NetworkTier.from(online = true, metered = false, bandwidthKbps = 512))
        assertEquals(NetworkTier.Constrained, NetworkTier.from(online = true, metered = true, bandwidthKbps = 2_000))
        assertEquals(NetworkTier.Standard, NetworkTier.from(online = true, metered = true, bandwidthKbps = 12_000))
        assertEquals(NetworkTier.Standard, NetworkTier.from(online = true, metered = false, bandwidthKbps = 2_500))
        assertEquals(NetworkTier.Fast, NetworkTier.from(online = true, metered = false, bandwidthKbps = 25_000))

        assertTrue(httpFailure(408).retryOnce)
        assertTrue(httpFailure(500).retryOnce)
        assertTrue(httpFailure(502).retryOnce)
        assertTrue(httpFailure(504).retryOnce)
        assertFalse(httpFailure(429).retryOnce)
        assertFalse(httpFailure(503).retryOnce)
        assertFalse(httpFailure(401).retryOnce)
        assertFalse(httpFailure(403).retryOnce)
        assertFalse(httpFailure(404).retryOnce)
    }
}
