package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PlaybackPolicyTest {
    private val id = "fixture0001"
    private val visitor = """["Cgt00000000000000000000000"]"""
    private val search = """{"compactVideoRenderer":{"videoId":"$id","title":{"simpleText":"Calibration"},
        "longBylineText":{"simpleText":"Aura"},"lengthText":{"simpleText":"0:10"}}}"""
    private val allowed = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$id"},
        "streamingData":{"adaptiveFormats":[{"mimeType":"audio/webm","url":"https://media.invalid/a?sig=private"},
        {"mimeType":"audio/webm","url":"https://media.invalid/b"}]}}"""

    private fun client(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) { install(HttpTimeout) }

    @Test fun playerRefusalsNeverRefreshOrTryAnotherClient() = runBlocking {
        val cases = listOf(
            Triple("LOGIN_REQUIRED", "Please sign in", StreamFailure.SignIn),
            Triple("AGE_CHECK_REQUIRED", "", StreamFailure.Denied),
            Triple("UNPLAYABLE", "Not available in your country", StreamFailure.Denied),
            Triple("UNPLAYABLE", "Private video", StreamFailure.Missing),
            Triple("LOGIN_REQUIRED", "Confirm you're not a bot", StreamFailure.Busy),
            Triple("ERROR", "Try later", StreamFailure.Busy),
        )
        for ((status, reason, failure) in cases) {
            var calls = 0
            client {
                calls++
                if (calls == 1) respond(visitor)
                else respond("""{"playabilityStatus":{"status":"$status","reason":"$reason"}}""")
            }.use { http ->
                val provider = YouTubeProvider(http) { 0 }
                assertNull(provider.resolveStream(id))
                assertEquals(failure, provider.failure(id))
                assertEquals(2, calls)
                assertFalse(failure.retryOnce)
            }
        }
    }

    @Test fun refusalAtAnyHttpStageIsTerminal() = runBlocking {
        for (code in listOf(401, 403, 404, 410, 429, 451)) {
            for (stage in 1..3) {
                var calls = 0
                client {
                    calls++
                    when {
                        calls == stage -> respond("private response", HttpStatusCode.fromValue(code))
                        calls == 1 -> respond(visitor)
                        else -> respond(allowed)
                    }
                }.use { http ->
                    val provider = YouTubeProvider(http) { 0 }
                    assertNull(provider.resolveStream(id))
                    assertEquals(stage, calls)
                    val expected = if (code == 401 && stage < 3) StreamFailure.SignIn else httpFailure(code)
                    assertEquals(expected, provider.failure(id))
                }
            }
        }
    }

    @Test fun mismatchedIdAndHtmlChallengeAreNeverPlayed() = runBlocking {
        for (mismatch in listOf(true, false)) {
            var calls = 0
            client {
                when (++calls) {
                    1 -> respond(visitor)
                    2 -> respond(if (mismatch) allowed.replace(id, "fixture0002") else allowed)
                    else -> respond("<html>sign in</html>", headers = headersOf("Content-Type", "text/html"))
                }
            }.use { http ->
                val provider = YouTubeProvider(http) { 0 }
                assertNull(provider.resolveStream(id))
                assertEquals(if (mismatch) 2 else 3, calls)
            }
        }
    }

    @Test fun failedRefreshDiscardsStaleSuccessAndPreservesNetworkRecovery() = runBlocking {
        var probes = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/player" -> respond(allowed)
                "/a" -> {
                    assertEquals("bytes=0-1", request.headers[HttpHeaders.Range])
                    when (++probes) {
                        2 -> respond("", HttpStatusCode.Forbidden)
                        3 -> respond("", HttpStatusCode.BadGateway)
                        else -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                    }
                }
                else -> error("Unexpected format fallback")
            }
        }.use { http ->
            val provider = YouTubeProvider(http) { 0 }
            val stream = assertNotNull(provider.resolveStream(id))
            assertFalse(stream.toString().contains("private"))
            assertSame(stream, provider.resolveStream(id))
            assertNull(provider.resolveStream(id, force = true))
            assertEquals(StreamFailure.Denied, provider.failure(id))
            assertNull(provider.resolveStream(id))
            assertEquals(StreamFailure.Network, provider.failure(id))
            assertNotNull(provider.resolveStream(id))
            assertNull(provider.failure(id))
            assertEquals(4, probes)
        }
    }

    @Test fun spotifyMatchRequiresIndependentPlaybackApprovalAndPreservesHeaders() = runBlocking {
        var players = 0
        var probes = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/search" -> respond(search)
                "/youtubei/v1/player" -> {
                    players++
                    respond(if (players == 1) """{"error":{"code":403}}""" else allowed)
                }
                "/a" -> {
                    probes++
                    respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                }
                else -> error("Unexpected media request")
            }
        }.use { http ->
            val youtube = YouTubeProvider(http) { 0 }
            val spotify = SpotifyProvider(http, youtube) { 0 }
            val track = Track("sample", spotify.name, "Calibration", Artist("Aura"), durationMs = 10000,
                availability = Availability.Stream)
            assertNull(spotify.resolveStream(track))
            assertEquals(StreamFailure.Denied, spotify.failure(track.id))
            assertEquals(1, players)
            assertEquals(0, probes)
            spotify.invalidate(track)
            val resolved = assertNotNull(spotify.resolveStream(track))
            assertEquals(YtClients.VISIONOS.mediaHeaders(), resolved.headers)
            assertEquals(2, players)
            assertEquals(1, probes)
            assertNull(spotify.failure(track.id))
        }
    }

    @Test fun searchDoesNotRetryDeniedRequestOrSwitchExtractors() = runBlocking {
        var calls = 0
        client {
            if (++calls == 1) respond(visitor) else respond("", HttpStatusCode.Forbidden)
        }.use { http ->
            val youtube = YouTubeProvider(http) { 0 }
            val page = Catalogue(listOf(youtube)).load("Calibration")
            assertTrue(page.tracks.isEmpty())
            assertTrue(page.notice.orEmpty().contains(StreamFailure.Denied.message))
            assertEquals(2, calls)
        }
    }
}
