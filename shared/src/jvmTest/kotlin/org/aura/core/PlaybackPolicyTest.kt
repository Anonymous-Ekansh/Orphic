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
                val provider = YouTubeProvider(http, { 0 })
                assertNull(provider.resolveStream(id))
                assertEquals(failure, provider.failure(id))
                assertEquals(2, calls)
                assertFalse(failure.retryOnce)
            }
        }
    }

    @Test fun refusalAtAnyPlayerOrSessionHttpStageIsTerminal() = runBlocking {
        for (code in listOf(401, 403, 404, 410, 429, 451)) {
            for (stage in 1..2) {
                var calls = 0
                client {
                    calls++
                    when {
                        calls == stage -> respond("private response", HttpStatusCode.fromValue(code))
                        calls == 1 -> respond(visitor)
                        else -> respond(allowed)
                    }
                }.use { http ->
                    val provider = YouTubeProvider(http, { 0 })
                    assertNull(provider.resolveStream(id))
                    assertEquals(stage, calls)
                    val expected = if (code == 401) StreamFailure.SignIn else httpFailure(code)
                    assertEquals(expected, provider.failure(id))
                }
            }
        }
        // Legal (451), auth (401) and rate-limit (429) probe responses stay terminal too.
        for (code in listOf(401, 429, 451)) {
            var calls = 0
            client {
                calls++
                when (calls) {
                    1 -> respond(visitor)
                    2 -> respond(allowed)
                    else -> respond("private response", HttpStatusCode.fromValue(code))
                }
            }.use { http ->
                val provider = YouTubeProvider(http, { 0 })
                assertNull(provider.resolveStream(id))
                assertEquals(3, calls)
                assertEquals(httpFailure(code), provider.failure(id))
            }
        }
    }

    @Test fun cdn403FallsBackAcrossBoundedClientsNeverSameClientFormat() = runBlocking {
        var probes = 0
        var players = 0
        val logs = mutableListOf<String>()
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/player" -> {
                    players++
                    respond(allowed)
                }
                "/a" -> {
                    probes++
                    if (probes == 1) respond("", HttpStatusCode.Forbidden)
                    else respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                }
                else -> error("Unexpected same-client format fallback to ${request.url.encodedPath}")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 }) { logs += it }
            val stream = assertNotNull(provider.resolveStream(id))
            assertEquals("IOS@21.03.1", stream.client)
            assertEquals(2, players)
            assertEquals(2, probes)
            assertTrue(logs.none { it.contains("private") || it.contains("media.invalid") || it.contains("Cgt000") })
        }
    }

    @Test fun cdn403AcrossAllBoundedClientsStopsAfterThreeAttempts() = runBlocking {
        var probes = 0
        var players = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/player" -> {
                    players++
                    respond(allowed)
                }
                "/a" -> {
                    probes++
                    respond("", HttpStatusCode.Forbidden)
                }
                else -> error("Unexpected format fallback")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 })
            assertNull(provider.resolveStream(id))
            assertEquals(StreamFailure.Denied, provider.failure(id))
            assertEquals(3, players)
            assertEquals(3, probes)
        }
    }

    @Test fun staleVisitorRefreshesOnceOnBotCheck() = runBlocking {
        var time = 0L
        var swCalls = 0
        var players = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> {
                    swCalls++
                    respond("""["Cgt0000000000000000000000$swCalls"]""")
                }
                "/youtubei/v1/player" -> {
                    players++
                    if (players == 2) respond("""{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}""")
                    else respond(allowed)
                }
                "/a" -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                else -> error("Unexpected request")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { time })
            assertNotNull(provider.resolveStream(id))
            // Advance past stale threshold (5 min) while still under 30 min TTL.
            time = 6 * 60_000L
            assertNotNull(provider.resolveStream(id, force = true))
            assertEquals(2, swCalls)
            assertEquals(3, players)
        }
    }

    @Test fun media3HttpErrorCoolsDownClientAndNetworkChangeClearsCache() = runBlocking {
        var time = 10_000L
        var swCalls = 0
        var players = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> {
                    swCalls++
                    respond("""["Cgt0000000000000000000000$swCalls"]""")
                }
                "/youtubei/v1/player" -> {
                    players++
                    respond(allowed)
                }
                "/a" -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                else -> error("Unexpected request")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { time })
            val first = assertNotNull(provider.resolveStream(id))
            assertEquals("VISIONOS@0.1", first.client)
            // Simulate Media3 reporting a non-expired 403 -> next resolve skips VISIONOS.
            provider.onStreamHttpError(id, httpStatus = 403, urlExpired = false)
            val second = assertNotNull(provider.resolveStream(id))
            assertEquals("IOS@21.03.1", second.client)
            assertEquals(2, players)
            // Network switch clears cached stream and visitor token.
            provider.onNetworkChanged()
            assertNotNull(provider.resolveStream(id))
            assertEquals(2, swCalls)
        }
    }

    @Test fun playerHttp400RefreshesVisitorAndRetriesVisionOsFirst() = runBlocking {
        var swCalls = 0
        var players = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> {
                    swCalls++
                    respond("""["Cgt0000000000000000000000$swCalls"]""")
                }
                "/youtubei/v1/player" -> {
                    players++
                    if (players == 1) {
                        respond(
                            """{"error":{"code":400,"message":"Precondition check failed."}}""",
                            HttpStatusCode.BadRequest,
                        )
                    } else respond(allowed)
                }
                "/a" -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                else -> error("Unexpected request")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 })
            val stream = assertNotNull(provider.resolveStream(id))
            assertEquals("VISIONOS@0.1", stream.client)
            assertEquals(2, swCalls)
            assertEquals(2, players)
        }
    }

    @Test fun playerHttp400AcrossAllClientsStopsCleanlyAsBusy() = runBlocking {
        var swCalls = 0
        var players = 0
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> {
                    swCalls++
                    respond("""["Cgt0000000000000000000000$swCalls"]""")
                }
                "/youtubei/v1/player" -> {
                    players++
                    respond("""{"error":{"code":400,"message":"Precondition check failed."}}""", HttpStatusCode.BadRequest)
                }
                else -> error("Unexpected request")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 })
            assertNull(provider.resolveStream(id))
            assertEquals(StreamFailure.Busy, provider.failure(id))
            assertEquals(3, swCalls) // initial + 2 bounded refreshes on VISIONOS
            assertEquals(5, players) // 3 VISIONOS attempts + 2 fallback clients (bounded by MAX_CLIENT_ATTEMPTS=3)
        }
    }

    @Test fun globalClientCooldownActivatesAfterTwoDistinctVideos() {
        var time = 0L
        val health = PlaybackClientHealth { time }
        health.markFailed("video000001", "VISIONOS@0.1", 403)
        assertTrue(health.isBlocked("video000001", "VISIONOS@0.1"))
        assertFalse(health.isBlocked("video000002", "VISIONOS@0.1"))
        health.markFailed("video000002", "VISIONOS@0.1", 403)
        assertTrue(health.isBlocked("video000003", "VISIONOS@0.1"))
        // After 2-minute global cooldown expires, unrelated video is unblocked while failed ones stay blocked.
        time = 2 * 60_000L + 1L
        assertFalse(health.isBlocked("video000003", "VISIONOS@0.1"))
        assertTrue(health.isBlocked("video000001", "VISIONOS@0.1"))
        // After 10-minute per-video backoff expires, video000001 is unblocked.
        time = 10 * 60_000L + 1L
        assertFalse(health.isBlocked("video000001", "VISIONOS@0.1"))
    }

    @Test fun videoRejectsMismatchedIdsAndAudioProbesWithoutPoisoningAudio() = runBlocking {
        for (returnedId in listOf("visual00001", id)) {
            var probes = 0
            val http = client { request ->
                when (request.url.encodedPath) {
                    "/sw.js_data" -> respond(visitor)
                    "/youtubei/v1/next" -> respond("""{"playlistPanelVideoRenderer":{
                        "videoId":"$id","musicVideoType":"MUSIC_VIDEO_TYPE_OMV"}}""")
                    "/youtubei/v1/player" -> respond("""{"playabilityStatus":{"status":"OK"},
                        "videoDetails":{"videoId":"$returnedId"},"streamingData":{"formats":[{
                        "mimeType":"video/mp4; codecs=avc1.4d401e","width":640,"height":360,
                        "url":"https://media.invalid/video"}]}}""")
                    "/video" -> {
                        probes++
                        respond("audio", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/mp4"))
                    }
                    else -> error("Unexpected request")
                }
            }
            try {
                val provider = YouTubeProvider(http, System::currentTimeMillis)
                val track = Track(id, provider.name, "Calibration", Artist("Aura"), availability = Availability.Stream)
                assertFailsWith<ProviderFailureException> { provider.resolveMusicVideo(track) { _, _, _, _ -> true } }
                assertEquals(if (returnedId == id) 1 else 0, probes)
                assertNull(provider.failure(id))
            } finally {
                http.close()
            }
        }
    }

    @Test fun absentRecordingIdFailsBeforeAnyAudioProbe() = runBlocking {
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/player" -> respond(allowed.replace("videoId", "unknown"))
                else -> error("Unverified content must not be probed")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 })
            assertNull(provider.resolveStream(id))
            assertEquals(StreamFailure.Missing, provider.failure(id))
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
                val provider = YouTubeProvider(http, { 0 })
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
                        2 -> respond("", HttpStatusCode.fromValue(451))
                        3 -> respond("", HttpStatusCode.BadGateway)
                        else -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                    }
                }
                else -> error("Unexpected format fallback")
            }
        }.use { http ->
            val provider = YouTubeProvider(http, { 0 })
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

    @Test fun legacySpotifyCannotPlayAndDirectYouTubeRequiresApprovalAndPreservesHeaders() = runBlocking {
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
            val youtube = YouTubeProvider(http, { 0 })
            val spotify = SpotifyProvider(http) { 0 }
            val track = Track("sample", spotify.name, "Calibration", Artist("Aura"), durationMs = 10000,
                availability = Availability.Stream)
            assertFalse(track.isPlayableWith(mapOf(spotify.name to spotify)))
            assertNull(spotify.resolve(track))
            assertEquals(0, players)
            assertEquals(0, probes)
            val direct = track.copy(provider = youtube.name, id = id)
            assertNull(youtube.resolveStream(id))
            assertEquals(StreamFailure.Denied, youtube.failure(id))
            assertEquals(1, players)
            assertEquals(0, probes)
            youtube.invalidate(direct)
            val resolved = assertNotNull(youtube.resolveStream(id))
            assertEquals(YtClients.VISIONOS.mediaHeaders(), resolved.headers)
            assertEquals(2, players)
            assertEquals(1, probes)
            assertNull(youtube.failure(id))
            assertEquals(1, Playlist("mixed", listOf(track, direct, direct))
                .resolveQueue(mapOf(youtube.name to youtube, spotify.name to spotify), direct, 2)?.startIndex)
        }
    }

    @Test fun spotifyWithYouTubeResolvesMatchedStreamAndRejectsMismatch() = runBlocking {
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/search" -> respond(search)
                "/youtubei/v1/player" -> respond(allowed)
                "/a" -> respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                else -> error("Unexpected media request")
            }
        }.use { http ->
            val youtube = YouTubeProvider(http, { 0 })
            val spotify = SpotifyProvider(http, { 0 }, youtube)
            assertTrue(Capability.Playback in spotify.capabilities)
            assertTrue(Capability.Download in spotify.capabilities)
            assertTrue(Capability.DiskCache in spotify.capabilities)

            val matched = Track("sp-match", spotify.name, "Calibration", Artist("Aura"), durationMs = 10_000L, availability = Availability.MetadataOnly)
            assertTrue(matched.isPlayableWith(mapOf(spotify.name to spotify)))
            assertTrue(matched.canDownloadOffline(spotify))
            val stream = assertNotNull(spotify.resolveStream(matched))
            assertEquals("https://media.invalid/a?sig=private", stream.url)
            assertEquals(id, spotify.matchedYouTubeId(matched))
            assertNull(spotify.failure(matched.id))

            val wrong = Track("sp-wrong", spotify.name, "Completely Different Song", Artist("Nobody"), durationMs = 240_000L, availability = Availability.Stream)
            assertNull(spotify.resolveStream(wrong))
            assertEquals(StreamFailure.NoMatch, spotify.failure(wrong.id))
            assertNull(spotify.matchedYouTubeId(wrong))
        }
    }

    @Test fun searchDoesNotRetryDeniedRequestOrSwitchExtractors() = runBlocking {
        var calls = 0
        client {
            if (++calls == 1) respond(visitor) else respond("", HttpStatusCode.Forbidden)
        }.use { http ->
            val youtube = YouTubeProvider(http, { 0 })
            val page = Catalogue(listOf(youtube)).load("Calibration")
            assertTrue(page.tracks.isEmpty())
            assertTrue(page.notice.orEmpty().contains(StreamFailure.Denied.message))
            assertEquals(2, calls)
        }
    }

    @Test fun aRouteChangeDuringResolutionCannotPublishTheOldUrl() = runBlocking<Unit> {
        lateinit var provider: YouTubeProvider
        var switch = true
        client { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond(visitor)
                "/youtubei/v1/player" -> respond(allowed)
                else -> {
                    if (switch) {
                        switch = false
                        provider.onNetworkChanged()
                    }
                    respond("ok", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/webm"))
                }
            }
        }.use { http ->
            provider = YouTubeProvider(http, { 0 })
            assertNull(provider.resolveStream(id))
            assertEquals(StreamFailure.Network, provider.failure(id))
            assertNotNull(provider.resolveStream(id))
        }
    }
}
