package org.aura.core

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class Batch1Test {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun homeFeedCacheRoundTripsFiltersLocalAndRecoversFromCorruption() {
        val dir = Files.createTempDirectory("orphic-home-cache").toFile()
        try {
            val file = File(dir, "home_cache.json")
            val cache = HomeFeedCache(file)
            val remoteTrack = Track("v1", "YouTube", "Song", Artist("Artist"), availability = Availability.Stream)
            val localTrack = Track("content://1", "Device", "Local", Artist("Me"), availability = Availability.Local)
            val col = MusicCollection("pl1", "Spotify", CollectionKind.Playlist, "Top Hits", "Spotify", "https://art", "spotify:playlist:1", 50)
            cache.save(Feed(tracks = listOf(remoteTrack, localTrack), collections = listOf(col)), nowMs = 100L)

            val loaded = cache.load()
            assertNotNull(loaded)
            assertEquals(listOf(remoteTrack), loaded.tracks) // Local URIs never cached in Home snapshot.
            assertEquals(1, loaded.collections.size)
            assertEquals("Top Hits", loaded.collections.first().title)

            file.writeText("{not valid json")
            assertNull(cache.load())
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun playlistBackwardCompatUpdateAndReorderWorkCleanly() {
        val legacy = json.decodeFromString(Playlist.serializer(), """{"name":"Old","tracks":[]}""")
        assertNull(legacy.description)
        assertNull(legacy.source)
        assertNull(legacy.sourceId)

        val t1 = Track("1", "YouTube", "One", Artist("A"), availability = Availability.Stream)
        val t2 = Track("2", "YouTube", "Two", Artist("B"), availability = Availability.Stream)
        val t3 = Track("3", "YouTube", "Three", Artist("C"), availability = Availability.Stream)
        val state = Listening(playlists = listOf(Playlist("Mix", listOf(t1, t2, t3))))

        val edited = state.updatePlaylist("Mix", "Late Mix", "Evening drive")
        val pl = edited.playlists.single()
        assertEquals("Late Mix", pl.name)
        assertEquals("Evening drive", pl.description)

        val moved = edited.moveTrackInPlaylist("Late Mix", 2, 0)
        assertEquals(listOf(t3, t1, t2), moved.playlists.single().tracks)
    }

    @Test
    fun importMergerPreservesSourceMetadataForResync() {
        val t1 = Track("1", "Spotify", "Alpha", Artist("X"), availability = Availability.Stream)
        val t2 = Track("2", "Spotify", "Beta", Artist("Y"), availability = Availability.Stream)
        val (firstState, firstPl) = PlaylistImportMerger.apply(
            Listening(), "Focus", listOf(t1), PlaylistMergeMode.Merge,
            source = "SpotifyAccount", sourceId = "37i9dQZF1DXcBWIGoYBM5M",
        )
        assertEquals("SpotifyAccount", firstPl.source)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", firstPl.sourceId)

        val (_, merged) = PlaylistImportMerger.apply(
            firstState, "Focus", listOf(t1, t2), PlaylistMergeMode.Merge,
        )
        assertEquals(listOf(t1, t2), merged.tracks)
        assertEquals("SpotifyAccount", merged.source)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", merged.sourceId)
    }
}
