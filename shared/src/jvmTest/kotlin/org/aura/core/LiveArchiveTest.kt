package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.*
import io.ktor.client.engine.okhttp.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import org.aura.db.AuraDatabase
import java.io.File
import kotlin.test.*

class LiveArchiveTest {
    @Test
    fun searchResolveAndReadPublicDomainRecording() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("AURA_LIVE") == "1")
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            AuraDatabase.Schema.create(driver)
            HttpClient(OkHttp) { install(HttpTimeout) }.use { http ->
                val archive = ArchiveClient(http)
                val provider = Musopen(AuraDatabase(driver), System::currentTimeMillis, archive::manifest)
                val result = Catalogue(listOf(provider)).load("Bach Variation 4")
                assertNull(result.notice)
                val track = result.tracks.first { it.title.endsWith("Variation 4") }
                val uri = assertNotNull(provider.resolve(track))
                assertTrue(uri.endsWith(".mp3"))
                http.prepareGet(uri) {
                    header(HttpHeaders.Range, "bytes=0-")
                    timeout { requestTimeoutMillis = 60_000 }
                }.execute { response ->
                    assertTrue(response.status.isSuccess(), response.status.toString())
                    val bytes = response.bodyAsChannel().readRemaining(2_000_000).readByteArray()
                    assertTrue(bytes.size in 1_000_000 until 2_000_000)
                    response.contentLength()?.let { assertEquals(it, bytes.size.toLong()) }
                    assertTrue(bytes.decodeToString(0, 3) == "ID3" || bytes[0] == (-1).toByte())
                    val output = File("build/verification/musopen.mp3")
                    output.parentFile.mkdirs()
                    output.writeBytes(bytes)
                }
            }
        }
    }
}
