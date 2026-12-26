package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.*

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
internal fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(key: String) = get(key) as? JsonObject
internal fun JsonObject.present(key: String) = get(key)?.let { it !is JsonNull } == true

private const val MAX_RESPONSE = 2_000_000L
private const val FRESH_MS = 180_000L

/** Rate limit and cache independently so a provider outage never blocks another provider. */
abstract class RemoteProvider(
    final override val name: String,
    private val client: HttpClient,
    private val now: () -> Long,
    private val intervalMs: Long,
    final override val capabilities: Set<Capability> = Capability.entries.toSet(),
    private val agent: String = "Aura/0.3.0 (Android music player)",
) : MusicProvider {
    private val lock = Mutex()
    private var nextRequest = 0L
    private var backoffUntil = 0L
    private data class Cached(val time: Long, val page: Page)
    private val pages = linkedMapOf<Pair<String, Int>, Cached>()

    protected open fun accepts(query: String) = true
    protected abstract fun endpoint(query: String, offset: Int): Url
    protected abstract suspend fun parse(body: JsonElement, offset: Int): Page

    final override fun resolve(track: Track): String? {
        if (Capability.Playback !in capabilities) return null
        val ref = track.stream ?: return null
        return ref.url.takeIf {
            track.availability == Availability.Stream && track.provider == name &&
                ref.provider == name && ref.id == track.id
        }
    }

    final override suspend fun browse(query: String, offset: Int): Page = lock.withLock {
        if (query.isBlank() && Capability.Discover !in capabilities) return Page(emptyList())
        if (!accepts(query)) return Page(emptyList())
        val key = query to offset
        pages[key]?.takeIf { now() - it.time in 0 until FRESH_MS }?.let { return it.page }
        if (now() < backoffUntil) return busy()
        try {
            val page = parse(fetch(endpoint(query, offset)), offset)
            if (page.notice != null) return page
            if (pages.size >= 16) pages.remove(pages.keys.first())
            pages[key] = Cached(now(), page)
            page
        } catch (limit: SlowDown) {
            backoffUntil = now() + limit.seconds * 1000
            busy()
        }
    }

    // Explicit detail requests share the search quota, including Retry-After.
    protected suspend fun detail(url: Url): JsonElement = lock.withLock {
        if (now() < backoffUntil) throw SlowDown((backoffUntil - now() + 999) / 1000)
        try {
            fetch(url)
        } catch (limit: SlowDown) {
            backoffUntil = now() + limit.seconds * 1000
            throw limit
        }
    }

    protected suspend fun fetch(url: Url): JsonElement {
        repeat(2) { attempt ->
            delay((nextRequest - now()).coerceIn(0, intervalMs))
            nextRequest = now() + intervalMs
            try {
                return client.prepareGet(url) {
                    userAgent(agent)
                    timeout { connectTimeoutMillis = 5000; requestTimeoutMillis = 12000 }
                }.execute { response ->
                    when (response.status.value) {
                        429, 503 -> {
                            val retry = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull() ?: 60
                            throw SlowDown(retry.coerceIn(5, 86400))
                        }
                        in 500..599 -> throw IOException("Temporary provider error")
                        200 -> Unit
                        else -> error("Provider declined request")
                    }
                    val bytes = response.bodyAsChannel().readRemaining(MAX_RESPONSE + 1).readByteArray()
                    require(bytes.size <= MAX_RESPONSE)
                    Json.parseToJsonElement(bytes.decodeToString())
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: IOException) {
                if (attempt == 1) throw e
            }
        }
        error("No response")
    }

    private fun busy(): Page {
        val seconds = (backoffUntil - now() + 999) / 1000
        return Page(emptyList(), notice = "$name is busy. Retry in ${seconds}s.")
    }
}
