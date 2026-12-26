package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Opt-in network check. Run with ./gradlew :shared:liveProviderTest */
class LiveYouTubeTest {
    @Test fun searchResolvePlayStreamLyricsAndPlaylist() = runBlocking {
        val http = HttpClient(OkHttp)
        try {
            val youtube = YouTubeProvider(http, System::currentTimeMillis)
            val song = youtube.browse("Kesariya Arijit Singh", 0, SearchFilter.Songs)
            println("SEARCH ${song.tracks.take(3).map { "${it.title} | ${it.artist.name} | ${it.durationMs}" }}")
            assertTrue(song.tracks.isNotEmpty())
            val track = song.tracks.first()
            assertEquals("YouTube", track.provider)
            assertEquals(Availability.Stream, track.availability)
            assertNotNull(song.next, "Search should page")
            val more = youtube.browse("Kesariya Arijit Singh", assertNotNull(song.next), SearchFilter.Songs)
            println("PAGE2 ${more.tracks.take(2).map { it.title }}")
            assertTrue(more.tracks.isNotEmpty())

            val english = youtube.browse("Shape of You Ed Sheeran", 0, SearchFilter.Songs)
            println("ENGLISH ${english.tracks.take(2).map { "${it.title} | ${it.artist.name}" }}")
            assertTrue(english.tracks.isNotEmpty())

            val url = assertNotNull(youtube.resolve(track))
            println("STREAM ${url.take(90)}")
            assertTrue(url.startsWith("https://"))
            val probe = http.prepareGet(url) {
                header(HttpHeaders.Range, "bytes=0-1023")
                header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                timeout { requestTimeoutMillis = 15_000 }
            }.execute { response -> response.status.value to response.headers[HttpHeaders.ContentType] }
            println("AUDIO HTTP ${probe.first} ${probe.second}")
            assertTrue(probe.first == 206 || probe.first == 200)

            val related = youtube.related(track)
            println("RELATED ${related.size} ${related.take(3).map { it.title }}")
            assertTrue(related.isNotEmpty())

            val lyrics = LyricsClient(http, System::currentTimeMillis).forTrack(track)
            println("LYRICS synced=${lyrics?.synced} lines=${lyrics?.lines?.size} plain=${lyrics?.plain?.take(40)}")
            assertNotNull(lyrics)

            val albums = youtube.browse("Arijit Singh", 0, SearchFilter.Albums)
            println("ALBUMS ${albums.collections.take(2).map { it.title }}")
            assertTrue(albums.collections.isNotEmpty())
            val album = albums.collections.first()
            val opened = youtube.collection(album, 0)
            println("ALBUM ${album.title} tracks=${opened.tracks.size} next=${opened.next}")
            assertTrue(opened.tracks.isNotEmpty())

            val discover = youtube.browse("", 0, SearchFilter.Songs)
            println("DISCOVER ${discover.tracks.take(5).map { "${it.title} | ${it.artist.name}" }}")
            assertTrue(discover.tracks.isNotEmpty())

            // The recording that intermittently returned HTTP 403 with an outdated extractor.
            val refused = assertNotNull(youtube.resolveId("xvT1jH8B9AM"), "Known recording should resolve")
            var status = http.prepareGet(refused) {
                header(HttpHeaders.Range, "bytes=0-1023")
                header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                timeout { requestTimeoutMillis = 15_000 }
            }.execute { it.status.value }
            println("REFUSED-CASE HTTP $status first=${refused.take(80)}")
            if (status == 403) {
                youtube.invalidate(Track("xvT1jH8B9AM", "YouTube", "KALYANI", Artist("ARJN"), availability = Availability.Stream))
                val next = assertNotNull(youtube.resolveId("xvT1jH8B9AM"))
                status = http.prepareGet(next) {
                    header(HttpHeaders.Range, "bytes=0-1023")
                    header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                    timeout { requestTimeoutMillis = 15_000 }
                }.execute { it.status.value }
                println("REFUSED-CASE HTTP after rotation $status")
            }
            assertTrue(status == 206 || status == 200, "Audio stream should be served (was $status)")
        } finally {
            http.close()
        }
        Unit
    }
}
