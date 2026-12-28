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
class HistoryStore(private val db: AuraDatabase) {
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

    /** Promotes duration, outcome, and replay flag of an existing row without double-counting plays. */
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
            outcome = outcome.dbValue,
            isReplay = if (isReplay) 1L else 0L,
            provider = track.provider,
            trackId = track.id,
            playedAtMs = playedAtMs,
        )
    }

    fun recentEvents(limit: Long = 400L): List<PlayRecord> =
        queries.recentEvents(limit).executeAsList().map { row ->
            PlayRecord(
                track = Track(
                    id = row.track_id,
                    provider = row.provider,
                    title = row.title,
                    artist = Artist(row.artist),
                    album = row.album?.let { Album(it, row.artwork) },
                    durationMs = row.duration_ms,
                    artwork = row.artwork,
                    availability = if (row.provider == "Device") Availability.Local else Availability.Stream,
                ),
                playedAtMs = row.played_at_ms,
                playTimeMs = row.play_time_ms,
                hourOfDay = row.hour_of_day.toInt(),
                dayOfWeek = row.day_of_week.toInt(),
                sessionId = row.session_id,
                outcome = ListenOutcome.fromDb(row.outcome),
                isReplay = row.is_replay != 0L,
            )
        }

    fun stats(sinceMs: Long, nowMs: Long, trackLimit: Long = 10L, artistLimit: Long = 8L): ListeningStats {
        val totals = queries.totalsSince(sinceMs).executeAsOne()
        val tracks = queries.topTracksSince(sinceMs, trackLimit).executeAsList().map { row ->
            RankedTrack(
                track = Track(
                    id = row.track_id,
                    provider = row.provider,
                    title = row.title,
                    artist = Artist(row.artist),
                    album = row.album?.let { Album(it, row.artwork) },
                    durationMs = row.duration_ms,
                    artwork = row.artwork,
                    availability = if (row.provider == "Device") Availability.Local else Availability.Stream,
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
                provider = row.provider,
                title = row.title,
                artist = Artist(row.artist),
                album = row.album?.let { Album(it, row.artwork) },
                durationMs = row.duration_ms,
                artwork = row.artwork,
                availability = if (row.provider == "Device") Availability.Local else Availability.Stream,
            )
        }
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
