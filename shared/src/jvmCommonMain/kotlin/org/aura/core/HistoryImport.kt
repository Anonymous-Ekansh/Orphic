package org.aura.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.TimeZone

enum class HistoryImportFormat(val label: String) {
    SpotifyExtended("Spotify Extended History"),
    YouTubeTakeout("YouTube Music Takeout"),
    LastFm("Last.fm"),
    ListenBrainz("ListenBrainz"),
}

data class HistoryImportResult(
    val format: HistoryImportFormat,
    val records: List<PlayRecord>,
    val skippedRows: Int,
)

/**
 * Local listening-history importer supporting Spotify Extended Streaming History,
 * YouTube Music Takeout, Last.fm (JSON/CSV), and ListenBrainz (JSON/JSONL).
 * Never touches the network or modifies the library directly.
 */
object HistoryImport {
    const val MAX_IMPORT_BYTES = 20 * 1024 * 1024
    const val MAX_IMPORT_RECORDS = 50_000
    private val json = Json { ignoreUnknownKeys = true }
    private val ytTopicSuffix = Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE)
    private val ytWatchedPrefix = Regex("""^Watched\s+""", RegexOption.IGNORE_CASE)
    private val lastFmDate = DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm", java.util.Locale.ENGLISH)

    fun parse(rawText: String, filename: String = ""): Result<HistoryImportResult> {
        if (rawText.length > MAX_IMPORT_BYTES) {
            return Result.failure(IllegalArgumentException("File exceeds 20 MB import limit."))
        }
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("File is empty."))
        }
        return runCatching {
            when {
                trimmed.startsWith("[") -> parseJsonArray(trimmed)
                trimmed.startsWith("{") -> parseJsonLines(trimmed)
                filename.endsWith(".csv", true) || looksLikeCsv(trimmed) -> parseLastFmCsv(trimmed)
                else -> throw IllegalArgumentException("Unrecognized listening history format.")
            }
        }
    }

    private fun looksLikeCsv(text: String): Boolean {
        val header = text.lineSequence().firstOrNull()?.lowercase().orEmpty()
        return header.contains(",") && (header.contains("artist") && (header.contains("track") || header.contains("song")))
    }

    private fun parseJsonArray(text: String): HistoryImportResult {
        val arr = json.parseToJsonElement(text).jsonArray
        val firstObj = arr.firstOrNull { it is JsonObject }?.jsonObject
            ?: throw IllegalArgumentException("No history entries found in JSON.")
        return when {
            "master_metadata_track_name" in firstObj || "ms_played" in firstObj -> parseSpotifyExtended(arr)
            "subtitles" in firstObj && "time" in firstObj -> parseYouTubeTakeout(arr)
            "track_metadata" in firstObj && "listened_at" in firstObj -> parseListenBrainz(arr)
            "artist" in firstObj && ("name" in firstObj || "track" in firstObj) -> parseLastFmJson(arr)
            else -> throw IllegalArgumentException("Unrecognized listening history JSON schema.")
        }
    }

    private fun parseJsonLines(text: String): HistoryImportResult {
        val objects = ArrayList<JsonObject>()
        var malformed = 0
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (objects.size >= MAX_IMPORT_RECORDS + 1000) break
            val parsed = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull()
            if (parsed == null) malformed++ else objects += parsed
        }
        if (objects.isEmpty()) throw IllegalArgumentException("No valid JSONL entries found.")
        val first = objects.first()
        return if ("track_metadata" in first && "listened_at" in first) {
            val result = parseListenBrainz(JsonArray(objects))
            result.copy(skippedRows = result.skippedRows + malformed)
        } else {
            throw IllegalArgumentException("Unrecognized JSONL listening history format.")
        }
    }

    private fun parseSpotifyExtended(arr: JsonArray): HistoryImportResult {
        val out = ArrayList<PlayRecord>()
        var skipped = 0
        for (el in arr) {
            if (out.size >= MAX_IMPORT_RECORDS) break
            val obj = el as? JsonObject
            if (obj == null) { skipped++; continue }
            val title = obj["master_metadata_track_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val artist = obj["master_metadata_album_artist_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val ms = obj["ms_played"]?.jsonPrimitive?.longOrNull ?: 0L
            val ts = parseIsoMs(obj["ts"]?.jsonPrimitive?.contentOrNull)
            val skipFlag = obj["skipped"]?.jsonPrimitive?.booleanOrNull == true
            if (title.isNullOrBlank() || artist.isNullOrBlank() || ts == null || (!skipFlag && ms < 10_000L)) {
                skipped++
                continue
            }
            val album = obj["master_metadata_album_album_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val uriId = obj["spotify_track_uri"]?.jsonPrimitive?.contentOrNull?.substringAfterLast(':').orEmpty()
                .ifBlank { syntheticId("sp", artist, title) }
            val outcome = when {
                skipFlag && ms < 10_000L -> ListenOutcome.InstantSkip
                skipFlag && ms < 30_000L -> ListenOutcome.EarlySkip
                ms >= 90_000L -> ListenOutcome.Substantial
                else -> ListenOutcome.Partial
            }
            out += toRecord("Import", uriId, title, artist, album, ms, ts, outcome)
        }
        return HistoryImportResult(HistoryImportFormat.SpotifyExtended, out, skipped)
    }

    private fun parseYouTubeTakeout(arr: JsonArray): HistoryImportResult {
        val out = ArrayList<PlayRecord>()
        var skipped = 0
        for (el in arr) {
            if (out.size >= MAX_IMPORT_RECORDS) break
            val obj = el as? JsonObject
            if (obj == null) { skipped++; continue }
            val header = obj["header"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val titleUrl = obj["titleUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val artistRaw = obj["subtitles"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artist = ytTopicSuffix.replace(artistRaw.trim(), "")
            val ts = parseIsoMs(obj["time"]?.jsonPrimitive?.contentOrNull)
            val title = ytWatchedPrefix.replace(rawTitle, "").trim()
            val isMusic = header.contains("music", ignoreCase = true) ||
                titleUrl.contains("music.youtube.com", ignoreCase = true) ||
                artistRaw.contains("- Topic", ignoreCase = true)
            if (!isMusic || title.isBlank() || artist.isBlank() || ts == null) {
                skipped++
                continue
            }
            val videoId = runCatching { java.net.URI(titleUrl) }.getOrNull()
                ?.takeIf { it.host?.lowercase() in setOf("youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com") }
                ?.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.substringAfter('=')
                ?.takeIf { it.length == 11 && it.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' || ch == '_' } }
            out += toRecord(if (videoId == null) "Import" else "YouTube", videoId ?: syntheticId("yt", artist, title),
                title, artist, null, 60_000L, ts, ListenOutcome.Legacy)
        }
        return HistoryImportResult(HistoryImportFormat.YouTubeTakeout, out, skipped)
    }

    private fun parseListenBrainz(arr: JsonArray): HistoryImportResult {
        val out = ArrayList<PlayRecord>()
        var skipped = 0
        for (el in arr) {
            if (out.size >= MAX_IMPORT_RECORDS) break
            val obj = el as? JsonObject
            if (obj == null) { skipped++; continue }
            val sec = obj["listened_at"]?.jsonPrimitive?.longOrNull
            val meta = obj["track_metadata"]?.jsonObject
            val title = meta?.get("track_name")?.jsonPrimitive?.contentOrNull?.trim()
            val artist = meta?.get("artist_name")?.jsonPrimitive?.contentOrNull?.trim()
            if (sec == null || sec <= 0L || title.isNullOrBlank() || artist.isNullOrBlank()) {
                skipped++
                continue
            }
            val album = meta["release_name"]?.jsonPrimitive?.contentOrNull?.trim()
            val recId = meta["additional_info"]?.jsonObject?.get("recording_mbid")?.jsonPrimitive?.contentOrNull
                ?.takeIf(String::isNotBlank) ?: syntheticId("lb", artist, title)
            out += toRecord("Import", recId, title, artist, album, 60_000L, sec * 1000L, ListenOutcome.Legacy)
        }
        return HistoryImportResult(HistoryImportFormat.ListenBrainz, out, skipped)
    }

    private fun parseLastFmJson(arr: JsonArray): HistoryImportResult {
        val out = ArrayList<PlayRecord>()
        var skipped = 0
        for (el in arr) {
            if (out.size >= MAX_IMPORT_RECORDS) break
            val obj = el as? JsonObject
            if (obj == null) { skipped++; continue }
            val title = (obj["name"] ?: obj["track"])?.jsonPrimitive?.contentOrNull?.trim()
            val artist = obj["artist"]?.let {
                if (it is JsonObject) (it["#text"] ?: it["name"])?.jsonPrimitive?.contentOrNull
                else it.jsonPrimitive.contentOrNull
            }?.trim()
            val album = obj["album"]?.let {
                if (it is JsonObject) (it["#text"] ?: it["name"])?.jsonPrimitive?.contentOrNull
                else it.jsonPrimitive.contentOrNull
            }?.trim()?.takeIf(String::isNotBlank)
            val ts = obj["uts"]?.jsonPrimitive?.longOrNull?.times(1000L)
                ?: obj["date"]?.let {
                    if (it is JsonObject) it["uts"]?.jsonPrimitive?.longOrNull?.times(1000L)
                        ?: parseLastFmDate(it["#text"]?.jsonPrimitive?.contentOrNull)
                    else parseLastFmDate(it.jsonPrimitive.contentOrNull)
                }
            if (title.isNullOrBlank() || artist.isNullOrBlank() || ts == null) {
                skipped++
                continue
            }
            out += toRecord("Import", syntheticId("lf", artist, title), title, artist, album, 60_000L, ts, ListenOutcome.Legacy)
        }
        return HistoryImportResult(HistoryImportFormat.LastFm, out, skipped)
    }

    private fun parseLastFmCsv(text: String): HistoryImportResult {
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 2) throw IllegalArgumentException("CSV file has no data rows.")
        val header = splitCsvLine(lines.first()).map { it.trim().lowercase() }
        val artistIdx = header.indexOfFirst { it == "artist" || it == "artist_name" }
        val titleIdx = header.indexOfFirst { it == "track" || it == "name" || it == "title" || it == "track_name" }
        val albumIdx = header.indexOfFirst { it == "album" || it == "release" }
        val utsIdx = header.indexOfFirst { it == "uts" || it == "timestamp" }
        val dateIdx = header.indexOfFirst { it == "date" }
        if (artistIdx < 0 || titleIdx < 0 || (utsIdx < 0 && dateIdx < 0)) {
            throw IllegalArgumentException("CSV header missing required artist, track, or date column.")
        }
        val out = ArrayList<PlayRecord>()
        var skipped = 0
        for (line in lines.drop(1)) {
            if (out.size >= MAX_IMPORT_RECORDS) break
            val cols = splitCsvLine(line)
            val artist = cols.getOrNull(artistIdx)?.trim().orEmpty()
            val title = cols.getOrNull(titleIdx)?.trim().orEmpty()
            val album = cols.getOrNull(albumIdx)?.trim()?.takeIf(String::isNotBlank)
            val ts = cols.getOrNull(utsIdx)?.trim()?.toLongOrNull()?.let { if (it > 10_000_000_000L) it else it * 1000L }
                ?: parseLastFmDate(cols.getOrNull(dateIdx)?.trim())
            if (artist.isBlank() || title.isBlank() || ts == null) {
                skipped++
                continue
            }
            out += toRecord("Import", syntheticId("lf", artist, title), title, artist, album, 60_000L, ts, ListenOutcome.Legacy)
        }
        return HistoryImportResult(HistoryImportFormat.LastFm, out, skipped)
    }

    private fun toRecord(
        provider: String,
        id: String,
        title: String,
        artist: String,
        album: String?,
        playTimeMs: Long,
        tsMs: Long,
        outcome: ListenOutcome,
    ): PlayRecord {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = tsMs }
        return PlayRecord(
            track = Track(
                id = id,
                provider = provider,
                title = title,
                artist = Artist(artist),
                album = album?.let { Album(it) },
                durationMs = 0L, // Time listened is not the length of the recording.
                availability = if (provider == "Import") Availability.MetadataOnly else Availability.Stream,
            ),
            playedAtMs = tsMs,
            playTimeMs = playTimeMs,
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            dayOfWeek = cal.get(Calendar.DAY_OF_WEEK),
            outcome = outcome,
        )
    }

    private fun parseIsoMs(raw: String?): Long? =
        raw?.trim()?.takeIf(String::isNotEmpty)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun parseLastFmDate(raw: String?): Long? = raw?.trim()?.takeIf(String::isNotEmpty)?.let {
        runCatching { LocalDateTime.parse(it, lastFmDate).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
            ?: parseIsoMs(it)
    }

    private fun syntheticId(prefix: String, artist: String, title: String): String {
        var h = -3750763034362895579L
        for (ch in "${artist.lowercase()}\u0000${title.lowercase()}") h = (h xor ch.code.toLong()) * 1099511628211L
        return "$prefix-${h.toULong().toString(36)}"
    }

    private fun splitCsvLine(line: String): List<String> {
        val cols = ArrayList<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && inQuotes && line.getOrNull(i + 1) == '"' -> { cur.append('"'); i++ }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> { cols += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        cols += cur.toString()
        return cols
    }
}
