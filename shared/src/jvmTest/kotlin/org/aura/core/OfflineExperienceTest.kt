package org.aura.core

import kotlin.test.*

class OfflineExperienceTest {
    private fun song(id: String, artist: String, title: String, album: String? = null) = Track(
        id = id,
        provider = "YouTube",
        title = title,
        artist = Artist(artist),
        album = album?.let { Album(it) },
        durationMs = 180_000L,
        availability = Availability.Stream,
    )

    @Test fun storageBudgetWifiOnlyAndProtectedCleanupWorkSafely() {
        assertFalse(OfflineStoragePlanner.canStartDownload(offlineMode = true, wifiOnly = false, metered = false, currentBytes = 0, limitMb = 0).allowed)
        assertFalse(OfflineStoragePlanner.canStartDownload(offlineMode = false, wifiOnly = true, metered = true, currentBytes = 0, limitMb = 0).allowed)
        assertFalse(OfflineStoragePlanner.canStartDownload(offlineMode = false, wifiOnly = false, metered = false, currentBytes = 600L * 1024 * 1024, limitMb = 512).allowed)
        assertTrue(OfflineStoragePlanner.canStartDownload(offlineMode = false, wifiOnly = true, metered = false, currentBytes = 100L * 1024 * 1024, limitMb = 512).allowed)

        val entries = listOf(
            OfflineFileEntry("temp", 10L, 1L, isTemp = true),
            OfflineFileEntry("saved", 400L * 1024 * 1024, 2L),
            OfflineFileEntry("old", 300L * 1024 * 1024, 3L),
            OfflineFileEntry("new", 200L * 1024 * 1024, 4L),
        )
        val evict = OfflineStoragePlanner.selectEvictable(entries, protectedKeys = setOf("saved"), limitMb = 512)
        assertEquals(listOf("temp", "old", "new"), evict.map { it.key })
    }

    @Test fun roadMixIsOptInAndRespectsHiddenArtistsAndPausedHistory() {
        val recent = song("1", "Nova", "Starlight")
        val saved = song("2", "Echo", "Noise")
        val prefs = Listening(recent = listOf(recent), favourites = listOf(saved))
        assertNull(prefs.offlineMixSuggestion())
        val enabled = prefs.copy(predictiveOfflineMixes = true)
        assertEquals(listOf(saved), enabled.copy(pauseHistory = true).offlineMixSuggestion()?.tracks)
        assertEquals(listOf(recent), enabled.hideArtist("Echo").offlineMixSuggestion()?.tracks)
    }

    @Test fun offlineSearchAndOfflineRadioWorkWithoutNetwork() {
        val t1 = song("1", "Nova", "Starlight", "LP One")
        val t2 = song("2", "Nova", "Dawn", "LP One")
        val t3 = song("3", "Echo", "Noise", "Other")
        val pl = Playlist("Night Drive", listOf(t1, t2))
        val page = OfflineLibrarySearch.search("nova", listOf(t1, t2, t3), listOf(pl))
        assertEquals(listOf("1", "2"), page.tracks.map { it.id })
        val plPage = OfflineLibrarySearch.search("night", listOf(t1, t2, t3), listOf(pl))
        assertEquals(listOf("Night Drive"), plPage.collections.map { it.title })

        val radio = OfflineRadio.build(t1, listOf(t1, t2, t3), Listening())
        assertEquals(listOf("2", "3"), radio.map { it.id })
    }
}
