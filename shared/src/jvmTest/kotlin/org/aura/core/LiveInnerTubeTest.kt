package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class LiveInnerTubeTest {
    @Test fun directSearch() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val session = InnerTubeSession(http, System::currentTimeMillis)
            val tracks = session.searchSongs("Bach Goldberg Variations")
            assertTrue(tracks.isNotEmpty(), "InnerTube search returned no tracks")
        } finally {
            http.close()
        }
    }
}
