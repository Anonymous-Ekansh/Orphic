package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/** Opt-in contract checks. Use HEAD only on artist streams. No recordings are copied. */
class LiveProviderTest {
    @Test fun audius() = checkProvider { Audius(it, System::currentTimeMillis) }
    @Test fun netlabels() = checkProvider { Netlabels(it, System::currentTimeMillis) }

    private fun checkProvider(create: (HttpClient) -> MusicProvider) = runBlocking {
        HttpClient(OkHttp) { install(HttpTimeout) }.use { http ->
            val source = create(http)
            val discovery = source.browse("", 0)
            assertTrue(discovery.tracks.isNotEmpty(), discovery.notice)
            val search = source.browse("ambient", 0)
            val next = source.browse("ambient", assertNotNull(search.next))
            assertTrue(next.tracks.any { track -> search.tracks.none { it.id == track.id } })
            assertTrue(discovery.tracks.any { it.availability == Availability.Stream }, discovery.notice)
            val first = search.tracks.first { it.availability == Availability.Stream }
            assertNotNull(first.credit)
            val uri = assertNotNull(source.resolve(first))
            val response = http.head(uri) { timeout { requestTimeoutMillis = 20000 } }
            println("${source.name}: discovery ${discovery.tracks.size}, search ${search.tracks.size} + ${next.tracks.size}, HEAD ${response.status} ${response.contentType()}")
            assertTrue(response.status.isSuccess())
            assertTrue(response.contentType()?.contentType == "audio")
        }
    }
}
