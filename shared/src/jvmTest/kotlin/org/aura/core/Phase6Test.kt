package org.aura.core

import kotlin.test.*

class Phase6Test {
    @Test fun vocalReductionCancelsCenterAndKeepsStereoSides() {
        val (centerL, centerR) = SoundProfile.reduceVocals(0.8, 0.8)
        assertEquals(0.0, centerL, 1e-9)
        assertEquals(0.0, centerR, 1e-9)

        val (sideL, sideR) = SoundProfile.reduceVocals(0.8, -0.8)
        assertEquals(0.8, sideL, 1e-9)
        assertEquals(-0.8, sideR, 1e-9)

        val profile = SoundProfile(vocalReduction = true)
        assertTrue(SoundProfile.decode(profile.encode()).vocalReduction)
    }

    @Test fun librarySortAlbumOrdersByAlbumThenTitleWithBlankLast() {
        val a = Track("1", "Device", "Zebra", Artist("X"), album = Album("Alpha"), availability = Availability.Local)
        val b = Track("2", "Device", "Apple", Artist("X"), album = Album("Alpha"), availability = Availability.Local)
        val c = Track("3", "Device", "Mid", Artist("X"), album = Album("Beta"), availability = Availability.Local)
        val d = Track("4", "Device", "Loose", Artist("X"), album = null, availability = Availability.Local)
        assertEquals(listOf("2", "1", "3", "4"), listOf(d, c, a, b).sortedByMode(LibrarySort.Album).map { it.id })
    }

    @Test fun lastFmApiSignatureIsDeterministicSortedMd5() {
        val sig = LastFmClient.apiSignature(
            mapOf("track" to "One", "artist" to "Nova", "api_key" to "key123", "format" to "json"),
            "secret",
        )
        assertEquals(32, sig.length)
        assertEquals(
            sig,
            LastFmClient.apiSignature(
                mapOf("api_key" to "key123", "artist" to "Nova", "track" to "One"),
                "secret",
            ),
        )
    }
}
