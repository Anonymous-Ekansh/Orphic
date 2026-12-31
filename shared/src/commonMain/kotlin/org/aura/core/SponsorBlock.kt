package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.serialization.json.*

data class SponsorSegment(val startMs: Long, val endMs: Long, val category: String) {
    init {
        require(startMs >= 0L && endMs > startMs)
    }
}

/** Finds the skip target if [positionMs] sits inside a non-music segment (with small re-skip guard). */
fun activeSponsorSkipMs(segments: List<SponsorSegment>, positionMs: Long): Long? =
    segments.firstOrNull { positionMs in it.startMs until (it.endMs - 400L) }?.endMs

/** Parses SponsorBlock skipSegments JSON, keeping only music-relevant non-music categories. */
internal fun parseSponsorSegments(body: String): List<SponsorSegment> {
    val rows = runCatching { Json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptyList()
    return rows.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val category = (obj["category"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if (category !in SPONSOR_CATEGORIES) return@mapNotNull null
        val span = obj["segment"] as? JsonArray ?: return@mapNotNull null
        val startSec = (span.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        val endSec = (span.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
        if (!startSec.isFinite() || !endSec.isFinite() || startSec < 0 || endSec > 86_400) return@mapNotNull null
        if (obj["actionType"]?.let { (it as? JsonPrimitive)?.content }?.let { it != "skip" } == true) return@mapNotNull null
        val startMs = (startSec * 1000.0).toLong().coerceAtLeast(0L)
        val endMs = (endSec * 1000.0).toLong()
        if (endMs - startMs < 1_000L) null else SponsorSegment(startMs, endMs, category)
    }.sortedBy { it.startMs }
}

private val SPONSOR_CATEGORIES = setOf("music_offtopic", "intro", "outro")

/** Opt-in lookup for non-music segments on YouTube recordings. Disabled unless toggled on. */
class SponsorBlockClient(private val http: HttpClient) {
    suspend fun segments(videoId: String): List<SponsorSegment> {
        if (!Regex("[A-Za-z0-9_-]{11}").matches(videoId)) return emptyList()
        return try {
            val response = http.get("https://sponsor.ajay.app/api/skipSegments") {
                parameter("videoID", videoId)
                parameter("categories", """["music_offtopic","intro","outro"]""")
                timeout { connectTimeoutMillis = 4_000; requestTimeoutMillis = 6_000 }
            }
            if (response.status.value != 200) emptyList()
            else parseSponsorSegments(response.bodyAsText())
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) { emptyList() }
    }
}
