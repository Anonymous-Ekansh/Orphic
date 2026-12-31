package org.aura.core

import org.aura.db.AuraDatabase

/** Distinguishes alternate uploads of the same recording from genuine alternate versions. */
object DiscoveryVariant {
    private val uploadNoise = Regex(
        """(?i)\s*(?:[-–—|]|\(|\[)\s*(?:official\s+)?(?:official|audio|music video|video|lyrics?|lyric video|visuali[sz]er|remastered(?:\s+\d{4})?|hd|4k|hq)\s*[)\]]?\s*$"""
    )
    private val punctuation = Regex("""[^\p{L}\p{M}\p{N}]+""")
    private val remixRx = Regex("""\b(remix|rework|vip|mashup|bootleg|flip)\b""", RegexOption.IGNORE_CASE)
    private val liveRx = Regex("""\b(live|concert|session|tiny desk|mtv unplugged)\b""", RegexOption.IGNORE_CASE)
    private val acousticRx = Regex("""\b(acoustic|unplugged|stripped)\b""", RegexOption.IGNORE_CASE)
    private val instrumentalRx = Regex("""\b(instrumental|karaoke|backing track)\b""", RegexOption.IGNORE_CASE)
    private val demoRx = Regex("""\b(demo|rough mix|alternate take)\b""", RegexOption.IGNORE_CASE)
    private val extendedRx = Regex("""\b(extended|club mix|radio edit)\b""", RegexOption.IGNORE_CASE)
    private val versionParenRx = Regex(
        """(?i)\s*[\[(]\s*[^)\]]*\b(remix|rework|live|concert|acoustic|unplugged|stripped|instrumental|demo|extended|radio edit|club mix|vip)\b[^)\]]*[\])]"""
    )

    fun classify(title: String): String = when {
        remixRx.containsMatchIn(title) -> "remix"
        acousticRx.containsMatchIn(title) -> "acoustic"
        liveRx.containsMatchIn(title) -> "live"
        instrumentalRx.containsMatchIn(title) -> "instrumental"
        demoRx.containsMatchIn(title) -> "demo"
        extendedRx.containsMatchIn(title) -> "extended"
        else -> "original"
    }

    /** Key that collapses alternate uploads (Official Video/Lyrics/Audio) but keeps genuine versions separate. */
    fun recordingKey(track: Track): String {
        val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
            .ifEmpty { RecommendationEngine.normalizeArtistKey(track.artist.name) }
        val clean = uploadNoise.replace(track.title.trim(), "").lowercase()
            .replace(punctuation, " ").trim()
        val variant = classify(track.title)
        return if (artist.isBlank() || clean.isBlank()) RecommendationEngine.trackKey(track)
        else "$artist\u0000$clean\u0000$variant"
    }

    /** Base song key ignoring both upload noise and genuine version qualifiers. */
    fun baseKey(track: Track): String {
        val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
            .ifEmpty { RecommendationEngine.normalizeArtistKey(track.artist.name) }
        val stripped = versionParenRx.replace(uploadNoise.replace(track.title.trim(), ""), "")
            .lowercase().replace(punctuation, " ").trim()
        return if (artist.isBlank() || stripped.isBlank()) recordingKey(track)
        else "$artist\u0000$stripped"
    }
}

data class DiscoveryMemoryEntry(
    val recordingKey: String,
    val baseKey: String,
    val variantKind: String,
    val lastTitle: String,
    val lastArtist: String,
    val plays: Long,
    val skips: Long,
    val impressions: Long,
    val saved: Boolean,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val lastPlayedMs: Long,
    val lastSkippedMs: Long,
    val providerIds: Set<String>,
) {
    val isHeard: Boolean get() = plays > 0L || skips > 0L || saved
    val isIgnored: Boolean get() = impressions > 0L && plays == 0L && !saved
    val isSavedUnplayed: Boolean get() = saved && plays == 0L
}

/** Persistent lifetime discovery memory backed by SQLDelight (`aura.db`). */
class DiscoveryMemoryStore(private val db: AuraDatabase) {
    private val q get() = db.discoveryMemoryQueries

    fun recordPlay(track: Track, nowMs: Long, outcome: ListenOutcome) {
        upsertPlay(track, nowMs, outcome)
    }

    /** Writes a batch of plays inside a single SQLite transaction. */
    fun recordPlays(records: List<PlayRecord>) {
        if (records.isEmpty()) return
        db.transaction {
            for (record in records) upsertPlay(record.track, record.playedAtMs, record.outcome)
        }
    }

    /** Reconcile old partial imports and pre-memory history once. Commit the marker with the data. */
    fun backfillIfEmpty(history: HistoryStore, listening: Listening, nowMs: Long) {
        require(history.uses(db))
        if (listening.pauseHistory || q.hasCheckpoint().executeAsOne() != 0L) return
        db.transaction {
            if (q.hasCheckpoint().executeAsOne() != 0L) return@transaction
            val totals = mutableMapOf<String, LongArray>()
            var cursor = 0L
            while (true) {
                val page = q.historyPage(cursor).executeAsList()
                if (page.isEmpty()) break
                for (row in page) {
                    val track = Track(row.track_id, row.provider, row.title, Artist(row.artist))
                    val key = DiscoveryVariant.recordingKey(track)
                    val outcome = ListenOutcome.fromDb(row.outcome)
                    val count = totals.getOrPut(key) { LongArray(2) }
                    count[if (outcome.isSkip) 1 else 0]++
                    upsertPlay(track, row.played_at_ms, outcome, reconcile = true)
                }
                cursor = page.last().id
            }
            for ((key, counts) in totals) q.preserveTotals(counts[0], counts[1], key)
            for (track in listening.favourites + listening.playlists.flatMap { it.tracks }) upsertSaved(track, nowMs)
            q.markReconciled()
        }
    }

    private fun upsertPlay(track: Track, nowMs: Long, outcome: ListenOutcome, reconcile: Boolean = false) {
        val key = DiscoveryVariant.recordingKey(track)
        val prev = q.findByKey(key).executeAsOneOrNull()
        val ids = mergeIds(prev?.provider_ids, track)
        val skipped = outcome.isSkip
        val samePlay = reconcile || prev != null && (prev.last_played_ms == nowMs || prev.last_skipped_ms == nowMs)
        q.upsert(
            recording_key = key,
            base_key = DiscoveryVariant.baseKey(track),
            variant_kind = DiscoveryVariant.classify(track.title),
            last_title = track.title,
            last_artist = track.artist.name,
            plays = (prev?.plays ?: 0L) + if (!skipped && !samePlay) 1L else 0L,
            skips = (prev?.skips ?: 0L) + if (skipped && !samePlay) 1L else 0L,
            impressions = prev?.impressions ?: 0L,
            saved = prev?.saved ?: 0L,
            first_seen_ms = minOf(prev?.first_seen_ms ?: nowMs, nowMs),
            last_seen_ms = maxOf(prev?.last_seen_ms ?: nowMs, nowMs),
            last_played_ms = if (skipped) (prev?.last_played_ms ?: 0L) else maxOf(prev?.last_played_ms ?: 0L, nowMs),
            last_skipped_ms = if (skipped) maxOf(prev?.last_skipped_ms ?: 0L, nowMs) else (prev?.last_skipped_ms ?: 0L),
            provider_ids = ids,
        )
    }

    fun recordImpressions(tracks: List<Track>, nowMs: Long) {
        if (tracks.isEmpty()) return
        db.transaction {
            for (track in tracks) {
                val key = DiscoveryVariant.recordingKey(track)
                val prev = q.findByKey(key).executeAsOneOrNull()
                q.upsert(
                    recording_key = key,
                    base_key = DiscoveryVariant.baseKey(track),
                    variant_kind = DiscoveryVariant.classify(track.title),
                    last_title = track.title,
                    last_artist = track.artist.name,
                    plays = prev?.plays ?: 0L,
                    skips = prev?.skips ?: 0L,
                    impressions = (prev?.impressions ?: 0L) + 1L,
                    saved = prev?.saved ?: 0L,
                    first_seen_ms = minOf(prev?.first_seen_ms ?: nowMs, nowMs),
                    last_seen_ms = maxOf(prev?.last_seen_ms ?: nowMs, nowMs),
                    last_played_ms = prev?.last_played_ms ?: 0L,
                    last_skipped_ms = prev?.last_skipped_ms ?: 0L,
                    provider_ids = mergeIds(prev?.provider_ids, track),
                )
            }
        }
    }

    fun recordSaved(tracks: List<Track>, nowMs: Long) {
        if (tracks.isEmpty()) return
        db.transaction {
            for (track in tracks) upsertSaved(track, nowMs)
        }
    }

    private fun upsertSaved(track: Track, nowMs: Long) {
        val key = DiscoveryVariant.recordingKey(track)
        val prev = q.findByKey(key).executeAsOneOrNull()
        q.upsert(
            recording_key = key,
            base_key = DiscoveryVariant.baseKey(track),
            variant_kind = DiscoveryVariant.classify(track.title),
            last_title = track.title,
            last_artist = track.artist.name,
            plays = prev?.plays ?: 0L,
            skips = prev?.skips ?: 0L,
            impressions = prev?.impressions ?: 0L,
            saved = 1L,
            first_seen_ms = minOf(prev?.first_seen_ms ?: nowMs, nowMs),
            last_seen_ms = maxOf(prev?.last_seen_ms ?: nowMs, nowMs),
            last_played_ms = prev?.last_played_ms ?: 0L,
            last_skipped_ms = prev?.last_skipped_ms ?: 0L,
            provider_ids = mergeIds(prev?.provider_ids, track),
        )
    }

    fun entry(track: Track): DiscoveryMemoryEntry? =
        q.findByKey(DiscoveryVariant.recordingKey(track)).executeAsOneOrNull()?.toEntry()

    fun lookup(tracks: List<Track>): Map<String, DiscoveryMemoryEntry> = db.transactionWithResult {
        tracks.asSequence().map(DiscoveryVariant::recordingKey).distinct()
            .mapNotNull { q.findByKey(it).executeAsOneOrNull()?.toEntry() }.associateBy { it.recordingKey }
    }

    fun all(): List<DiscoveryMemoryEntry> = q.allEntries().executeAsList().map { it.toEntry() }

    /** Recording keys that are already played, skipped or saved (for Strict Discovery Mode). */
    fun familiarRecordingKeys(): Set<String> = q.familiarKeys().executeAsList().toHashSet()

    fun isFamiliar(track: Track, includeAlternateVersions: Boolean = false): Boolean {
        val exact = q.findByKey(DiscoveryVariant.recordingKey(track)).executeAsOneOrNull()
        if (exact != null && (exact.plays > 0L || exact.skips > 0L || exact.saved != 0L)) return true
        if (!includeAlternateVersions) return false
        return q.findByBase(DiscoveryVariant.baseKey(track)).executeAsList()
            .any { it.plays > 0L || it.skips > 0L || it.saved != 0L }
    }

    fun clear() {
        q.clearAll()
    }

    private fun mergeIds(existing: String?, track: Track): String {
        val set = existing.orEmpty().split(',').filter(String::isNotBlank).toMutableSet()
        set += "${track.provider}:${track.id}"
        return set.toList().takeLast(MAX_PROVIDER_IDS).joinToString(",")
    }

    private fun org.aura.db.Discovery_memory.toEntry() = DiscoveryMemoryEntry(
        recordingKey = recording_key,
        baseKey = base_key,
        variantKind = variant_kind,
        lastTitle = last_title,
        lastArtist = last_artist,
        plays = plays,
        skips = skips,
        impressions = impressions,
        saved = saved != 0L,
        firstSeenMs = first_seen_ms,
        lastSeenMs = last_seen_ms,
        lastPlayedMs = last_played_ms,
        lastSkippedMs = last_skipped_ms,
        providerIds = provider_ids.split(',').filter(String::isNotBlank).toSet(),
    )

    private companion object {
        const val MAX_PROVIDER_IDS = 8
    }
}

/** Surfaces lesser-known album tracks from artists the listener loves without repeating top hits. */
object DeepCuts {
    fun pick(
        lovedArtists: Set<String>,
        topTrackKeys: Set<String>,
        candidates: List<Track>,
        memoryByKey: Map<String, DiscoveryMemoryEntry>,
        listening: Listening,
        limit: Int = 12,
        maxPerArtist: Int = 2,
    ): List<Track> {
        val normalizedLoved = lovedArtists.map { RecommendationEngine.primaryArtistKey(it) }
            .filter(String::isNotEmpty).toSet()
        if (normalizedLoved.isEmpty()) return emptyList()

        val scored = candidates.asSequence()
            .filter { it.hasPlaybackSource() && !listening.isHidden(it) && !it.isCompilationSpam() }
            .filter { RecommendationEngine.primaryArtistKey(it.artist.name) in normalizedLoved }
            .distinctBy(DiscoveryVariant::recordingKey)
            .mapNotNull { track ->
                val recKey = DiscoveryVariant.recordingKey(track)
                val mem = memoryByKey[recKey]
                if (RecommendationEngine.trackKey(track) in topTrackKeys) return@mapNotNull null
                if (mem != null && (mem.plays >= 2L || mem.skips > 0L)) return@mapNotNull null
                val albumBonus = if (!track.album?.title.isNullOrBlank()) 1.5 else 0.0
                val unplayedBonus = if (mem == null || mem.plays == 0L) 2.0 else 0.5
                val variantPenalty = if (DiscoveryVariant.classify(track.title) != "original") -0.6 else 0.0
                val score = albumBonus + unplayedBonus + variantPenalty +
                    if (!track.artwork.isNullOrBlank()) 0.3 else 0.0
                track to score
            }
            .sortedByDescending { it.second }
            .toList()

        val result = ArrayList<Track>(limit)
        val perArtist = HashMap<String, Int>()
        for ((track, _) in scored) {
            if (result.size >= limit) break
            val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
            val count = perArtist[artist] ?: 0
            if (count >= maxPerArtist) continue
            result += track
            perArtist[artist] = count + 1
        }
        return result
    }
}
