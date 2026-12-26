package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import kotlinx.coroutines.runBlocking
import kotlin.test.Test

class LiveInnerTubeTest {
    @Test fun directSearch() = runBlocking {
        val http = HttpClient(OkHttp) { install(HttpTimeout) }
        try {
            val session = InnerTubeSession(http, System::currentTimeMillis)
            val visitor = try {
                session.visitorData()
            } catch (e: Exception) {
                println("IT visitor error=${e::class.simpleName} ${e.message}")
                ""
            }
            println("IT visitor len=${visitor.length} head=${visitor.take(30)}")
            try {
                val tracks = session.searchSongs("Khat Navjot Ahuja")
                println("IT search count=${tracks.size} first=${tracks.take(3).map { "${it.id}|${it.title}|${it.artist.name}|${it.durationMs}" }}")
            } catch (e: Exception) {
                println("IT search error=${e::class.simpleName} ${e.message} cause=${e.cause}")
            }
            val resolver = YouTubePlaybackResolver(http, session, System::currentTimeMillis)
            try {
                val stream = resolver.resolve("KrJ5c-Egz-U")
                println("IT resolve client=${stream.client} itag=${stream.itag} url=${stream.url.take(60)}")
            } catch (e: Exception) {
                println("IT resolve error=${e::class.simpleName} ${e.message}")
            }
        } finally {
            http.close()
        }
    }
}
