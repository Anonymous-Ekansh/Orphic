package org.aura.core

import org.aura.db.AuraDatabase

/**
 * Classifies how a listener engaged with a single play attempt.
 * Legacy rows created before aura.db v4 default to [Legacy] so existing recaps are preserved.
 */
enum class ListenOutcome(val dbValue: String) {
    Legacy("legacy"),
    InstantSkip("instant_skip"),
    EarlySkip("early_skip"),
    Partial("partial"),
    Substantial("substantial"),
    Complete("complete");

    val isSkip: Boolean get() = this == InstantSkip || this == EarlySkip
    val isPositive: Boolean get() = this == Legacy || this == Partial || this == Substantial || this == Complete

    companion object {
        fun fromDb(raw: String?): ListenOutcome =
            entries.firstOrNull { it.dbValue == raw } ?: Legacy
    }
}

data class RankedTrack(
    val track: Track,
    val plays: Long,
    val totalMs: Long,
)

data class DurableTrack(val track: Track, val days: Int, val lastPlayMs: Long)

data class RankedArtist(
    val name: String,
    val plays: Long,
    val totalMs: Long,
    val artwork: String? = null,
)

data class ListeningStats(
    val totalPlays: Long = 0L,
    val totalMs: Long = 0L,
    val topTracks: List<RankedTrack> = emptyList(),
    val topArtists: List<RankedArtist> = emptyList(),
    val forgotten: List<Track> = emptyList(),
) {
    val totalMinutes: Long get() = totalMs / 60_000L

    fun recapShareText(windowLabel: String): String = buildString {
        appendLine("My Orphic recap · $windowLabel")
        appendLine("$totalPlays plays · $totalMinutes min listened")
        topArtists.firstOrNull()?.let { appendLine("Top artist: ${it.name}") }
        topTracks.take(3).forEachIndexed { i, entry ->
            appendLine("${i + 1}. ${entry.track.title} — ${entry.track.artist.name}")
        }
    }.trim()
}

data class PlayRecord(
    val track: Track,
    val playedAtMs: Long,
    val playTimeMs: Long,
    val hourOfDay: Int = -1,
    val dayOfWeek: Int = -1,
    val sessionId: Long = 0L,
    val outcome: ListenOutcome = ListenOutcome.Legacy,
    val isReplay: Boolean = false,
)

/** SQLDelight-backed play-event store powering Forgotten Favourites, stats, recaps, and taste seeds. */
// Only old history importers synthesized these identifiers. Keep playback eligibility
// for saved Spotify catalogue entries independent of a history file's naming convention.
private fun historyProvider(provider: String, id: String): String = when {
    provider == "Spotify" && id.startsWith("sp-") -> "Import"
    provider == "YouTube" && id.startsWith("yt-") && id.length != 11 -> "Import"
    else -> provider
}

private fun historyAvailability(provider: String, id: String): Availability = when (historyProvider(provider, id)) {
    "Device" -> Availability.Local
    "Import" -> Availability.MetadataOnly
    else -> Availability.Stream
}

class HistoryStore(private val db: AuraDatabase) {
    internal fun uses(database: AuraDatabase) = database === db
    private val queries get() = db.historyQueries

    fun recordPlay(
        track: Track,
        playedAtMs: Long,
        playTimeMs: Long,
        hourOfDay: Int = -1,
        dayOfWeek: Int = -1,
        sessionId: Long = 0L,
        outcome: ListenOutcome = ListenOutcome.Legacy,
        isReplay: Boolean = false,
    ) {
        if (playTimeMs < MIN_RECORDED_PLAY_MS) return
        queries.recordPlay(
            provider = track.provider,
            track_id = track.id,
            title = track.title,
            artist = track.artist.name,
            album = track.album?.title,
            duration_ms = track.durationMs,
            artwork = track.artwork,
            played_at_ms = playedAtMs,
            play_time_ms = playTimeMs,
            hour_of_day = hourOfDay.toLong(),
            day_of_week = dayOfWeek.toLong(),
            session_id = sessionId,
            outcome = outcome.dbValue,
            is_replay = if (isReplay) 1L else 0L,
        )
    }

    /** Records any classified engagement event, including short instant skips (< 10s). */
    fun recordEvent(record: PlayRecord) {
        if (record.outcome != ListenOutcome.InstantSkip && record.playTimeMs < MIN_RECORDED_PLAY_MS) return
        queries.recordPlay(
            provider = record.track.provider,
            track_id = record.track.id,
            title = record.track.title,
            artist = record.track.artist.name,
            album = record.track.album?.title,
            duration_ms = record.track.durationMs,
            artwork = record.track.artwork,
            played_at_ms = record.playedAtMs,
            play_time_ms = record.playTimeMs.coerceAtLeast(0L),
            hour_of_day = record.hourOfDay.toLong(),
            day_of_week = record.dayOfWeek.toLong(),
            session_id = record.sessionId,
            outcome = record.outcome.dbValue,
            is_replay = if (record.isReplay) 1L else 0L,
        )
    }

    /** Extends the recorded duration of an existing play row without double-counting plays. */
    fun updatePlayTime(track: Track, playedAtMs: Long, playTimeMs: Long) {
        if (playTimeMs < MIN_RECORDED_PLAY_MS) return
        queries.updatePlayTime(
            playTimeMs = playTimeMs,
            provider = track.provider,
            trackId = track.id,
            playedAtMs = playedAtMs,
        )
    }

    /** Promotes play time, resolved track duration, outcome, and replay flag of an existing row without double-counting plays. */
    fun updatePlayOutcome(
        track: Track,
        playedAtMs: Long,
        playTimeMs: Long,
        outcome: ListenOutcome,
        isReplay: Boolean,
    ) {
        if (outcome != ListenOutcome.InstantSkip && playTimeMs < MIN_RECORDED_PLAY_MS) return
        queries.updatePlayOutcome(
            playTimeMs = playTimeMs.coerceAtLeast(0L),
            durationMs = track.durationMs.coerceAtLeast(0L),
            outcome = outcome.dbValue,
            isReplay = if (isReplay) 1L else 0L,
            provider = track.provider,
            trackId = track.id,
            playedAtMs = playedAtMs,
        )
    }

    private fun toPlayRecord(
        provider: String,
        trackId: String,
        title: String,
        artist: String,
        album: String?,
        durationMs: Long,
        artwork: String?,
        playedAtMs: Long,
        playTimeMs: Long,
        hourOfDay: Long,
        dayOfWeek: Long,
        sessionId: Long,
        outcome: String,
        isReplay: Long,
    ): PlayRecord = PlayRecord(
        track = Track(
            id = trackId,
            provider = historyProvider(provider, trackId),
            title = title,
            artist = Artist(artist),
            album = album?.let { Album(it, artwork) },
            durationMs = durationMs,
            artwork = artwork,
            availability = historyAvailability(provider, trackId),
        ),
        playedAtMs = playedAtMs,
        playTimeMs = playTimeMs,
        hourOfDay = hourOfDay.toInt(),
        dayOfWeek = dayOfWeek.toInt(),
        sessionId = sessionId,
        outcome = ListenOutcome.fromDb(outcome),
        isReplay = isReplay != 0L,
    )

    fun recentEvents(limit: Long = 400L): List<PlayRecord> =
        queries.recentEvents(limit).executeAsList().map { row ->
            toPlayRecord(
                provider = row.provider,
                trackId = row.track_id,
                title = row.title,
                artist = row.artist,
                album = row.album,
                durationMs = row.duration_ms,
                artwork = row.artwork,
                playedAtMs = row.played_at_ms,
                playTimeMs = row.play_time_ms,
                hourOfDay = row.hour_of_day,
                dayOfWeek = row.day_of_week,
                sessionId = row.session_id,
                outcome = row.outcome,
                isReplay = row.is_replay,
            )
        }

    /** Returns up to [limit] recent non-skip play events so heavy skipping cannot evict real listening history. */
    fun recentPositiveEvents(limit: Long = 400L): List<PlayRecord> =
        queries.recentPositiveEvents(limit).executeAsList().map { row ->
            toPlayRecord(
                provider = row.provider,
                trackId = row.track_id,
                title = row.title,
                artist = row.artist,
                album = row.album,
                durationMs = row.duration_ms,
                artwork = row.artwork,
                playedAtMs = row.played_at_ms,
                playTimeMs = row.play_time_ms,
                hourOfDay = row.hour_of_day,
                dayOfWeek = row.day_of_week,
                sessionId = row.session_id,
                outcome = row.outcome,
                isReplay = row.is_replay,
            )
        }

    /** Returns up to [limit] skip events recorded at or after [sinceMs]. */
    fun recentSkipsSince(sinceMs: Long, limit: Long = 400L): List<PlayRecord> =
        queries.recentSkipsSince(sinceMs, limit).executeAsList().map { row ->
            toPlayRecord(
                provider = row.provider,
                trackId = row.track_id,
                title = row.title,
                artist = row.artist,
                album = row.album,
                durationMs = row.duration_ms,
                artwork = row.artwork,
                playedAtMs = row.played_at_ms,
                playTimeMs = row.play_time_ms,
                hourOfDay = row.hour_of_day,
                dayOfWeek = row.day_of_week,
                sessionId = row.session_id,
                outcome = row.outcome,
                isReplay = row.is_replay,
            )
        }

    fun durableTracks(nowMs: Long): List<DurableTrack> =
        queries.durableTracks(nowMs - 365L * TasteEngine.DAY_MS, nowMs).executeAsList().map { row ->
            DurableTrack(
                Track(row.track_id, historyProvider(row.provider, row.track_id), row.title, Artist(row.artist),
                    album = row.album?.let { Album(it, row.artwork) }, durationMs = row.duration_ms,
                    artwork = row.artwork,
                    availability = historyAvailability(row.provider, row.track_id)),
                row.active_days.toInt(), row.last_play ?: 0L,
            )
        }

    /** Loads non-skip listening history separately from recent skips so skips never crowd out older real plays. */
    fun recentHistoryForRanking(
        skipSinceMs: Long,
        positiveLimit: Long = 400L,
        skipLimit: Long = 400L,
    ): List<PlayRecord> = recentPositiveEvents(positiveLimit) + recentSkipsSince(skipSinceMs, skipLimit)

    fun stats(sinceMs: Long, nowMs: Long, trackLimit: Long = 10L, artistLimit: Long = 8L): ListeningStats {
        val totals = queries.totalsSince(sinceMs).executeAsOne()
        val tracks = queries.topTracksSince(sinceMs, trackLimit).executeAsList().map { row ->
            RankedTrack(
                track = Track(
                    id = row.track_id,
                    provider = historyProvider(row.provider, row.track_id),
                    title = row.title,
                    artist = Artist(row.artist),
                    album = row.album?.let { Album(it, row.artwork) },
                    durationMs = row.duration_ms,
                    artwork = row.artwork,
                    availability = historyAvailability(row.provider, row.track_id),
                ),
                plays = row.plays,
                totalMs = row.total_ms,
            )
        }
        val artists = queries.topArtistsSince(sinceMs, artistLimit).executeAsList().map { row ->
            RankedArtist(name = row.artist, plays = row.plays, totalMs = row.total_ms, artwork = row.artwork)
        }
        val forgotten = forgottenFavorites(nowMs)
        return ListeningStats(
            totalPlays = totals.play_count,
            totalMs = totals.total_ms,
            topTracks = tracks,
            topArtists = artists,
            forgotten = forgotten,
        )
    }

    fun forgottenFavorites(nowMs: Long, limit: Long = 12L): List<Track> {
        val cutoff = nowMs - THIRTY_DAYS_MS
        return queries.forgottenTracks(
            cutoffMs = cutoff,
            minOldMs = MIN_FORGOTTEN_OLD_MS,
            limit = limit,
        ).executeAsList().map { row ->
            Track(
                id = row.track_id,
                provider = historyProvider(row.provider, row.track_id),
                title = row.title,
                artist = Artist(row.artist),
                album = row.album?.let { Album(it, row.artwork) },
                durationMs = row.duration_ms,
                artwork = row.artwork,
                availability = historyAvailability(row.provider, row.track_id),
            )
        }
    }

    /**
     * Atomically imports historical records, skipping duplicates matching (provider, track_id, played_at_ms).
     * Returns only the newly inserted records so downstream stores stay in sync without double-counting.
     */
    fun importRecords(records: List<PlayRecord>, onInserted: (List<PlayRecord>) -> Unit = {}): List<PlayRecord> {
        if (records.isEmpty()) return emptyList()
        val eligible = records.filter { it.outcome == ListenOutcome.InstantSkip || it.playTimeMs >= MIN_RECORDED_PLAY_MS }
        if (eligible.isEmpty()) return emptyList()
        val minTs = eligible.minOf { it.playedAtMs }
        val maxTs = eligible.maxOf { it.playedAtMs }
        val inserted = ArrayList<PlayRecord>(eligible.size)
        db.transaction {
            val seen = queries.eventKeysInRange(minTs, maxTs).executeAsList()
                .mapTo(HashSet()) { Triple(it.provider, it.track_id, it.played_at_ms) }
            for (record in eligible) {
                val key = Triple(record.track.provider, record.track.id, record.playedAtMs)
                if (!seen.add(key)) continue
                // Older imports used the source provider even when no playable recording was known.
                if (record.track.provider == "Import") {
                    val legacy = if (record.track.id.startsWith("yt-")) "YouTube" else "Spotify"
                    if (Triple(legacy, record.track.id, record.playedAtMs) in seen) continue
                }
                queries.recordPlay(
                    provider = record.track.provider,
                    track_id = record.track.id,
                    title = record.track.title,
                    artist = record.track.artist.name,
                    album = record.track.album?.title,
                    duration_ms = record.track.durationMs,
                    artwork = record.track.artwork,
                    played_at_ms = record.playedAtMs,
                    play_time_ms = record.playTimeMs.coerceAtLeast(0L),
                    hour_of_day = record.hourOfDay.toLong(),
                    day_of_week = record.dayOfWeek.toLong(),
                    session_id = record.sessionId,
                    outcome = record.outcome.dbValue,
                    is_replay = if (record.isReplay) 1L else 0L,
                )
                inserted += record
            }
            onInserted(inserted)
        }
        return inserted
    }

    fun clear() {
        queries.clearPlayEvents()
    }

    companion object {
        const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
        const val MIN_RECORDED_PLAY_MS = 10_000L
        const val MIN_FORGOTTEN_OLD_MS = 60_000L
    }
}
