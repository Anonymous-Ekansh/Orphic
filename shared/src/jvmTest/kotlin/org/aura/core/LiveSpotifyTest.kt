package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Opt-in network check. Run with ./gradlew :shared:liveProviderTest */
class LiveSpotifyTest {
    @Test fun searchCollectionsDiscoveryAndPlaybackMatching() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val youtube = YouTubeProvider(http, System::currentTimeMillis)
            val spotify = SpotifyProvider(http, youtube, System::currentTimeMillis)

            val discover = spotify.browse("", 0, SearchFilter.Songs)
            println("SPOTIFY DISCOVER collections=${discover.collections.map { it.title }} tracks=${discover.tracks.take(4).map { it.title }}")
            assertTrue(discover.collections.isNotEmpty(), "Discovery should include curated playlists")
            assertTrue(discover.tracks.isNotEmpty(), "Discovery should include recommended tracks")

            val playlist = discover.collections.first()
            val openedPlaylist = spotify.collection(playlist, 0)
            println("SPOTIFY PLAYLIST ${playlist.title} tracks=${openedPlaylist.tracks.size} next=${openedPlaylist.next}")
            assertTrue(openedPlaylist.tracks.isNotEmpty())

            val songs = spotify.browse("Kesariya Arijit Singh", 0, SearchFilter.Songs)
            println("SPOTIFY SONGS ${songs.tracks.take(3).map { "${it.title} | ${it.artist.name} | ${it.durationMs}" }}")
            assertTrue(songs.tracks.isNotEmpty())

            val track = songs.tracks.first()
            val url = assertNotNull(spotify.resolve(track), "Spotify track should match a YouTube recording")
            println("SPOTIFY PLAYBACK ${track.title} -> ${url.take(90)}")
            val status = http.prepareGet(url) {
                header(HttpHeaders.Range, "bytes=0-1023")
                header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                timeout { requestTimeoutMillis = 15_000 }
            }.execute { it.status.value to it.headers[HttpHeaders.ContentType] }
            println("SPOTIFY AUDIO HTTP ${status.first} ${status.second}")
            assertTrue(status.first == 206 || status.first == 200)

            // Regression: "Khat" used to show a false "not allowed to play here" error on Android.
            val khatResults = spotify.browse("Khat Navjot Ahuja", 0, SearchFilter.Songs)
            val khat = assertNotNull(
                khatResults.tracks.firstOrNull { it.title.equals("Khat", true) && it.artist.name.contains("Navjot", true) },
                "Spotify should find Khat by Navjot Ahuja",
            )
            val khatStream = assertNotNull(spotify.resolveStream(khat), "Khat should match a playable YouTube recording")
            println("SPOTIFY KHAT ${khatStream.client} itag=${khatStream.itag}")
            val khatProbe = http.prepareGet(khatStream.url) {
                khatStream.headers.forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Range, "bytes=0-1023")
                timeout { requestTimeoutMillis = 15_000 }
            }.execute { it.status.value to it.headers[HttpHeaders.ContentType] }
            println("SPOTIFY KHAT HTTP ${khatProbe.first} ${khatProbe.second}")
            assertTrue(khatProbe.first == 206 || khatProbe.first == 200)

            val albums = spotify.browse("Arijit Singh", 0, SearchFilter.Albums)
            println("SPOTIFY ALBUMS ${albums.collections.take(3).map { it.title }}")
            assertTrue(albums.collections.isNotEmpty())
            val albumPage = spotify.collection(albums.collections.first(), 0)
            println("SPOTIFY ALBUM ${albums.collections.first().title} tracks=${albumPage.tracks.size} next=${albumPage.next}")
            assertTrue(albumPage.tracks.isNotEmpty())

            val artists = spotify.browse("Arijit Singh", 0, SearchFilter.Artists)
            println("SPOTIFY ARTISTS ${artists.collections.take(2).map { it.title }}")
            assertTrue(artists.collections.isNotEmpty())
            val artistPage = spotify.collection(artists.collections.first(), 0)
            println("SPOTIFY ARTIST ${artists.collections.first().title} top=${artistPage.tracks.take(3).map { it.title }} related=${artistPage.collections.take(3).map { it.title }}")
            assertTrue(artistPage.tracks.isNotEmpty())

            val playlists = spotify.browse("Hindi hits", 0, SearchFilter.Playlists)
            println("SPOTIFY PLAYLISTS ${playlists.collections.take(3).map { it.title }}")
            assertTrue(playlists.collections.isNotEmpty())
        } finally {
            http.close()
        }
        Unit
    }
}
