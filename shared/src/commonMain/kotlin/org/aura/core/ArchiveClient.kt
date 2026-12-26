package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.delay
import kotlinx.io.readByteArray

private const val MAX_BYTES = 1_500_000

class ArchiveClient(private val client: HttpClient) {
    suspend fun manifest(): String {
        repeat(2) { attempt ->
            try {
                return client.prepareGet("https://archive.org/metadata/MusopenCollectionAsFlac") {
                    userAgent("Aura/0.1 (Android music player)")
                    timeout { requestTimeoutMillis = 30_000; connectTimeoutMillis = 10_000 }
                }.execute { response ->
                    val status = response.status.value
                    if (status == 429 || status == 503) {
                        val retry = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
                        throw SlowDown(retry?.coerceIn(5, 86400) ?: 60)
                    }
                    if (status in 400..499) throw Restricted()
                    check(status == 200)
                    val data = response.bodyAsChannel().readRemaining(MAX_BYTES + 1L).readByteArray()
                    check(data.size <= MAX_BYTES)
                    data.decodeToString()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: kotlinx.io.IOException) {
                if (attempt == 1) throw e
            } catch (e: IllegalStateException) {
                if (attempt == 1) throw e
            }
            delay(1000)
        }
        error("No response")
    }
}
