package org.aura.core

import org.aura.db.AuraDatabase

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
)

/** SQLDelight-backed play-event store powering Forgotten Favourites, stats, recaps, and taste seeds. */
class HistoryStore(private val db: AuraDatabase) {
    private val queries get() = db.historyQueries

    fun recordPlay(track: Track, playedAtMs: Long, playTimeMs: Long, hourOfDay: Int = -1) {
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

    fun recentEvents(limit: Long = 200L): List<PlayRecord> =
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
