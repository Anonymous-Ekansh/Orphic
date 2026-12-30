package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import kotlin.math.abs

@kotlinx.serialization.Serializable
data class LyricLine(val timeMs: Long?, val text: String)
@kotlinx.serialization.Serializable
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val plain: String = "")

const val MAX_LYRIC_CARD_LINES = 8

/** Use original indices so choosing a repeated line shares the correct verse. */
fun Lyrics.cardLines(startIndex: Int, count: Int): List<String> {
    if (startIndex !in lines.indices || count <= 0) return emptyList()
    return lines.asSequence().drop(startIndex).map { it.text.trim() }
        .filter { it.isNotBlank() }.take(count.coerceAtMost(MAX_LYRIC_CARD_LINES)).toList()
}

interface LyricsCache {
    fun get(key: String): Lyrics?
    fun put(key: String, lyrics: Lyrics)
}

object LrcParser {
    private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]")

    fun parse(lrc: String): List<LyricLine> {
        val timed = mutableListOf<Pair<Long, String>>()
        for (raw in lrc.lineSequence()) {
            val times = stamp.findAll(raw).map { match ->
                val minutes = match.groupValues[1].toLongOrNull() ?: 0L
                val seconds = match.groupValues[2].toLongOrNull() ?: 0L
                val fraction = when (match.groupValues[3].length) {
                    3 -> match.groupValues[3].toLong()
                    2 -> match.groupValues[3].toLong() * 10
                    1 -> match.groupValues[3].toLong() * 100
                    else -> 0L
                }
                minutes * 60_000 + seconds * 1000 + fraction
            }.toList()
            if (times.isEmpty()) continue
            val text = raw.replace(stamp, "").trim()
            if (text.isEmpty()) continue
            for (time in times) timed += time to text
        }
        return timed.sortedBy { it.first }.map { LyricLine(it.first, it.second) }
    }
}

data class LyricCandidate(
    val title: String,
    val artist: String,
    val durationSeconds: Double,
    val synced: String?,
    val plain: String?,
    val instrumental: Boolean,
) {
    val usable: Boolean get() = instrumental || !synced.isNullOrBlank() || !plain.isNullOrBlank()
}

internal fun pickLyrics(candidates: List<LyricCandidate>, durationMs: Long, title: String, artist: String): LyricCandidate? {
    val target = durationMs / 1000.0
    fun score(candidate: LyricCandidate): Double {
        var score = 0.0
        if (!candidate.synced.isNullOrBlank()) score += 4.0
        if (durationMs > 0 && candidate.durationSeconds > 0) {
            val delta = abs(candidate.durationSeconds - target)
            score += when {
                delta <= 2 -> 8.0
                delta <= 5 -> 4.0
                delta <= 10 -> 1.0
                else -> -4.0
            }
        }
        val a = normalize(candidate.title)
        val b = normalize(title)
        if (a.isNotEmpty() && b.isNotEmpty() && (a.contains(b) || b.contains(a))) score += 2.0
        val c = normalize(candidate.artist)
        val d = normalize(artist)
        if (c.isNotEmpty() && d.isNotEmpty() && (c.contains(d) || d.contains(c))) score += 2.0
        return score
    }
    return candidates.filter { it.usable }.maxByOrNull(::score)
}

private fun normalize(text: String) = text.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()

private fun cleanTitle(title: String): String {
    var text = title
    repeat(3) { text = text.replace(Regex("""\s*[(\[（【].*?[)\]）】]"""), " ") }
    return text.replace(Regex("""\s+"""), " ").trim().ifBlank { title.trim() }
}

private fun cleanArtist(artist: String): String = artist
    .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""\s*\b(VEVO|Official)\b""", RegexOption.IGNORE_CASE), "")
    .trim().ifBlank { artist.trim() }

/** Fetch synced lyrics for a track from LRCLIB on demand with optional offline disk cache. */
class LyricsClient(
    private val client: HttpClient,
    private val now: () -> Long,
    private val diskCache: LyricsCache? = null,
) {
    private data class Cached(val at: Long, val lyrics: Lyrics?)
    private val lock = Mutex()
    private val cache = linkedMapOf<String, Cached>()

    suspend fun forTrack(track: Track): Lyrics? {
        val key = track.provider + ":" + track.id
        lock.withLock {
            cache[key]?.takeIf { now() - it.at < 3_600_000L }?.let { return it.lyrics }
        }
        val lyrics = try {
            fetch(track)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            diskCache?.get(key)?.let { cached ->
                lock.withLock { cache[key] = Cached(now(), cached) }
                return cached
            }
            null
        }
        if (lyrics != null) {
            runCatching { diskCache?.put(key, lyrics) }
        } else {
            diskCache?.get(key)?.let { cached ->
                lock.withLock { cache[key] = Cached(now(), cached) }
                return cached
            }
        }
        lock.withLock {
            if (cache.size >= 32) cache.remove(cache.keys.first())
            cache[key] = Cached(now(), lyrics)
        }
        return lyrics
    }

    private suspend fun fetch(track: Track): Lyrics? {
        val title = cleanTitle(track.title)
        val artist = cleanArtist(track.artist.name)
        if (title.isBlank()) return null
        val candidates = mutableListOf<LyricCandidate>()
        withTimeoutOrNull(6_000) {
            try {
                candidates += search(title, artist)
                if (title != track.title.trim() && candidates.none { it.usable && !it.synced.isNullOrBlank() }) {
                    candidates += search(track.title.trim(), artist)
                }
                if (candidates.none { it.usable }) {
                    candidates += query("q" to listOf(title, artist).filter(String::isNotBlank).joinToString(" "))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Keep earlier results and continue to the next source.
            }
        }
        val best = pickLyrics(candidates, track.durationMs, title, artist)
        if (best != null) {
            if (best.instrumental && best.synced.isNullOrBlank() && best.plain.isNullOrBlank()) {
                return Lyrics(listOf(LyricLine(null, "Instrumental")), synced = false, plain = "Instrumental")
            }
            val synced = best.synced?.takeIf { it.isNotBlank() }
            if (synced != null) {
                val lines = LrcParser.parse(synced)
                if (lines.isNotEmpty()) return Lyrics(lines, synced = true, plain = best.plain.orEmpty())
            }
            val plain = best.plain?.takeIf { it.isNotBlank() }
            if (plain != null) return Lyrics(plain.lines().map { LyricLine(null, it) }, synced = false, plain = plain)
        }
        return withTimeoutOrNull(4_000) { fetchLyricsPlus(title, artist, track.durationMs) }
            ?: withTimeoutOrNull(4_000) { fetchLyricsOvh(title, artist) }
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) { null }

    private suspend fun fetchLyricsPlus(title: String, artist: String, durationMs: Long): Lyrics? {
        if (title.isBlank()) return null
        val response = attempt {
            client.get("https://lyricsplus.binimum.org/v2/lyrics/get") {
                parameter("title", title)
                if (artist.isNotBlank()) parameter("artist", artist)
                if (durationMs > 0L) parameter("duration", (durationMs / 1000L).toString())
                header(HttpHeaders.UserAgent, "Orphic/0.7 (Android music player)")
                timeout { connectTimeoutMillis = 5_000; requestTimeoutMillis = 8_000 }
            }
        } ?: return null
        if (response.status.value != 200) return null
        val root = attempt { Json.parseToJsonElement(response.bodyAsText()).jsonObject } ?: return null
        val rows = root["lyrics"] as? JsonArray ?: return null
        val lines = rows.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val text = (obj["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val time = (obj["time"] as? JsonPrimitive)?.longOrNull
            LyricLine(time, text)
        }
        if (lines.isEmpty()) return null
        val plain = lines.joinToString("\n") { it.text }
        val synced = lines.all { it.timeMs != null && it.timeMs >= 0L &&
            (durationMs <= 0L || it.timeMs <= durationMs + 5000) } && lines.map { it.timeMs }.distinct().size > 1
        val ordered = if (synced) lines.sortedBy { it.timeMs } else lines.map { it.copy(timeMs = null) }
        return Lyrics(ordered, synced = synced, plain = plain)
    }

    private suspend fun fetchLyricsOvh(title: String, artist: String): Lyrics? {
        if (title.isBlank() || artist.isBlank()) return null
        val response = attempt {
            client.get("https://api.lyrics.ovh/v1/${artist.encodeURLPathPart()}/${title.encodeURLPathPart()}") {
                header(HttpHeaders.UserAgent, "Orphic/0.7 (Android music player)")
                timeout { connectTimeoutMillis = 5_000; requestTimeoutMillis = 8_000 }
            }
        } ?: return null
        if (response.status.value != 200) return null
        val plain = attempt {
            (Json.parseToJsonElement(response.bodyAsText()).jsonObject["lyrics"] as? JsonPrimitive)?.contentOrNull
        }?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return Lyrics(plain.lines().map { LyricLine(null, it) }, synced = false, plain = plain)
    }

    private suspend fun search(title: String, artist: String): List<LyricCandidate> {
        val params = buildList {
            add("track_name" to title)
            if (artist.isNotBlank()) add("artist_name" to artist)
        }
        return query(*params.toTypedArray())
    }

    private suspend fun query(vararg params: Pair<String, String>): List<LyricCandidate> {
        val response = client.get("https://lrclib.net/api/search") {
            params.forEach { (key, value) -> parameter(key, value) }
            header(HttpHeaders.UserAgent, "Orphic/0.4 (personal Android music player)")
            timeout { connectTimeoutMillis = 6_000; requestTimeoutMillis = 10_000 }
        }
        if (response.status.value != 200) return emptyList()
        val body = response.bodyAsText()
        val rows = attempt { Json.parseToJsonElement(body).jsonArray } ?: return emptyList()
        return rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (item[key] as? JsonPrimitive)?.contentOrNull
            LyricCandidate(
                title = text("trackName").orEmpty(),
                artist = text("artistName").orEmpty(),
                durationSeconds = text("duration")?.toDoubleOrNull() ?: 0.0,
                synced = text("syncedLyrics"),
                plain = text("plainLyrics"),
                instrumental = (item["instrumental"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }
}
