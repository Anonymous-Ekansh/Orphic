package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class LiveInnerTubeTest {
    @Test fun officialVideoAndMixMetadata() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val session = InnerTubeSession(http, System::currentTimeMillis)
            // A positive search fixture needs an official video with the same recording length.
            // The 226s studio cut of Take On Me and its 244s video require an explicit provider link.
            val query = "Never Gonna Give You Up Rick Astley"
            val song = session.searchSongs(query).first()
            val panel = linkedVideo(session.videoPanel(song.id), song.id)
            val videos = session.searchVideos("$query official music video")
            val match = matchOfficialVideo(song, videos)
            println("Video panel linked=${panel != null}, video results=${videos.size}, search match=${match != null}")
            assertTrue(panel != null || match != null, "No official counterpart in metadata")
            val mixes = session.searchVideos("official Bollywood mashup")
            val filtered = qualityRemixes(mixes)
            println("Mashup results=${mixes.size}, eligible=${filtered.size}")
            assertTrue(filtered.isNotEmpty(), "No eligible mashup metadata")
        } finally {
            http.close()
        }
    }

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
