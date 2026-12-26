package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*

class RemoteProviderTest {
    private val publicTrack = """
        {"id":"A12","title":"Cloud","user":{"name":"River"},"is_available":true,
        "is_streamable":true,"is_stream_gated":false,"access":{"stream":true},
        "duration":32,"permalink":"/river/cloud","artwork":{"480x480":"https://example.org/art.jpg"},
        "album_backlink":{"playlist_name":"Sky"},"stream":{"url":"https://example.org/temporary"}}
    """.trimIndent()

    private fun client(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) { install(HttpTimeout) }

    @Test fun audiusUsesPublicEndpointAndRejectsGatesAndMissingFlags() = runBlocking {
        val fields = listOf(
            publicTrack,
            publicTrack.replace("gated\":false", "gated\":true"),
            publicTrack.replace("available\":true", "available\":false"),
            publicTrack.replace("stream\":true", "stream\":false"),
            publicTrack.replace("is_streamable", "missing"),
            publicTrack.replace("\"duration\"", "\"stream_conditions\":{},\"duration\""),
            publicTrack.replace("\"duration\"", "\"allowed_api_keys\":[\"key\"],\"duration\""),
            publicTrack.replace("\"duration\"", "\"is_unlisted\":true,\"duration\""),
            publicTrack.replace("A12", "../other")
        )
        client { respond("""{"data":[${fields.joinToString()}]}""") }.use { http ->
            val provider = Audius(http) { 0L }
            val tracks = provider.browse("Sky", 0).tracks
            assertEquals(7, tracks.size)
            val first = tracks.first()
            assertEquals("Sky", first.album?.title)
            assertEquals("https://audius.co/river/cloud", first.credit?.page)
            assertEquals("https://api.audius.co/v1/tracks/A12/stream?app_name=Aura", provider.resolve(first))
            assertNull(provider.resolve(first.copy(id = "B")))
            assertNull(provider.resolve(first.copy(provider = "ccMixter")))
            assertTrue(tracks.drop(1).all { it.availability == Availability.MetadataOnly && provider.resolve(it) == null })
        }
    }

    @Test fun netlabelsRequiresCurrentLicensePublicOriginalAndSafeFilename() = runBlocking {
        val doc = """{"response":{"docs":[{"identifier":"abc","title":"Album"}],"numFound":1}}"""
        val metadata = """
            {"metadata":{"identifier":"abc","mediatype":"audio","collection":["netlabels"],
            "licenseurl":"https://creativecommons.org/licenses/by/4.0/","creator":"River"},
            "files":[
                {"name":"Rock & roll.mp3","format":"VBR MP3","source":"original","size":"42"},
                {"name":"../hidden.mp3","format":"VBR MP3","source":"original","size":"42"},
                {"name":"private.flac","format":"Flac","source":"original","private":"true"},
                {"name":"private.mp3","format":"VBR MP3","source":"derivative","original":"private.flac","size":"99"}
            ]}
        """.trimIndent()
        var body = metadata
        var time = 0L
        client { request ->
            if (request.url.encodedPath == "/advancedsearch.php") respond(doc) else respond(body)
        }.use { http ->
            val provider = Netlabels(http) { time += 2000; time }
            val track = provider.browse("", 0).tracks.single()
            val uri = assertNotNull(provider.resolve(track))
            assertTrue(uri.startsWith("https://archive.org/download/abc/Rock%20"))
            assertEquals("CC BY 4.0", track.credit?.license)
            body = metadata.replace("/by/", "/unknown/")
            assertNull(provider.resolve(provider.browse("River", 0).tracks.single()))
            body = metadata.replace("\"mediatype\"", "\"access-restricted-item\":true,\"mediatype\"")
            assertNull(provider.resolve(provider.browse("restricted", 0).tracks.single()))
            body = metadata.replace("abc", "wrong-collection-item")
            assertNull(provider.resolve(provider.browse("other", 0).tracks.single()))
        }
    }

    @Test fun encodedQueriesCacheAndRateLimitAreIndependent() = runBlocking {
        var requests = 0
        var now = 0L
        val query = "a & b + café"
        client { request ->
            requests++
            when (requests) {
                1 -> {
                    assertEquals(query, request.url.parameters["query"])
                    assertEquals("15", request.url.parameters["offset"])
                    respond("""{"data":[${List(15) { publicTrack }.joinToString()}]}""")
                }
                2 -> respond("", HttpStatusCode.TooManyRequests, headersOf("Retry-After", "30"))
                else -> respond("""{"data":[]}""")
            }
        }.use { http ->
            val provider = Audius(http) { now }
            assertEquals(30, provider.browse(query, 15).next)
            provider.browse(query, 15)
            assertEquals(1, requests)
            now += 1000
            assertNotNull(provider.browse("second", 0).notice)
            assertNotNull(provider.browse("third", 0).notice)
            assertEquals(2, requests)
            now += 180001
            assertNull(provider.browse(query, 15).next)
            assertEquals(3, requests)
        }
    }

    @Test fun transientFailureRetriesOnce() = runBlocking {
        var count = 0
        client {
            if (++count == 1) respond("", HttpStatusCode.BadGateway)
            else respond("""{"data":[$publicTrack]}""")
        }.use { http ->
            var time = 0L
            val source = Audius(http) { time += 2000; time }
            assertEquals(1, source.browse("night", 0).tracks.size)
            assertEquals(2, count)
        }
    }
}
