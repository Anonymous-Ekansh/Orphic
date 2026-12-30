package org.aura.core

import kotlin.test.*

class CarCatalogueTest {
    private val device = object : MusicProvider {
        override val name = "Device"
        override val capabilities = setOf(Capability.Playback)
        override suspend fun browse(query: String, offset: Int, filter: SearchFilter) = error("Unexpected browse")
        override suspend fun resolve(track: Track) = error("Unexpected network resolution")
    }

    @Test fun carRowsRespectProvenancePrivacyAndDuplicatePositions() {
        val a = Track("content://audio/1", "Device", "One", Artist("A"), availability = Availability.Local)
        val b = a.copy(id = "content://audio/2", title = "Two")
        val listing = a.copy(provider = "Spotify", availability = Availability.MetadataOnly)
        val saved = Listening(playlists = listOf(Playlist("Long drive", listOf(a, listing, b, a))),
            recent = listOf(b), pauseHistory = true)
        val car = CarCatalogue(saved, listOf(a, b), listOf(device))
        assertNull(car.children("recent", 0, 10))
        val folder = car.children("playlists", 0, 1)!!.single()
        val last = car.children(folder.id, 1, 2)!!.single()
        assertFalse(last.id.contains("content:"))
        assertEquals(PlayQueue(listOf(a, b, a), 2), car.queue(last.id, null))
        assertEquals(listOf(b), car.search("two A").map { it.track })
        assertEquals(3, car.queue("", "Long drive")!!.items.size)
        assertNull(car.queue("content://audio/1", null))
        assertTrue(car.children("local", Int.MAX_VALUE, Int.MAX_VALUE)!!.isEmpty())
        val changed = saved.copy(playlists = listOf(Playlist("Long drive", listOf(a, a, b))))
        assertNull(CarCatalogue(changed, listOf(a, b), listOf(device)).queue(last.id, null))
    }

    @Test fun voiceSearchRanksExactArtistAndTitleAboveEarlierVariants() {
        val song = Track("content://audio/2", "Device", "Into Light", Artist("Nova"), availability = Availability.Local)
        val live = song.copy(id = "content://audio/1", title = "Into Light (Live)")
        val car = CarCatalogue(Listening(), listOf(live, song), listOf(device))
        assertEquals(song, car.queue("", "Into Light by Nova")?.items?.first())
        assertEquals(song, car.search("Into Light Nova", 0, 1).single().track)
        assertEquals(live, car.search("Into Light Live").single().track)
    }
}
