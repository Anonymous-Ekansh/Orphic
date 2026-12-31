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
data class LyricWord(
    val timeMs: Long,
    val endMs: Long? = null,
    val start: Int,
    val end: Int,
)

@kotlinx.serialization.Serializable
data class LyricLine(
    val timeMs: Long?,
    val text: String,
    val words: List<LyricWord> = emptyList(),
) {
    /** Character offset in [text] covered by timed words that have started by [elapsedMs]. */
    fun reachedCharOffset(elapsedMs: Long): Int {
        if (words.isEmpty()) return 0
        var reached = 0
        for (word in words) {
            if (word.timeMs <= elapsedMs) reached = maxOf(reached, word.end)
            else break
        }
        return reached.coerceIn(0, text.length)
    }
}

@kotlinx.serialization.Serializable
data class Lyrics(val lines: List<LyricLine>, val synced: Boolean, val plain: String = "") {
    val hasWordTiming: Boolean get() = synced && lines.any { it.words.isNotEmpty() }
}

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
    private val wordStamp = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")

    private fun toMs(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        if (seconds >= 60L) return null
        val fracRaw = match.groupValues[3]
        val fraction = when (fracRaw.length) {
            3 -> fracRaw.toLongOrNull() ?: return null
            2 -> (fracRaw.toLongOrNull() ?: return null) * 10
            1 -> (fracRaw.toLongOrNull() ?: return null) * 100
            else -> 0L
        }
        return minutes * 60_000 + seconds * 1000 + fraction
    }

    /** Validates word timings against [textLength], optional [lineTimeMs] and track [durationMs]. */
    fun validateWords(
        words: List<LyricWord>,
        textLength: Int,
        lineTimeMs: Long? = null,
        durationMs: Long = 0L,
    ): List<LyricWord> {
        if (words.isEmpty() || textLength <= 0) return emptyList()
        var prevTime = -1L
        var prevEnd = 0
        for (word in words) {
            if (word.timeMs < 0L || word.timeMs < prevTime) return emptyList()
            if (word.endMs != null && (word.endMs < word.timeMs ||
                    (durationMs > 0L && word.endMs > durationMs + 5_000L))) return emptyList()
            if (word.start < 0 || word.end <= word.start || word.end > textLength) return emptyList()
            if (word.start < prevEnd) return emptyList()
            prevTime = word.timeMs
            prevEnd = word.end
        }
        if (lineTimeMs != null && words.first().timeMs < lineTimeMs - 500L) return emptyList()
        if (durationMs > 0L && words.last().timeMs > durationMs + 5_000L) return emptyList()
        return words
    }

    private fun parseEnhancedLine(rawBody: String, lineTimeMs: Long): Pair<String, List<LyricWord>> {
        val matches = wordStamp.findAll(rawBody).toList()
        if (matches.isEmpty()) return rawBody.trim() to emptyList()
        val text = StringBuilder()
        val words = ArrayList<LyricWord>(matches.size)
        var invalid = false
        for (i in matches.indices) {
            val match = matches[i]
            if (i == 0 && match.range.first > 0) {
                val lead = rawBody.substring(0, match.range.first)
                if (lead.isNotBlank()) text.append(lead.trimStart())
            }
            val startMs = toMs(match)
            val segEnd = if (i + 1 < matches.size) matches[i + 1].range.first else rawBody.length
            val rawSeg = rawBody.substring(match.range.last + 1, segEnd)
            val segment = if (i == matches.lastIndex) rawSeg.trimEnd() else rawSeg
            val startIdx = text.length
            text.append(segment)
            val endIdx = text.length
            if (startMs == null) {
                invalid = true
            } else if (segment.isNotBlank()) {
                val trimLead = segment.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val trimTrail = segment.indexOfLast { !it.isWhitespace() }
                val wStart = startIdx + trimLead
                val wEnd = startIdx + trimTrail + 1
                val nextMs = matches.getOrNull(i + 1)?.let(::toMs)
                if (nextMs != null && nextMs < startMs) invalid = true
                if (wEnd > wStart) {
                    words += LyricWord(
                        timeMs = startMs,
                        endMs = nextMs?.takeIf { it >= startMs },
                        start = wStart,
                        end = wEnd,
                    )
                }
            }
        }
        val cleanText = text.toString().trim()
        val leadTrim = text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        if (invalid || cleanText.isEmpty()) return cleanText to emptyList()
        val shifted = if (leadTrim == 0) words else words.map { it.copy(start = it.start - leadTrim, end = it.end - leadTrim) }
        return cleanText to validateWords(shifted, cleanText.length, lineTimeMs)
    }

    fun parse(lrc: String): List<LyricLine> {
        val timed = mutableListOf<LyricLine>()
        for (raw in lrc.lineSequence()) {
            val matches = stamp.findAll(raw).toList()
            if (matches.isEmpty()) continue
            val times = matches.mapNotNull(::toMs)
            if (times.isEmpty()) continue
            val body = raw.replace(stamp, "")
            if (body.isBlank()) continue
            // Only attach inline word timestamps to single-timestamp lines; repeated [t1][t2]
            // lines share one text and cannot reuse a single absolute word clock.
            if (times.size == 1 && wordStamp.containsMatchIn(body)) {
                val (clean, words) = parseEnhancedLine(body, times.first())
                if (clean.isNotEmpty()) timed += LyricLine(times.first(), clean, words)
            } else {
                val clean = body.replace(wordStamp, "").trim()
                if (clean.isEmpty()) continue
                for (time in times) timed += LyricLine(time, clean)
            }
        }
        return timed.sortedBy { it.timeMs }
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

    suspend fun cachedFor(track: Track): Lyrics? {
        val key = downloadKey(track)
        return lock.withLock { cache[key]?.lyrics } ?: diskCache?.get(key)
    }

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
            val rawText = (obj["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val time = (obj["time"] as? JsonPrimitive)?.longOrNull
            val syllabus = obj["syllabus"] as? JsonArray
            val (lineText, words) = if (syllabus != null && syllabus.isNotEmpty() && time != null && time >= 0L) {
                parseSyllabus(syllabus, rawText, time, durationMs)
            } else {
                rawText to emptyList()
            }
            if (lineText.isEmpty()) return@mapNotNull null
            LyricLine(time, lineText, words)
        }
        if (lines.isEmpty()) return null
        val plain = lines.joinToString("\n") { it.text }
        val synced = lines.all { it.timeMs != null && it.timeMs >= 0L &&
            (durationMs <= 0L || it.timeMs <= durationMs + 5000) } && lines.map { it.timeMs }.distinct().size > 1
        val ordered = if (synced) lines.sortedBy { it.timeMs } else lines.map { it.copy(timeMs = null, words = emptyList()) }
        return Lyrics(ordered, synced = synced, plain = plain)
    }

    private fun parseSyllabus(
        syllabus: JsonArray,
        fallbackText: String,
        lineTimeMs: Long,
        trackDurationMs: Long,
    ): Pair<String, List<LyricWord>> {
        val sb = StringBuilder()
        val words = ArrayList<LyricWord>(syllabus.size)
        var invalid = false
        for (el in syllabus) {
            val item = el as? JsonObject
            if (item == null) {
                invalid = true
                continue
            }
            val seg = (item["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val t = (item["time"] as? JsonPrimitive)?.longOrNull
            val dur = (item["duration"] as? JsonPrimitive)?.longOrNull
            val start = sb.length
            sb.append(seg)
            val end = sb.length
            if (t == null || (dur != null && dur < 0L)) {
                invalid = true
            } else if (seg.isNotBlank()) {
                val lead = seg.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val trail = seg.indexOfLast { !it.isWhitespace() }
                words += LyricWord(
                    timeMs = t,
                    endMs = dur?.let { t + it },
                    start = start + lead,
                    end = start + trail + 1,
                )
            }
        }
        val built = sb.toString().trim()
        val leadTrim = sb.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val norm = { s: String -> s.replace(Regex("\\s+"), " ").trim() }
        if (invalid || built.isEmpty() || (fallbackText.isNotEmpty() && norm(built) != norm(fallbackText))) {
            return fallbackText.ifEmpty { built } to emptyList()
        }
        val shifted = if (leadTrim == 0) words else words.map { it.copy(start = it.start - leadTrim, end = it.end - leadTrim) }
        val validated = LrcParser.validateWords(shifted, built.length, lineTimeMs, trackDurationMs)
        return built to validated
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
