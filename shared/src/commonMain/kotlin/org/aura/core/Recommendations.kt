package org.aura.core

import kotlin.math.exp
import kotlin.math.ln

enum class DayPeriod(val label: String) {
    Morning("Morning"),
    Afternoon("Afternoon"),
    Evening("Evening"),
    Night("Late night"),
}

fun dayPeriodForHour(hour: Int): DayPeriod = when (hour) {
    in 5..11 -> DayPeriod.Morning
    in 12..16 -> DayPeriod.Afternoon
    in 17..22 -> DayPeriod.Evening
    else -> DayPeriod.Night
}

/**
 * Four complementary recommendation seed slots selected from local history & favourites.
 * Each slot serves a different discovery role so Home stays varied across the day.
 */
data class TasteSeeds(
    val fresh: List<Track> = emptyList(),
    val weeklyTop: Track? = null,
    val forgotten: Track? = null,
    val periodTop: Track? = null,
    val period: DayPeriod = DayPeriod.Afternoon,
) {
    /** Ordered distinct seed tracks (max 4 roles), deduplicated by provider + id. */
    fun ordered(): List<Track> =
        (fresh + listOfNotNull(weeklyTop, periodTop, forgotten))
            .distinctBy { it.provider to it.id }

    val isEmpty: Boolean get() = ordered().isEmpty()
}

/**
 * Pure, deterministic on-device taste profile derived from local library data, playlists,
 * play stats, replays, and negative skip feedback.
 * Never infers playback rights and never forces any single regional catalogue for new listeners.
 */
data class TasteProfile(
    val artistWeights: Map<String, Double> = emptyMap(),
    val recentTrackKeys: Map<String, Int> = emptyMap(),
    val favouriteTrackKeys: Set<String> = emptySet(),
    val forgottenTrackKeys: Set<String> = emptySet(),
    val forgottenArtists: Set<String> = emptySet(),
    val replayTrackKeys: Set<String> = emptySet(),
    val skipTrackPenalties: Map<String, Double> = emptyMap(),
    val skipArtistPenalties: Map<String, Double> = emptyMap(),
    val searchHints: Set<String> = emptySet(),
) {
    val hasTaste: Boolean get() = artistWeights.isNotEmpty()

    /** Highest affinity across credited artists on a track. */
    fun scoreArtist(rawArtist: String): Double {
        val parts = RecommendationEngine.splitArtistTokens(rawArtist)
        if (parts.isEmpty()) return 0.0
        return parts.maxOfOrNull { artistWeights[it] ?: 0.0 } ?: 0.0
    }

    /** Most severe active skip cooldown across credited artists on a track. */
    fun artistSkipPenalty(rawArtist: String): Double {
        val parts = RecommendationEngine.splitArtistTokens(rawArtist)
        if (parts.isEmpty()) return 0.0
        return parts.maxOfOrNull { skipArtistPenalties[it] ?: 0.0 } ?: 0.0
    }
}

/**
 * On-device recommendation & ranking engine.
 *
 * Principles:
 * 1. Global, multi-genre cold start for new listeners with zero regional/language skew.
 * 2. Adapts organically from explicit favourites, playlists, selected style, and play/skip history.
 * 3. Respects `pauseHistory` strictly (ignores recent plays, stats, skips, and search hints when paused).
 * 4. Filters to `Availability.Stream` and deduplicates by provider/id and normalized title+artist.
 * 5. Promotes artist diversity and penalizes recently played tracks, skips, and low-quality spam tags.
 */
object RecommendationEngine {
    const val SUPPORT_EMAIL = "helloworldiamekansh@gmail.com"
    const val FOUR_HOURS_MS = 4L * 60L * 60L * 1000L
    const val WEEK_MS = 7L * 24L * 60L * 60L * 1000L
    private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    private const val MIN_SUBSTANTIAL_FALLBACK_MS = 60_000L

    /** True when the listener stayed for at least 60% of the song (or 60s if duration is unknown). */
    fun isSubstantialListen(playTimeMs: Long, durationMs: Long): Boolean =
        if (durationMs > 0L) playTimeMs >= (durationMs * 3L) / 5L
        else playTimeMs >= MIN_SUBSTANTIAL_FALLBACK_MS

    /** Refresh personalized picks after 4 hours OR once 3+ new songs finish playing. */
    fun needsTasteRefresh(
        cachedAtMs: Long,
        nowMs: Long,
        completedSinceRefresh: Int,
        ttlMs: Long = FOUR_HOURS_MS,
        minCompleted: Int = 3,
    ): Boolean = cachedAtMs <= 0L || (nowMs - cachedAtMs) >= ttlMs || completedSinceRefresh >= minCompleted

    /** True when the artist string names a real hideable creator rather than a platform label. */
    fun isHideableArtist(rawArtist: String): Boolean = primaryArtistKey(rawArtist).isNotEmpty()

    /**
     * Aggregates play events per individual credited artist so collaborations
     * (e.g. `"Artist A, Artist B"`) credit each artist instead of fragmenting stats.
     * Excludes skip outcomes.
     */
    fun aggregateArtists(records: List<PlayRecord>, sinceMs: Long = 0L): List<RankedArtist> {
        data class Acc(var displayName: String, var plays: Long = 0L, var totalMs: Long = 0L, var artwork: String? = null)
        val buckets = LinkedHashMap<String, Acc>()
        for (record in records) {
            if (record.playedAtMs < sinceMs || record.outcome.isSkip) continue
            for (segment in splitArtistSegments(record.track.artist.name)) {
                val key = normalizeArtistKey(segment)
                if (key.length < 2 || key in JUNK_ARTISTS) continue
                val acc = buckets.getOrPut(key) { Acc(displayName = segment) }
                acc.plays += 1L
                acc.totalMs += record.playTimeMs.coerceAtLeast(0L)
                if (acc.artwork.isNullOrBlank() && !record.track.artwork.isNullOrBlank()) {
                    acc.artwork = record.track.artwork
                }
            }
        }
        return buckets.values
            .map { RankedArtist(name = it.displayName, plays = it.plays, totalMs = it.totalMs, artwork = it.artwork) }
            .sortedWith(compareByDescending<RankedArtist> { it.totalMs }.thenByDescending { it.plays }.thenBy { it.name })
    }

    /**
     * Picks up to 4 distinct seed roles from local play events, favourites, and playlists:
     * - `fresh`: most recent substantial listens (replays ranked first among equals, max 2)
     * - `weeklyTop`: highest play time over the last 7 days
     * - `periodTop`: highest play time in the listener's current day period
     * - `forgotten`: liked or substantially played >30 days ago, untouched recently (rotates every 4h)
     *
     * Retains Spotify and Local seeds alongside YouTube so non-YouTube-heavy listeners still get seeds.
     */
    fun selectTasteSeeds(
        records: List<PlayRecord>,
        listening: Listening,
        nowMs: Long,
        currentHour: Int,
    ): TasteSeeds {
        val period = dayPeriodForHour(currentHour)
        val explicitSeedPool = (listening.favourites + listening.playlists.flatMap { it.tracks })
            .filter { it.availability != Availability.MetadataOnly && !listening.isHidden(it) }
            .distinctBy { it.provider to it.id }

        if (listening.pauseHistory) {
            return TasteSeeds(fresh = explicitSeedPool.take(2), period = period)
        }

        val visible = records.filter {
            it.track.availability != Availability.MetadataOnly &&
                !listening.isHidden(it.track) &&
                !it.outcome.isSkip
        }
        val substantial = visible.filter { isSubstantialListen(it.playTimeMs, it.track.durationMs) }

        val fresh = substantial
            .sortedWith(
                compareByDescending<PlayRecord> { it.playedAtMs }
                    .thenByDescending { it.isReplay }
            )
            .map { it.track }
            .distinctBy { it.provider to it.id }
            .take(2)
        val usedKeys = fresh.mapTo(HashSet()) { trackKey(it) }

        fun topTrackFrom(subset: List<PlayRecord>, exclude: Set<String>): Track? {
            if (subset.isEmpty()) return null
            val totals = HashMap<String, Pair<Track, Long>>()
            val counts = HashMap<String, Int>()
            val replays = HashMap<String, Int>()
            for (record in subset) {
                val key = trackKey(record.track)
                val currentTotal = totals[key]?.second ?: 0L
                val weighted = if (record.isReplay) (record.playTimeMs * 5L) / 4L else record.playTimeMs
                totals[key] = record.track to (currentTotal + weighted)
                counts[key] = (counts[key] ?: 0) + 1
                if (record.isReplay) replays[key] = (replays[key] ?: 0) + 1
            }
            return totals.entries
                .filter { it.key !in exclude }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Pair<Track, Long>>> { it.value.second }
                        .thenByDescending { replays[it.key] ?: 0 }
                        .thenByDescending { counts[it.key] ?: 0 }
                        .thenBy { it.key },
                )
                .firstOrNull()
                ?.value?.first
        }

        val weeklyTop = topTrackFrom(
            subset = substantial.filter { it.playedAtMs >= nowMs - WEEK_MS },
            exclude = usedKeys,
        )
        weeklyTop?.let { usedKeys += trackKey(it) }

        val periodTop = topTrackFrom(
            subset = substantial.filter { it.hourOfDay in 0..23 && dayPeriodForHour(it.hourOfDay) == period },
            exclude = usedKeys,
        )
        periodTop?.let { usedKeys += trackKey(it) }

        val recentKeys = visible
            .filter { it.playedAtMs >= nowMs - THIRTY_DAYS_MS }
            .mapTo(HashSet()) { trackKey(it.track) }
        val oldSubstantial = substantial
            .filter { it.playedAtMs < nowMs - THIRTY_DAYS_MS }
            .map { it.track }
        val forgottenPool = (
            listening.favourites.filter { it.availability != Availability.MetadataOnly && !listening.isHidden(it) } +
                oldSubstantial
            )
            .distinctBy { it.provider to it.id }
            .filter { val k = trackKey(it); k !in recentKeys && k !in usedKeys }
            .sortedBy { trackKey(it) }
        val forgotten = if (forgottenPool.isEmpty()) null else {
            val bucket = nowMs / FOUR_HOURS_MS
            val raw = (bucket * 31L + period.ordinal.toLong()) % forgottenPool.size.toLong()
            val index = ((raw + forgottenPool.size.toLong()) % forgottenPool.size.toLong()).toInt()
            forgottenPool[index]
        }

        // If the listener has no substantial plays yet, fall back to explicit favourites / playlists.
        val resolvedFresh = fresh.ifEmpty { explicitSeedPool.take(2) }
        return TasteSeeds(
            fresh = resolvedFresh,
            weeklyTop = weeklyTop,
            forgotten = forgotten,
            periodTop = periodTop,
            period = period,
        )
    }

    fun radioSeeds(seeds: TasteSeeds, provider: String, nowMs: Long): List<Track> {
        val eligible = seeds.ordered().filter { it.provider == provider && it.hasPlaybackSource() }
        if (eligible.size <= 1) return eligible
        val anchor = eligible.first()
        val others = eligible.distinctBy { primaryArtistKey(it.artist.name) }.drop(1)
        if (others.isEmpty()) return eligible.take(2)
        val index = ((nowMs / FOUR_HOURS_MS) % others.size).toInt().coerceAtLeast(0)
        return listOf(anchor, others[index])
    }

    /** Balanced, region-neutral queries used for brand-new listeners with no history or style. */
    val GLOBAL_DISCOVERY_QUERIES = listOf(
        "global top hits songs",
        "trending pop hip hop indie songs",
    )

    /** Balanced global remix/mashup seeds when no listener taste is established yet. */
    val GLOBAL_REMIX_QUERIES = listOf(
        "official pop remix",
        "best music mashup",
        "official electronic remix",
    )

    private val JUNK_ARTISTS = setOf(
        "youtube", "spotify", "device", "unknown", "various artists", "music", "vevo",
    )

    private val LOW_QUALITY_TAGS = Regex(
        """\b(slowed|reverb|nightcore|8d\s+audio|sped\s+up|ringtone|karaoke|reaction|podcast|full\s+album|1\s+hour|bass\s+boosted)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun buildProfile(
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        forgotten: List<Track> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
        nowMs: Long? = null,
    ): Pair<TasteProfile, List<String>> {
        val weights = LinkedHashMap<String, Double>()
        val displayNames = LinkedHashMap<String, String>()

        fun bump(rawArtist: String, delta: Double) {
            if (delta <= 0.0) return
            for (segment in splitArtistSegments(rawArtist)) {
                val key = normalizeArtistKey(segment)
                if (key.length < 2 || key in JUNK_ARTISTS) continue
                weights[key] = (weights[key] ?: 0.0) + delta
                displayNames.putIfAbsent(key, segment)
            }
        }

        // Explicit favourites carry the strongest intentional signal (capped per artist to stay diverse).
        val favCounts = HashMap<String, Int>()
        val favKeys = HashSet<String>()
        for (track in listening.favourites) {
            favKeys += trackKey(track)
            val primary = primaryArtistKey(track.artist.name)
            val seen = favCounts[primary] ?: 0
            if (seen < 4) {
                bump(track.artist.name, 4.0 / (1.0 + seen * 0.35))
                favCounts[primary] = seen + 1
            }
        }

        // Saved & imported playlists contribute a softer signal (capped per artist so large playlists don't dominate).
        val playlistArtistCounts = HashMap<String, Int>()
        val playlistSeenTracks = HashSet<String>()
        for (playlist in listening.playlists) {
            for (track in playlist.tracks) {
                val tk = trackKey(track)
                if (!playlistSeenTracks.add(tk) || tk in favKeys) continue
                val primary = primaryArtistKey(track.artist.name)
                val seen = playlistArtistCounts[primary] ?: 0
                if (seen < 3) {
                    bump(track.artist.name, 1.2 / (1.0 + seen * 0.4))
                    playlistArtistCounts[primary] = seen + 1
                }
            }
        }

        val recentKeys = HashMap<String, Int>()
        val forgottenTrackKeys = HashSet<String>()
        val forgottenArtists = HashSet<String>()
        val replayKeys = HashSet<String>()
        val skipTrackPenalties = HashMap<String, Double>()
        val skipArtistPenalties = HashMap<String, Double>()
        val searchHints = HashSet<String>()

        if (!listening.pauseHistory) {
            listening.recent.forEachIndexed { index, track ->
                recentKeys.putIfAbsent(trackKey(track), index)
                val decay = 2.5 / (1.0 + index * 0.25)
                bump(track.artist.name, decay)
            }

            // Use multi-artist aggregation from events when provided; otherwise fall back to precomputed topArtists.
            val effectiveTopArtists = if (recentEvents.isNotEmpty()) {
                val aggregated = aggregateArtists(recentEvents)
                if (aggregated.isNotEmpty()) aggregated else topArtists
            } else topArtists

            for (artist in effectiveTopArtists) {
                val playScore = 1.6 * ln(1.0 + artist.plays.toDouble())
                val minutes = (artist.totalMs / 60_000.0).coerceAtMost(300.0)
                val timeScore = 0.6 * ln(1.0 + minutes / 5.0)
                bump(artist.name, playScore + timeScore)
            }
            for (ranked in topTracks) {
                bump(ranked.track.artist.name, 0.7 * ln(1.0 + ranked.plays.toDouble()))
            }
            for (track in forgotten) {
                forgottenTrackKeys += trackKey(track)
                for (token in splitArtistTokens(track.artist.name)) {
                    forgottenArtists += token
                }
            }
            for (query in listening.searchHistory.take(8)) {
                val cleaned = normalizeArtistKey(query)
                if (cleaned.length in 3..32) searchHints += cleaned
            }

            // Process negative skip feedback and replays from chronological events.
            val latestTs = nowMs ?: recentEvents.maxOfOrNull { it.playedAtMs } ?: 0L
            val positiveArtists = HashSet<String>()
            val replayArtistCounts = HashMap<String, Int>()
            for (event in recentEvents) {
                val tk = trackKey(event.track)
                if (event.isReplay && !event.outcome.isSkip) {
                    replayKeys += tk
                    for (segment in splitArtistSegments(event.track.artist.name)) {
                        val key = normalizeArtistKey(segment)
                        if (key.length < 2 || key in JUNK_ARTISTS) continue
                        displayNames.putIfAbsent(key, segment)
                        replayArtistCounts[key] = (replayArtistCounts[key] ?: 0) + 1
                    }
                }
                if (latestTs > 0L && event.playedAtMs < latestTs - WEEK_MS) continue
                when (event.outcome) {
                    ListenOutcome.InstantSkip -> {
                        skipTrackPenalties[tk] = maxOf(skipTrackPenalties[tk] ?: 0.0, 3.5)
                        for (token in splitArtistTokens(event.track.artist.name)) {
                            val next = ((skipArtistPenalties[token] ?: 0.0) + 0.7).coerceAtMost(2.1)
                            skipArtistPenalties[token] = next
                        }
                    }
                    ListenOutcome.EarlySkip -> {
                        skipTrackPenalties[tk] = maxOf(skipTrackPenalties[tk] ?: 0.0, 2.0)
                        for (token in splitArtistTokens(event.track.artist.name)) {
                            val next = ((skipArtistPenalties[token] ?: 0.0) + 0.35).coerceAtMost(1.05)
                            skipArtistPenalties[token] = next
                        }
                    }
                    ListenOutcome.Substantial, ListenOutcome.Complete -> {
                        for (token in splitArtistTokens(event.track.artist.name)) {
                            positiveArtists += token
                        }
                    }
                    else -> Unit
                }
            }
            // Log-scale replay boosts so looping a single song cannot drown out overall taste.
            for ((key, count) in replayArtistCounts) {
                weights[key] = (weights[key] ?: 0.0) + 0.9 * ln(1.0 + count.toDouble())
            }
            // Dampen artist cooldown if the listener also substantially enjoyed that artist recently.
            for (token in positiveArtists) {
                val existing = skipArtistPenalties[token] ?: continue
                val dampened = existing * 0.4
                if (dampened < 0.15) skipArtistPenalties.remove(token) else skipArtistPenalties[token] = dampened
            }
        }

        val orderedTopArtists = weights.entries
            .sortedByDescending { it.value }
            .mapNotNull { displayNames[it.key] }

        val profile = TasteProfile(
            artistWeights = weights,
            recentTrackKeys = recentKeys,
            favouriteTrackKeys = favKeys,
            forgottenTrackKeys = forgottenTrackKeys,
            forgottenArtists = forgottenArtists,
            replayTrackKeys = replayKeys,
            skipTrackPenalties = skipTrackPenalties,
            skipArtistPenalties = skipArtistPenalties,
            searchHints = searchHints,
        )
        return profile to orderedTopArtists
    }

    /**
     * Generates safe, catalogue-grounded search queries for Home personalized picks.
     * Uses only whitelisted `DiscoveryStyles` and artist names already present in local library/history.
     * Returns empty list for brand-new listeners with no taste or style selected.
     */
    fun personalizedSeedQueries(
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
    ): List<String> {
        val style = listening.discoveryQuery()
        val (_, tasteArtists) = buildProfile(listening, topArtists, topTracks, recentEvents = recentEvents)
        return buildList {
            if (style != null) add(style)
            tasteArtists.take(2).forEach { artist ->
                add("$artist songs")
            }
        }.distinctBy { it.lowercase() }.take(3)
    }

    /** Builds remix/mashup queries tailored to listener taste, falling back to global multi-genre seeds. */
    fun remixQueries(
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
    ): List<String> {
        val style = listening.discoveryStyle?.takeIf { listening.setupComplete && it in DiscoveryStyles }
        val (_, tasteArtists) = buildProfile(listening, topArtists, topTracks, recentEvents = recentEvents)
        val langHints = listening.preferredLanguages
            .mapNotNull { MusicLanguage.fromKey(it) }
            .filter { it != MusicLanguage.Other }
            .map { "${it.label} remix mashup" }
        val genreHints = listening.preferredGenres
            .mapNotNull { MusicGenre.fromKey(it) }
            .filter { it != MusicGenre.World }
            .map { "${it.label} official remix" }
        return buildList {
            if (tasteArtists.isNotEmpty()) {
                tasteArtists.take(2).forEach { add("$it official remix") }
                add("${tasteArtists.first()} mashup")
            }
            if (style != null) add("$style official remix")
            addAll(langHints.take(1))
            addAll(genreHints.take(1))
            addAll(GLOBAL_REMIX_QUERIES)
        }.distinctBy { it.lowercase() }.take(4)
    }

    /**
     * Ranks real, playable candidates using taste affinity, freshness, skips, replays,
     * audio/metadata quality, and artist diversity reranking. Strictly preserves `Availability.Stream`.
     */
    fun rank(
        candidates: List<Track>,
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        forgotten: List<Track> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
        nowMs: Long? = null,
        limit: Int = 12,
        maxPerArtist: Int = 2,
    ): List<Track> {
        val (profile, _) = buildProfile(listening, topArtists, topTracks, forgotten, recentEvents, nowMs)
        val pool = candidates
            .filter { it.availability == Availability.Stream && !listening.isHidden(it) }
            .distinctBy { it.provider to it.id }
            .distinctBy { normalizeSongKey(it.title) to primaryArtistKey(it.artist.name) }

        if (pool.isEmpty()) return emptyList()

        val scored = pool.mapIndexed { index, track ->
            val key = trackKey(track)
            val affinity = profile.scoreArtist(track.artist.name)
            val recentPos = profile.recentTrackKeys[key]
            val freshnessPenalty = when {
                recentPos == null -> 0.0
                recentPos < 5 -> -3.8
                recentPos < 12 -> -2.2
                else -> -1.2
            }
            val alreadyFavouritePenalty = if (key in profile.favouriteTrackKeys && affinity > 0.0) -0.6 else 0.0
            val forgottenTrackBoost = if (key in profile.forgottenTrackKeys) 1.2 else 0.0
            val forgottenArtistBoost = if (splitArtistTokens(track.artist.name).any { it in profile.forgottenArtists }) 0.8 else 0.0
            val replayBoost = if (key in profile.replayTrackKeys && (recentPos == null || recentPos >= 5)) 0.75 else 0.0
            val skipPenalty = (profile.skipTrackPenalties[key] ?: 0.0) + profile.artistSkipPenalty(track.artist.name)
            val searchBoost = if (
                profile.searchHints.any { hint ->
                    val primary = primaryArtistKey(track.artist.name)
                    primary.isNotEmpty() && (primary == hint || (hint.length >= 4 && primary.contains(hint)))
                }
            ) 0.45 else 0.0

            val quality = qualityScore(track)
            val baseScore = affinity + freshnessPenalty + alreadyFavouritePenalty +
                forgottenTrackBoost + forgottenArtistBoost + replayBoost + searchBoost + quality - skipPenalty
            Triple(track, baseScore, index)
        }

        // Greedy diversity reranking (keeps same-artist repeats from dominating the shelf).
        val remaining = scored.toMutableList()
        val chosen = ArrayList<Track>(minOf(limit, remaining.size))
        val artistCounts = HashMap<String, Int>()
        val overflow = ArrayList<Triple<Track, Double, Int>>()

        while (chosen.size < limit && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestScore = Double.NEGATIVE_INFINITY
            var bestOrder = Int.MAX_VALUE
            for (i in remaining.indices) {
                val (track, base, order) = remaining[i]
                val primary = primaryArtistKey(track.artist.name)
                val repeatCount = artistCounts[primary] ?: 0
                val consecutive = primary.isNotEmpty() && chosen.lastOrNull()?.let {
                    primaryArtistKey(it.artist.name) == primary
                } == true
                val diversityPenalty = repeatCount * 1.8 + if (consecutive) 4.0 else 0.0
                val adjusted = base - diversityPenalty
                if (adjusted > bestScore || (adjusted == bestScore && order < bestOrder)) {
                    bestScore = adjusted
                    bestOrder = order
                    bestIdx = i
                }
            }
            val picked = remaining.removeAt(bestIdx)
            val primary = primaryArtistKey(picked.first.artist.name)
            val count = artistCounts[primary] ?: 0
            if (primary.isNotEmpty() && count >= maxPerArtist && remaining.isNotEmpty()) {
                overflow += picked
            } else {
                chosen += picked.first
                if (primary.isNotEmpty()) artistCounts[primary] = count + 1
            }
        }
        if (chosen.size < limit && overflow.isNotEmpty()) {
            overflow.sortWith(compareByDescending<Triple<Track, Double, Int>> { it.second }.thenBy { it.third })
            for ((track, _, _) in overflow) {
                if (chosen.size >= limit) break
                chosen += track
            }
        }
        return chosen
    }

    private const val MAX_SATURATED_AFFINITY = 4.5
    private const val AFFINITY_SATURATION_SCALE = 4.0
    private const val CONSENSUS_BONUS = 0.8

    /**
     * Merges artist similarity edges from multiple independent graphs (Local, Spotify, ListenBrainz).
     * Artists endorsed by 2+ independent sources receive a consensus boost so single-source hub
     * noise (e.g. generic mega-stars) ranks below true stylistic neighbors.
     */
    fun buildConsensusEdges(
        edges: List<ArtistEdge>,
        excludeArtistKeys: Set<String> = emptySet(),
        limit: Int = 16,
    ): List<ConsensusEdge> {
        data class Acc(
            var displayName: String,
            val sources: MutableSet<RecommendationSource> = LinkedHashSet(),
            var bestSource: RecommendationSource,
            var bestWeight: Double = 0.0,
            var sumWeight: Double = 0.0,
            var seedArtist: String,
        )
        val buckets = LinkedHashMap<String, Acc>()
        for (edge in edges) {
            val key = primaryArtistKey(edge.targetName)
            if (key.isEmpty() || key in excludeArtistKeys) continue
            val clamped = edge.weight.coerceIn(0.0, 1.0)
            val existing = buckets[key]
            if (existing == null) {
                buckets[key] = Acc(
                    displayName = edge.targetName.trim(),
                    sources = linkedSetOf(edge.source),
                    bestSource = edge.source,
                    bestWeight = clamped,
                    sumWeight = clamped,
                    seedArtist = edge.seedArtist,
                )
            } else {
                existing.sources += edge.source
                existing.sumWeight += clamped
                if (clamped * edge.source.prior > existing.bestWeight * existing.bestSource.prior) {
                    existing.bestSource = edge.source
                    existing.bestWeight = clamped
                    existing.seedArtist = edge.seedArtist
                }
            }
        }
        return buckets.entries
            .map { (key, acc) ->
                val count = acc.sources.size
                val avgWeight = (acc.sumWeight / count.toDouble()).coerceIn(0.0, 1.0)
                val boosted = (avgWeight + if (count >= 2) 0.25 else 0.0).coerceIn(0.0, 1.0)
                ConsensusEdge(
                    targetKey = key,
                    displayName = acc.displayName,
                    weight = boosted,
                    sourceCount = count,
                    bestSource = acc.bestSource,
                    seedArtist = acc.seedArtist,
                )
            }
            .sortedWith(
                compareByDescending<ConsensusEdge> { it.sourceCount >= 2 }
                    .thenByDescending { it.weight * it.bestSource.prior }
                    .thenBy { it.targetKey }
            )
            .take(limit)
    }

    /**
     * Graph-aware ranker with provenance reasons.
     *
     * Soft-saturates artist affinity (`4.5 * (1 - exp(-raw / 4.0))`) so repeat plays do not
     * drown out unseen graph neighbors, rewards multi-source consensus (`+0.8`), and reserves
     * up to half of picks for unseen artists when strong graph candidates are available.
     * Preserves `Availability.Stream`, skip penalties, hidden filters, and artist caps.
     */
    fun rankGraphCandidates(
        candidates: List<GraphCandidate>,
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        forgotten: List<Track> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
        nowMs: Long? = null,
        limit: Int = 16,
        maxPerArtist: Int = 2,
        rotation: RotationHistory = RotationHistory(),
    ): List<RankedRecommendation> {
        val (profile, _) = buildProfile(listening, topArtists, topTracks, forgotten, recentEvents, nowMs)
        val cooled = if (nowMs == null || listening.pauseHistory) emptyMap() else recentEvents
            .filter { it.playedAtMs in (nowMs - TasteEngine.DAY_MS)..nowMs }
            .sortedBy { it.playedAtMs }.associateBy { DiscoveryRotation.recording(it.track) }
        val filtered = candidates.filter { it.track.availability == Availability.Stream && it.track.hasPlaybackSource() &&
            !listening.isHidden(it.track) && cooled[DiscoveryRotation.recording(it.track)]?.outcome?.isSkip != true }
        if (filtered.isEmpty()) return emptyList()

        // Collapse duplicate recordings while preserving the strongest source & combined sourceCount.
        val byTrack = LinkedHashMap<Pair<String, String>, GraphCandidate>()
        val sourceSets = HashMap<Pair<String, String>, MutableSet<RecommendationSource>>()
        for (c in filtered) {
            val idKey = c.track.provider to c.track.id
            val seen = sourceSets.getOrPut(idKey) { LinkedHashSet() }
            seen += c.source
            val existing = byTrack[idKey]
            if (existing == null || c.edgeWeight * c.source.prior > existing.edgeWeight * existing.source.prior) {
                byTrack[idKey] = c.copy(sourceCount = maxOf(c.sourceCount, seen.size))
            } else {
                byTrack[idKey] = existing.copy(sourceCount = maxOf(existing.sourceCount, seen.size))
            }
        }
        // Collapse cross-provider duplicate title+primaryArtist entries the same way so stronger provenance is kept.
        val byTitle = LinkedHashMap<String, GraphCandidate>()
        val titleSourceSets = HashMap<String, MutableSet<RecommendationSource>>()
        for ((idKey, c) in byTrack) {
            val titleKey = DiscoveryRotation.recording(c.track)
            val seen = titleSourceSets.getOrPut(titleKey) { LinkedHashSet() }
            seen.addAll(sourceSets[idKey].orEmpty())
            seen += c.source
            val existing = byTitle[titleKey]
            val combinedSources = maxOf(c.sourceCount, existing?.sourceCount ?: 0, seen.size)
            if (existing == null || c.edgeWeight * c.source.prior > existing.edgeWeight * existing.source.prior) {
                byTitle[titleKey] = c.copy(sourceCount = combinedSources)
            } else {
                byTitle[titleKey] = existing.copy(sourceCount = combinedSources)
            }
        }
        val pool = byTitle.values.toList()
        if (pool.isEmpty()) return emptyList()

        data class ScoredItem(val candidate: GraphCandidate, val score: Double, val order: Int, val isUnseenArtist: Boolean)

        val scored = pool.mapIndexed { index, c ->
            val track = c.track
            val key = trackKey(track)
            val rawAffinity = profile.scoreArtist(track.artist.name)
            val saturatedAffinity = if (rawAffinity > 0.0) {
                MAX_SATURATED_AFFINITY * (1.0 - exp(-rawAffinity / AFFINITY_SATURATION_SCALE))
            } else 0.0
            val graphScore = c.edgeWeight.coerceIn(0.0, 1.0) * c.source.prior
            val consensusBonus = if (c.sourceCount >= 2) CONSENSUS_BONUS else 0.0
            val recentPos = profile.recentTrackKeys[key]
            val freshnessPenalty = when {
                recentPos == null -> 0.0
                recentPos < 5 -> -3.8
                recentPos < 12 -> -2.2
                else -> -1.2
            }
            val alreadyFavouritePenalty = if (key in profile.favouriteTrackKeys && rawAffinity > 0.0) -0.6 else 0.0
            val forgottenTrackBoost = if (key in profile.forgottenTrackKeys) 1.2 else 0.0
            val forgottenArtistBoost = if (splitArtistTokens(track.artist.name).any { it in profile.forgottenArtists }) 0.8 else 0.0
            val replayBoost = if (key in profile.replayTrackKeys && (recentPos == null || recentPos >= 5)) 0.75 else 0.0
            val skipPenalty = (profile.skipTrackPenalties[key] ?: 0.0) + profile.artistSkipPenalty(track.artist.name)
            val searchBoost = if (
                profile.searchHints.any { hint ->
                    val primary = primaryArtistKey(track.artist.name)
                    primary.isNotEmpty() && (primary == hint || (hint.length >= 4 && primary.contains(hint)))
                }
            ) 0.45 else 0.0

            val fatigue = if (nowMs == null || listening.pauseHistory) 0.0 else rotation.penalty(track, nowMs) +
                if (DiscoveryRotation.recording(track) in cooled && recentPos == null) 3.0 else 0.0
            val total = saturatedAffinity + graphScore + consensusBonus + freshnessPenalty - fatigue +
                alreadyFavouritePenalty + forgottenTrackBoost + forgottenArtistBoost +
                replayBoost + searchBoost + qualityScore(track) - skipPenalty
            val isUnseen = rawAffinity <= 0.0
            ScoredItem(c, total, index, isUnseen)
        }

        val remaining = scored.toMutableList()
        val chosen = ArrayList<RankedRecommendation>(minOf(limit, remaining.size))
        val artistCounts = HashMap<String, Int>()
        val overflow = ArrayList<ScoredItem>()
        val familiarSoftCap = if (profile.hasTaste && remaining.any { it.isUnseenArtist }) maxOf(2, (limit + 1) / 2) else limit
        var familiarChosen = 0

        fun reasonFor(item: ScoredItem): String {
            val c = item.candidate
            val key = trackKey(c.track)
            return when {
                key in profile.forgottenTrackKeys -> "Forgotten favourite"
                c.sourceCount >= 2 && !c.seedLabel.isNullOrBlank() -> "Matches ${c.seedLabel} · ${c.sourceCount} graphs"
                !c.seedLabel.isNullOrBlank() -> "${c.source.label} · ${c.seedLabel}"
                else -> c.source.label
            }
        }

        while (chosen.size < limit && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestScore = Double.NEGATIVE_INFINITY
            var bestOrder = Int.MAX_VALUE
            val hasUnseenLeft = remaining.any { it.isUnseenArtist && it.score > 0.0 }
            for (i in remaining.indices) {
                val item = remaining[i]
                val primary = primaryArtistKey(item.candidate.track.artist.name)
                val repeatCount = artistCounts[primary] ?: 0
                val consecutive = primary.isNotEmpty() && chosen.lastOrNull()?.let {
                    primaryArtistKey(it.track.artist.name) == primary
                } == true
                val diversityPenalty = repeatCount * 1.8 + if (consecutive) 4.0 else 0.0
                val balancePenalty = if (!item.isUnseenArtist && familiarChosen >= familiarSoftCap && hasUnseenLeft) 2.2 else 0.0
                val adjusted = item.score - diversityPenalty - balancePenalty
                if (adjusted > bestScore || (adjusted == bestScore && item.order < bestOrder)) {
                    bestScore = adjusted
                    bestOrder = item.order
                    bestIdx = i
                }
            }
            val picked = remaining.removeAt(bestIdx)
            val primary = primaryArtistKey(picked.candidate.track.artist.name)
            val count = artistCounts[primary] ?: 0
            if (primary.isNotEmpty() && count >= maxPerArtist && remaining.isNotEmpty()) {
                overflow += picked
            } else {
                chosen += RankedRecommendation(picked.candidate.track, picked.score, picked.candidate.source, reasonFor(picked))
                if (primary.isNotEmpty()) artistCounts[primary] = count + 1
                if (!picked.isUnseenArtist) familiarChosen++
            }
        }
        if (chosen.size < limit && overflow.isNotEmpty()) {
            overflow.sortWith(compareByDescending<ScoredItem> { it.score }.thenBy { it.order })
            for (item in overflow) {
                if (chosen.size >= limit) break
                chosen += RankedRecommendation(item.candidate.track, item.score, item.candidate.source, reasonFor(item))
            }
        }
        return chosen
    }

    /** Picks up to [limit] clean, distinct-artist Spotlight hero tracks. */
    fun pickSpotlight(
        tracks: List<Track>,
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
        limit: Int = 5,
    ): List<Track> {
        val (profile, _) = buildProfile(listening, topArtists, recentEvents = recentEvents)
        val candidates = tracks
            .filter { it.availability == Availability.Stream && !listening.isHidden(it) }
            .distinctBy { it.provider to it.id }
            .take(24)

        return candidates.sortedByDescending { track ->
            val concise = track.title.length <= 42
            val artwork = !track.artwork.isNullOrBlank()
            val normalLength = track.durationMs in 45_000L..600_000L
            val tier = when {
                concise && artwork && normalLength -> 3.0
                concise && artwork -> 2.0
                artwork -> 1.0
                else -> 0.0
            }
            val affinity = (profile.scoreArtist(track.artist.name) * 0.15).coerceAtMost(0.9)
            val skipPenalty = (profile.artistSkipPenalty(track.artist.name) * 0.4).coerceAtMost(0.9)
            val quality = if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) -1.5 else 0.0
            tier + affinity + quality - skipPenalty
        }.let { sorted ->
            val seenArtists = HashSet<String>()
            val unique = ArrayList<Track>(limit)
            for (track in sorted) {
                if (unique.size >= limit) break
                val key = primaryArtistKey(track.artist.name)
                if (key.isEmpty() || seenArtists.add(key)) unique += track
            }
            if (unique.size < limit) {
                for (track in sorted) {
                    if (unique.size >= limit) break
                    if (unique.none { it.sameAs(track) }) unique += track
                }
            }
            unique
        }
    }

    private fun qualityScore(track: Track): Double {
        var score = 0.0
        if (!track.artwork.isNullOrBlank()) score += 0.35
        if (track.durationMs in 90_000L..480_000L) score += 0.35
        if (track.title.length in 2..52) score += 0.15
        if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) score -= 2.5
        return score
    }

    internal fun trackKey(track: Track): String = "${track.provider}:${track.id}"

    private fun splitArtistSegments(raw: String): List<String> =
        raw.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    internal fun splitArtistTokens(raw: String): List<String> =
        splitArtistSegments(raw).map(::normalizeArtistKey).filter { it.length >= 2 && it !in JUNK_ARTISTS }

    fun primaryArtistKey(raw: String): String =
        splitArtistTokens(raw).firstOrNull().orEmpty()

    internal fun normalizeArtistKey(raw: String): String =
        raw.trim().lowercase().replace(Regex("""\s+"""), " ")

    private fun normalizeSongKey(raw: String): String =
        raw.lowercase()
            .replace(Regex("""\([^)]*\)|\[[^\]]*\]"""), " ")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
            .replace(Regex("""\s+"""), " ")
}
