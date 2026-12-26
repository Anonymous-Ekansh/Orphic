package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Opt-in network check. Run with ./gradlew :shared:liveProviderTest */
class LiveSpotifyTest {
    @Test fun searchCollectionsAndDiscovery() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val youtube = YouTubeProvider(http, System::currentTimeMillis)
            val spotify = SpotifyProvider(http, youtube, System::currentTimeMillis)

            val discover = spotify.browse("", 0, SearchFilter.Songs)
            assertTrue(discover.collections.isNotEmpty(), "Discovery should include curated playlists")
            assertTrue(discover.tracks.isNotEmpty(), "Discovery should include recommended tracks")

            val playlist = discover.collections.first()
            val openedPlaylist = spotify.collection(playlist, 0)
            assertTrue(openedPlaylist.tracks.isNotEmpty())

            val songs = spotify.browse("Kesariya Arijit Singh", 0, SearchFilter.Songs)
            assertTrue(songs.tracks.isNotEmpty())

            val albums = spotify.browse("Arijit Singh", 0, SearchFilter.Albums)
            assertTrue(albums.collections.isNotEmpty())
            val albumPage = spotify.collection(albums.collections.first(), 0)
            assertTrue(albumPage.tracks.isNotEmpty())

            val artists = spotify.browse("Arijit Singh", 0, SearchFilter.Artists)
            assertTrue(artists.collections.isNotEmpty())
            val artistPage = spotify.collection(artists.collections.first(), 0)
            assertTrue(artistPage.tracks.isNotEmpty())

            val playlists = spotify.browse("Hindi hits", 0, SearchFilter.Playlists)
            assertTrue(playlists.collections.isNotEmpty())
        } finally {
            http.close()
        }
        Unit
    }
}
