package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class Batch4Test {
    private val sampleTrack = Track(
        id = "t1",
        provider = "YouTube",
        title = "Midnight Echo",
        artist = Artist("Orphic Ensemble"),
        album = Album("Late Sessions"),
        durationMs = 210_000L,
        availability = Availability.Stream,
    )

    @Test
    fun listeningEqFieldsRoundTripWithDefaults() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacy = json.decodeFromString(Listening.serializer(), "{}")
        assertFalse(legacy.eqEnabled)
        assertEquals(EqPreset.Flat, legacy.eqPreset)
        assertEquals(5, legacy.eqBands.size)
        assertEquals(0, legacy.bassBoost)
        assertTrue(legacy.mediaCacheEnabled)
        assertFalse(legacy.listenBrainzEnabled)

        val custom = legacy.copy(
            eqEnabled = true,
            eqPreset = EqPreset.Custom,
            eqBands = listOf(400, 100, 0, 200, 350),
            bassBoost = 500,
        )
        val encoded = json.encodeToString(Listening.serializer(), custom)
        val decoded = json.decodeFromString(Listening.serializer(), encoded)
        assertEquals(custom, decoded)
    }

    @Test
    fun listenBrainzValidatesAndSubmits(): Unit = runBlocking {
        var sawAuth = ""
        var sawType = ""
        val engine = MockEngine { request ->
            sawAuth = request.headers[HttpHeaders.Authorization].orEmpty()
            when {
                request.url.encodedPath.endsWith("/validate-token") -> respond(
                    content = """{"valid":true,"user_name":"orphic_listener"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                request.url.encodedPath.endsWith("/submit-listens") -> {
                    sawType = request.body.toString()
                    respond(
                        content = """{"status":"ok"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = ListenBrainzClient(HttpClient(engine))
        val validated = client.validateToken("12345678-abcd-efgh")
        assertTrue(validated.isSuccess)
        assertEquals("orphic_listener", validated.getOrNull())
        assertEquals("Token 12345678-abcd-efgh", sawAuth)

        assertTrue(client.submitNowPlaying("12345678-abcd-efgh", sampleTrack))
        assertTrue(client.submitListen("12345678-abcd-efgh", sampleTrack, 1_700_000_000L))
        assertTrue(sawType.isNotBlank())
    }

    @Test
    fun listenBrainzRejectsInvalidToken(): Unit = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"valid":false}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ListenBrainzClient(HttpClient(engine))
        val result = client.validateToken("invalid-token-value")
        assertTrue(result.isFailure)
    }

    @Test fun updateLinksStayOnTheReleaseRepository() {
        HttpClient(MockEngine { error("Unexpected network request") }).use { client ->
            val checker = UpdateChecker(client)
            fun parse(tag: String, name: String) = checker.parse("0.5.0", Json.parseToJsonElement(
                """{"tag_name":"$tag","html_url":"https://example.org","body":"New fixes",
                    "assets":[{"name":"$name","state":"uploaded","browser_download_url":"https://example.org/other.apk"}]}"""
            ).jsonObject)
            val release = assertIs<UpdateStatus.Available>(parse("v0.6.0", "orphic-v0.6.0-android.apk"))
            assertEquals("New fixes", release.notes)
            assertEquals("https://github.com/Anonymous-Ekansh/Orphic/releases/download/v0.6.0/orphic-v0.6.0-android.apk", release.url)
            assertEquals("https://github.com/Anonymous-Ekansh/Orphic/releases/tag/v0.6.0",
                assertIs<UpdateStatus.Available>(parse("v0.6.0", "../other.apk")).url)
            assertIs<UpdateStatus.Unavailable>(parse("v0.6.0-beta", "app.apk"))
            assertIs<UpdateStatus.UpToDate>(parse("v0.5.0", "app.apk"))
        }
    }

    @Test
    fun updateCheckerComparesSemverAndHandlesMissingRelease(): Unit = runBlocking {
        assertTrue(UpdateChecker.compareVersions("0.4.0", "0.5.0") < 0)
        assertEquals(0, UpdateChecker.compareVersions("0.4.0", "v0.4.0"))
        assertTrue(UpdateChecker.compareVersions("1.2.0", "1.1.9") > 0)

        val newerEngine = MockEngine {
            respond(
                content = """{"tag_name":"v0.5.0","html_url":"https://example.com/r","body":"New release notes"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val avail = UpdateChecker(HttpClient(newerEngine)).check("0.4.0")
        assertIs<UpdateStatus.Available>(avail)
        assertEquals("0.5.0", avail.version)

        val missingEngine = MockEngine { respond("", HttpStatusCode.NotFound) }
        val upToDate = UpdateChecker(HttpClient(missingEngine)).check("0.4.0")
        assertIs<UpdateStatus.UpToDate>(upToDate)
    }
}
