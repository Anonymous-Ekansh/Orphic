package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class MusicBrainzTest {
    private val weeknd = "5bdbfe86-4ad5-4c19-8d29-ee5f30ba628b"
    private val body = """
        {"count":2,"recordings":[
         {"id":"$weeknd","title":"Blinding Lights","video":true,"length":"200000",
          "artist-credit":[{"name":"The Weeknd","artist":{"name":"The Weeknd"},"joinphrase":""}],
          "releases":[{"status":"Official","title":"After Hours"}]},
         {"id":"eedb502b-f8e3-454d-89d8-336505e1fab0","title":"Night (cover)",
          "artist-credit":[{"name":"Amateur","joinphrase":""}]}]}
    """.trimIndent()

    @Test fun mainstreamSearchNeverClaimsDirectPlayback() = runBlocking {
        var requested = ""
        val engine = MockEngine { request ->
            requested = request.url.toString()
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) { install(HttpTimeout) }.use { client ->
            val provider = MusicBrainz(client, { 1000L }, "support@example.org")
            val page = provider.browse("The Weeknd Blinding Lights", 0)
            val track = page.tracks.first()
            assertEquals("Blinding Lights", track.title)
            assertEquals("The Weeknd", track.artist.name)
            assertEquals("After Hours", track.album?.title)
            assertEquals(Availability.MetadataOnly, track.availability)
            assertNull(provider.resolve(track))
            assertEquals(weeknd, track.id)
            assertEquals("12", Url(requested).parameters["limit"])
            assertEquals("support@example.org", engine.requestHistory.single().headers[HttpHeaders.UserAgent]?.substringAfter('(')?.substringBefore(')'))
            assertNull(page.next)
        }
    }

    @Test fun linkedVideoRequiresActiveOfficialRelationAndExactRecording() = runBlocking {
        var requestCount = 0
        val engine = MockEngine { request ->
            requestCount++
            if (request.url.encodedPath.endsWith(weeknd)) {
                respond("""{"id":"$weeknd","relations":[
                    {"type":"free streaming","ended":null,"url":{"resource":"https://www.youtube.com/watch?v=4NRXx6U8ABQ"}},
                    {"type":"streaming","ended":false,"url":{"resource":"https://youtu.be/AAAAAAAAAAA"}}
                ]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) { install(HttpTimeout) }.use { client ->
            val provider = MusicBrainz(client, { 1000L }, "support@example.org")
            val track = provider.browse("Blinding Lights", 0).tracks.first()
            val video = assertNotNull(provider.videoFor(track))
            assertEquals("4NRXx6U8ABQ", video.id)
            assertEquals(2, requestCount)
            assertNull(provider.videoFor(track.copy(id = "other")))
            assertEquals(2, requestCount)
        }
    }

    @Test fun youtubeUrlsRejectUntrustedHostsAndMalformedIds() {
        assertEquals("4NRXx6U8ABQ", YouTubeVideo.fromLink("https://youtube.com/watch?v=4NRXx6U8ABQ")?.id)
        assertEquals("4NRXx6U8ABQ", YouTubeVideo.fromLink("https://youtu.be/4NRXx6U8ABQ")?.id)
        assertNull(YouTubeVideo.fromLink("https://youtube.com.evil.example/watch?v=4NRXx6U8ABQ"))
        assertNull(YouTubeVideo.fromLink("http://youtube.com/watch?v=4NRXx6U8ABQ"))
        assertNull(YouTubeVideo.fromLink("https://youtube.com/watch?v=../../"))
        assertNull(YouTubeVideo.fromId("too-short"))
    }

    @Test fun rejectsPunctuationOnlyAndLimitsSearchInputs() = runBlocking {
        var calls = 0
        val engine = MockEngine { request ->
            calls++
            assertTrue((request.url.parameters["query"] ?: "").length < 1800)
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) { install(HttpTimeout) }.use { client ->
            val provider = MusicBrainz(client, { 0L }, "support@example.org")
            assertTrue(provider.browse("♫ !!!", 0).tracks.isEmpty())
            assertEquals(0, calls)
            provider.browse("a ".repeat(10000), 0)
            assertEquals(1, calls)
        }
    }
}
