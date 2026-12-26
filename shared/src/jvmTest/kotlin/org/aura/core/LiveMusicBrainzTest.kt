package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Opt-in public-network contract. Kept out of deterministic jvmTest. */
class LiveMusicBrainzTest {
    @Test fun mainstreamRecordingResolvesOnlyItsPublishedFreeStreamingRelation() = runBlocking {
        val contact = System.getProperty("auraSupportEmail") ?: error("Missing configured support contact")
        HttpClient(OkHttp).use { client ->
            val provider = MusicBrainz(client, System::currentTimeMillis, contact)
            val track = provider.browse("The Weeknd Blinding Lights", 0).tracks
                .firstOrNull { it.id == "5bdbfe86-4ad5-4c19-8d29-ee5f30ba628b" }
            assertNotNull(track, "MusicBrainz should return the exact recording ID")
            val video = try {
                provider.videoFor(track)
            } catch (limited: SlowDown) {
                Assume.assumeNoException("MusicBrainz declined the external relationship lookup", limited)
                null
            }
            assertNotNull(video, "Recording should expose a free-streaming relationship")
            assertEquals("4NRXx6U8ABQ", video.id)
        }
    }
}
