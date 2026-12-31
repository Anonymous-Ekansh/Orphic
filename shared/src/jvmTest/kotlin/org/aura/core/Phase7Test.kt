package org.aura.core

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Phase7Test {
    private fun track(id: String, title: String = id) = Track(
        provider = "Local",
        id = id,
        title = title,
        artist = Artist("Artist $id"),
        durationMs = 180_000L,
        availability = Availability.Local,
    )

    @Test
    fun romanizerHandlesDevanagariGurmukhiHangulAndKana() {
        assertTrue(LyricRomanizer.hasNonLatinScript("दिल की बात"))
        assertTrue(LyricRomanizer.hasNonLatinScript("ਮਿੱਟੀ ਦੀ ਖੁਸ਼ਬੂ"))
        assertTrue(LyricRomanizer.hasNonLatinScript("사랑해"))
        assertTrue(LyricRomanizer.hasNonLatinScript("きって サクラ"))
        assertFalse(LyricRomanizer.hasNonLatinScript("Perfect tonight"))

        assertEquals("dil ki bat", LyricRomanizer.romanize("दिल की बात"))
        assertEquals("mitti", LyricRomanizer.romanize("ਮਿੱਟੀ"))
        assertEquals("saranghae", LyricRomanizer.romanize("사랑해"))
        assertEquals("kitte sakura", LyricRomanizer.romanize("きって サクラ"))
        assertEquals("hello world", LyricRomanizer.romanize("hello world"))
    }

    @Test
    fun harmonicQueueKeepsPlayedAndUnmeasuredTracksAndOrdersMeasured() {
        val anchor = track("a")
        val far = track("far")
        val close = track("close")
        val mid = track("mid")
        val raw = track("raw")
        val acoustic = mapOf(
            downloadKey(anchor) to AcousticProfile(bpm = 100.0, beatConfidence = 0.8, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8),
            downloadKey(far) to AcousticProfile(bpm = 138.0, beatConfidence = 0.8, camelotNumber = 2, camelotMajor = false, keyConfidence = 0.8),
            downloadKey(close) to AcousticProfile(bpm = 102.0, beatConfidence = 0.8, camelotNumber = 8, camelotMajor = true, keyConfidence = 0.8),
            downloadKey(mid) to AcousticProfile(bpm = 108.0, beatConfidence = 0.8, camelotNumber = 9, camelotMajor = true, keyConfidence = 0.8),
        )
        val queue = listOf(track("played"), anchor, far, raw, close, mid)
        assertEquals(3, HarmonicQueue.countMeasuredUpcoming(queue, acoustic, startIndex = 1))

        val sorted = HarmonicQueue.order(queue, acoustic, startIndex = 1)
        assertEquals(listOf("played", "a", "close", "mid", "far", "raw"), sorted.map { it.id })
    }

    @Test
    fun shelfDisplayTitleStripsSuffixNoiseWithoutMutatingMetadata() {
        assertEquals(
            "Until I Found You",
            shelfDisplayTitle("Until I Found You (with Em Beihold) - Em Beihold Version"),
        )
        assertEquals(
            "Dooron Dooron",
            shelfDisplayTitle("Dooron Dooron - Unplugged | Official Video"),
        )
        val long = shelfDisplayTitle("A Very Long Track Title That Keeps Going And Going Forever")
        assertTrue(long.length <= 34 && long.endsWith("…"), long)
    }

    @Test
    fun lastFmAuthStoreRoundTripsAndClearsCorruptData() {
        val tmp = File.createTempFile("lastfm_test", ".bin").apply { deleteOnExit() }
        val xor = object : SecretCipher {
            override fun encrypt(plain: ByteArray) = plain.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
            override fun decrypt(cipher: ByteArray) = cipher.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
        }
        val store = LastFmAuthStore(tmp, xor)
        val creds = LastFmCredentials(apiKey = "k123", apiSecret = "s456", sessionKey = "sk789")
        store.save(creds)
        assertEquals(creds, store.load())

        tmp.writeBytes(byteArrayOf(1, 2, 3))
        assertEquals(null, store.load())
        assertFalse(tmp.exists())
    }
}
