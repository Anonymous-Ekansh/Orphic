package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Opt-in network check. Run with ./gradlew :shared:liveProviderTest */
class LiveYouTubeTest {
    @Test fun searchPaginationAlbumsAndDiscovery() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val youtube = YouTubeProvider(http, System::currentTimeMillis)
            val song = youtube.browse("Kesariya Arijit Singh", 0, SearchFilter.Songs)
            assertTrue(song.tracks.isNotEmpty())
            val track = song.tracks.first()
            assertEquals("YouTube", track.provider)
            assertEquals(Availability.Stream, track.availability)
            assertNotNull(song.next, "Search should page")
            val more = youtube.browse("Kesariya Arijit Singh", assertNotNull(song.next), SearchFilter.Songs)
            assertTrue(more.tracks.isNotEmpty())

            val english = youtube.browse("Shape of You Ed Sheeran", 0, SearchFilter.Songs)
            assertTrue(english.tracks.isNotEmpty())

            val albums = youtube.browse("Arijit Singh", 0, SearchFilter.Albums)
            assertTrue(albums.collections.isNotEmpty())
            val album = albums.collections.first()
            val opened = youtube.collection(album, 0)
            assertTrue(opened.tracks.isNotEmpty())

            val discover = youtube.browse("", 0, SearchFilter.Songs)
            assertTrue(discover.tracks.isNotEmpty())
        } finally {
            http.close()
        }
        Unit
    }
}
