package org.aura.core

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
    /** Ordered distinct seed tracks (max 4), deduplicated by provider + id. */
    fun ordered(): List<Track> =
        (fresh + listOfNotNull(weeklyTop, periodTop, forgotten))
            .distinctBy { it.provider to it.id }

    val isEmpty: Boolean get() = ordered().isEmpty()
}

/**
 * Pure, deterministic on-device taste profile derived from local library data and play stats.
 * Never infers playback rights and never forces any single regional catalogue for new listeners.
 */
data class TasteProfile(
    val artistWeights: Map<String, Double> = emptyMap(),
    val recentTrackKeys: Map<String, Int> = emptyMap(),
    val favouriteTrackKeys: Set<String> = emptySet(),
    val forgottenArtists: Set<String> = emptySet(),
    val searchHints: Set<String> = emptySet(),
) {
    val hasTaste: Boolean get() = artistWeights.isNotEmpty()

    /** Ordered list of highest-affinity artist display names (cleanly normalized keys mapped externally). */
    fun scoreArtist(rawArtist: String): Double {
        val parts = RecommendationEngine.splitArtistTokens(rawArtist)
        if (parts.isEmpty()) return 0.0
        return parts.maxOfOrNull { artistWeights[it] ?: 0.0 } ?: 0.0
    }
}

/**
 * On-device recommendation & ranking engine.
 *
 * Principles:
 * 1. Global, multi-genre cold start for new listeners with zero regional/language skew.
 * 2. Adapts organically from explicit favourites, selected style, and SQLDelight play history.
 * 3. Respects `pauseHistory` strictly (ignores recent plays, stats, and search hints when paused).
 * 4. Filters to `Availability.Stream` and deduplicates by provider/id and normalized title+artist.
 * 5. Promotes artist diversity and penalizes recently played tracks and low-quality spam tags.
 */
object RecommendationEngine {
    const val SUPPORT_EMAIL = "helloworldiamekansh@gmail.com"
    const val FOUR_HOURS_MS = 4L * 60L * 60L * 1000L
    private const val WEEK_MS = 7L * 24L * 60L * 60L * 1000L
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
     * Picks up to 4 distinct seed roles from local play events and favourites:
     * - `fresh`: most recent substantial listens (max 2)
     * - `weeklyTop`: highest play time over the last 7 days
     * - `periodTop`: highest play time in the listener's current day period
     * - `forgotten`: liked or substantially played >30 days ago, untouched recently (rotates every 4h)
     */
    fun selectTasteSeeds(
        records: List<PlayRecord>,
        listening: Listening,
        nowMs: Long,
        currentHour: Int,
    ): TasteSeeds {
        val period = dayPeriodForHour(currentHour)
        if (listening.pauseHistory) {
            val favSeeds = listening.favourites
                .filter { it.availability == Availability.Stream && !listening.isHidden(it) }
                .take(2)
            return TasteSeeds(fresh = favSeeds, period = period)
        }

        val visible = records.filter {
            it.track.availability == Availability.Stream && !listening.isHidden(it.track)
        }
        val substantial = visible.filter { isSubstantialListen(it.playTimeMs, it.track.durationMs) }

        val fresh = substantial
            .sortedByDescending { it.playedAtMs }
            .map { it.track }
            .distinctBy { it.provider to it.id }
            .take(2)
        val usedKeys = fresh.mapTo(HashSet()) { trackKey(it) }

        fun topTrackFrom(subset: List<PlayRecord>, exclude: Set<String>): Track? {
            if (subset.isEmpty()) return null
            val totals = HashMap<String, Pair<Track, Long>>()
            val counts = HashMap<String, Int>()
            for (record in subset) {
                val key = trackKey(record.track)
                val currentTotal = totals[key]?.second ?: 0L
                totals[key] = record.track to (currentTotal + record.playTimeMs)
                counts[key] = (counts[key] ?: 0) + 1
            }
            return totals.entries
                .filter { it.key !in exclude }
                .sortedWith(
                    compareByDescending<Map.Entry<String, Pair<Track, Long>>> { it.value.second }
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
            listening.favourites.filter { it.availability == Availability.Stream && !listening.isHidden(it) } +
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

        // If the listener has no substantial plays yet, fall back to explicit favourites as seeds.
        val resolvedFresh = fresh.ifEmpty {
            listening.favourites
                .filter { it.availability == Availability.Stream && !listening.isHidden(it) }
                .take(2)
        }
        return TasteSeeds(
            fresh = resolvedFresh,
            weeklyTop = weeklyTop,
            forgotten = forgotten,
            periodTop = periodTop,
            period = period,
        )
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

        // Explicit favourites carry the strongest, most intentional signal (capped per artist to stay diverse).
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

        val recentKeys = HashMap<String, Int>()
        val forgottenArtists = HashSet<String>()
        val searchHints = HashSet<String>()

        if (!listening.pauseHistory) {
            listening.recent.forEachIndexed { index, track ->
                recentKeys.putIfAbsent(trackKey(track), index)
                val decay = 2.5 / (1.0 + index * 0.25)
                bump(track.artist.name, decay)
            }
            for (artist in topArtists) {
                val playScore = 1.6 * ln(1.0 + artist.plays.toDouble())
                val minutes = (artist.totalMs / 60_000.0).coerceAtMost(300.0)
                val timeScore = 0.6 * ln(1.0 + minutes / 5.0)
                bump(artist.name, playScore + timeScore)
            }
            for (ranked in topTracks) {
                bump(ranked.track.artist.name, 0.7 * ln(1.0 + ranked.plays.toDouble()))
            }
            for (track in forgotten) {
                for (token in splitArtistTokens(track.artist.name)) {
                    forgottenArtists += token
                }
            }
            for (query in listening.searchHistory.take(8)) {
                val cleaned = normalizeArtistKey(query)
                if (cleaned.length in 3..32) searchHints += cleaned
            }
        }

        val orderedTopArtists = weights.entries
            .sortedByDescending { it.value }
            .mapNotNull { displayNames[it.key] }

        val profile = TasteProfile(
            artistWeights = weights,
            recentTrackKeys = recentKeys,
            favouriteTrackKeys = favKeys,
            forgottenArtists = forgottenArtists,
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
    ): List<String> {
        val style = listening.discoveryQuery()
        val (_, tasteArtists) = buildProfile(listening, topArtists, topTracks)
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
    ): List<String> {
        val style = listening.discoveryStyle?.takeIf { listening.setupComplete && it in DiscoveryStyles }
        val (_, tasteArtists) = buildProfile(listening, topArtists, topTracks)
        return buildList {
            tasteArtists.firstOrNull()?.let { add("$it official remix") }
            if (style != null) add("$style official remix")
            addAll(GLOBAL_REMIX_QUERIES)
        }.distinctBy { it.lowercase() }.take(4)
    }

    /**
     * Ranks real, playable candidates using taste affinity, freshness, audio/metadata quality,
     * and artist diversity reranking. Strictly preserves `Availability.Stream`.
     */
    fun rank(
        candidates: List<Track>,
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        forgotten: List<Track> = emptyList(),
        limit: Int = 12,
        maxPerArtist: Int = 2,
    ): List<Track> {
        val (profile, _) = buildProfile(listening, topArtists, topTracks, forgotten)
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
            val forgottenBoost = if (splitArtistTokens(track.artist.name).any { it in profile.forgottenArtists }) 0.8 else 0.0
            val searchBoost = if (
                profile.searchHints.any { hint ->
                    val primary = primaryArtistKey(track.artist.name)
                    primary.isNotEmpty() && (primary == hint || (hint.length >= 4 && primary.contains(hint)))
                }
            ) 0.45 else 0.0

            val quality = qualityScore(track)
            val baseScore = affinity + freshnessPenalty + alreadyFavouritePenalty + forgottenBoost + searchBoost + quality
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
                val diversityPenalty = repeatCount * 1.8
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

    /** Picks up to [limit] clean, distinct-artist Spotlight hero tracks. */
    fun pickSpotlight(
        tracks: List<Track>,
        listening: Listening,
        topArtists: List<RankedArtist> = emptyList(),
        limit: Int = 5,
    ): List<Track> {
        val (profile, _) = buildProfile(listening, topArtists)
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
            val quality = if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) -1.5 else 0.0
            tier + affinity + quality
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

    private fun trackKey(track: Track): String = "${track.provider}:${track.id}"

    private fun splitArtistSegments(raw: String): List<String> =
        raw.replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .split(Regex("""\s*(?:,|&|\bfeat\.?\b|\bft\.?\b|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    internal fun splitArtistTokens(raw: String): List<String> =
        splitArtistSegments(raw).map(::normalizeArtistKey).filter { it.length >= 2 && it !in JUNK_ARTISTS }

    internal fun primaryArtistKey(raw: String): String =
        splitArtistTokens(raw).firstOrNull().orEmpty()

    internal fun normalizeArtistKey(raw: String): String =
        raw.trim().lowercase().replace(Regex("""\s+"""), " ")

    private fun normalizeSongKey(raw: String): String =
        raw.lowercase()
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
            .replace(Regex("""\s+"""), " ")
}
