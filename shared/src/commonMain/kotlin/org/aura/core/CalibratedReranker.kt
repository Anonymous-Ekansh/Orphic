package org.aura.core

import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/** Detailed per-candidate score breakdown produced by [CalibratedReranker]. */
data class ScoreBreakdown(
    val affinity: Double = 0.0,
    val graph: Double = 0.0,
    val consensus: Double = 0.0,
    val genre: Double = 0.0,
    val session: Double = 0.0,
    val context: Double = 0.0,
    val repeat: Double = 0.0,
    val bandit: Double = 0.0,
    val fatigue: Double = 0.0,
    val skip: Double = 0.0,
    val quality: Double = 0.0,
) {
    val total: Double
        get() = affinity + graph + consensus + genre + session + context + repeat + bandit - fatigue - skip + quality
}

/**
 * Phase 3 decomposed scorer + Steck KL-divergence calibration (RecSys 2018) + MMR reranker.
 *
 * Balances two goals:
 * - **Calibration:** slate genre proportions stay aligned with the listener's taste distribution
 *   (so niche genres aren't drowned out by the listener's top genre).
 * - **Diversity (MMR):** discourages clumping tracks from the same artist *or* identical subgenre.
 */
object CalibratedReranker {
    const val HIGH_SKIP_RATE_THRESHOLD = 0.45
    private const val MAX_AFFINITY = 4.2
    private const val AFFINITY_SCALE = 4.0
    private const val CONSENSUS_BONUS = 0.85
    private const val LAPLACE_EPS = 0.01

    /** Ranks [candidates] using decomposed scoring, Thompson Sampling, Steck KL calibration, and MMR. */
    fun rank(
        candidates: List<GraphCandidate>,
        listening: Listening,
        artistGenres: Map<String, Set<String>> = emptyMap(),
        clusters: List<TasteCluster> = emptyList(),
        session: SessionContext = SessionContext(),
        banditState: BanditState = BanditState(),
        topArtists: List<RankedArtist> = emptyList(),
        topTracks: List<RankedTrack> = emptyList(),
        forgotten: List<Track> = emptyList(),
        recentEvents: List<PlayRecord> = emptyList(),
        nowMs: Long? = null,
        limit: Int = 16,
        maxPerArtist: Int = 2,
        lambdaMmr: Double = 0.22,
        lambdaCal: Double = 0.20,
        banditWeight: Double = 0.85,
        seed: Long = 42L,
        rotation: RotationHistory = RotationHistory(),
        adventure: AdventureLevel = listening.adventure,
        qualitySkipRate: Double = 0.0,
    ): List<RankedRecommendation> {
        val (profile, _) = RecommendationEngine.buildProfile(
            listening = listening,
            topArtists = topArtists,
            topTracks = topTracks,
            forgotten = forgotten,
            recentEvents = recentEvents,
            nowMs = nowMs,
        )
        val recentlyPlayed = if (nowMs == null || listening.pauseHistory) emptyMap() else recentEvents
            .filter { it.playedAtMs in (nowMs - TasteEngine.DAY_MS)..nowMs }
            .sortedBy { it.playedAtMs }.associateBy { it.track.dedupKey() }
        val filtered = candidates.filter { it.track.availability == Availability.Stream && it.track.hasPlaybackSource() &&
            !it.track.isCompilationSpam() && !listening.isHidden(it.track) &&
            recentlyPlayed[it.track.dedupKey()]?.outcome?.isSkip != true }
        if (filtered.isEmpty()) return emptyList()

        // Deduplicate while keeping strongest graph edge and counting distinct sources.
        val byTrack = LinkedHashMap<Pair<String, String>, GraphCandidate>()
        val sourceSets = HashMap<Pair<String, String>, MutableSet<RecommendationSource>>()
        for (c in filtered) {
            val idKey = c.track.provider to c.track.id
            val set = sourceSets.getOrPut(idKey) { LinkedHashSet() }
            set += c.source
            val existing = byTrack[idKey]
            if (existing == null || c.edgeWeight * c.source.prior > existing.edgeWeight * existing.source.prior) {
                byTrack[idKey] = c.copy(sourceCount = maxOf(c.sourceCount, set.size))
            } else {
                byTrack[idKey] = existing.copy(sourceCount = maxOf(existing.sourceCount, set.size))
            }
        }
        // Collapse cross-provider duplicate title+primaryArtist entries the same way so stronger provenance is kept.
        val byTitle = LinkedHashMap<String, GraphCandidate>()
        val titleSourceSets = HashMap<String, MutableSet<RecommendationSource>>()
        for ((idKey, c) in byTrack) {
            val titleKey = c.track.dedupKey()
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

        val targetDist = TasteProfileV3.targetGenreDistribution(profile, artistGenres)
        val highSkipBrake = qualitySkipRate >= HIGH_SKIP_RATE_THRESHOLD
        val effectiveBanditWeight = if (highSkipBrake) banditWeight * 0.5 else banditWeight
        val effectiveLambdaCal = if (highSkipBrake) lambdaCal * 0.6 else lambdaCal
        val preferredLanguages = listening.preferredLanguages.mapNotNull { MusicLanguage.fromKey(it) }.toSet()
        val rng = Random(seed)
        val samples = mutableMapOf<BanditArm, Double>()

        // Precompute day-period artist affinity from historical substantial plays in the same period.
        val periodArtists = if (!listening.pauseHistory) {
            recentEvents
                .filter { !it.outcome.isSkip && it.hourOfDay in 0..23 && dayPeriodForHour(it.hourOfDay) == session.dayPeriod }
                .map { RecommendationEngine.primaryArtistKey(it.track.artist.name) }
                .filter { it.isNotEmpty() }
                .toSet()
        } else emptySet()

        data class Item(
            val candidate: GraphCandidate,
            val genres: Set<String>,
            val primaryKey: String,
            val breakdown: ScoreBreakdown,
            val reason: String,
            val order: Int,
        )

        val items = pool.mapIndexed { index, c ->
            val track = c.track
            val tk = RecommendationEngine.trackKey(track)
            val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
            val genres = artistGenres[primary].orEmpty()

            val rawAff = profile.scoreArtist(track.artist.name)
            val affinity = if (rawAff > 0.0) MAX_AFFINITY * (1.0 - exp(-rawAff / AFFINITY_SCALE)) else 0.0
            val graph = c.edgeWeight.coerceIn(0.0, 1.0) * c.source.prior
            val consensus = if (c.sourceCount >= 2) CONSENSUS_BONUS else 0.0

            val genreScore = if (targetDist.isNotEmpty() && genres.isNotEmpty()) {
                genres.sumOf { targetDist[it] ?: 0.0 }.coerceIn(0.0, 1.0) * 1.4
            } else 0.0

            val sessionScore = if (session.hasMomentum) {
                val gMom = genres.sumOf { session.recentGenres[it] ?: 0.0 }.coerceIn(0.0, 1.0) * 1.15
                val aMom = if (primary in session.recentArtists) 0.35 else 0.0
                val shiftBonus = if (session.isTemporaryMoodShift && genres.any { it in session.temporaryMoodTags }) 0.65 else 0.0
                gMom + aMom + shiftBonus
            } else 0.0

            val isDiscovery = rawAff <= 0.0
            val adventureAdjustment = when {
                !isDiscovery -> adventure.familiarityBias + if (highSkipBrake) 0.35 else 0.0
                adventure == AdventureLevel.Explore && !highSkipBrake -> 0.75
                adventure == AdventureLevel.Comfort || highSkipBrake -> -0.25
                else -> 0.0
            }
            val languageAdjustment = if (preferredLanguages.isEmpty()) 0.0 else {
                val langs = TasteTagger.languagesIn("${track.title} ${track.artist.name} ${track.album?.title.orEmpty()}")
                when {
                    langs.any { it in preferredLanguages } -> 0.75
                    langs.all { it == MusicLanguage.Other } -> 0.0
                    else -> -0.45
                }
            }
            val contextScore = (if (primary in periodArtists) 0.45 else 0.0) + adventureAdjustment + languageAdjustment

            val recentPos = profile.recentTrackKeys[tk]
            val repeatBoost = when {
                tk in profile.forgottenTrackKeys -> 1.3
                tk in profile.replayTrackKeys && (recentPos == null || recentPos >= 5) -> 0.8
                else -> 0.0
            }
            val forgottenArtistBoost = if (RecommendationEngine.splitArtistTokens(track.artist.name).any { it in profile.forgottenArtists }) 0.6 else 0.0

            val fatigue = when {
                recentPos == null -> 0.0
                recentPos < 5 -> 3.8
                recentPos < 12 -> 2.2
                else -> 1.2
            } + if (tk in profile.favouriteTrackKeys && rawAff > 0.0) 0.6 else 0.0

            val sessionSkipGenreCount = genres.maxOfOrNull { session.sessionSkipGenres[it] ?: 0 } ?: 0
            val sessionGenreSkipPenalty = if (sessionSkipGenreCount >= 2) (sessionSkipGenreCount * 1.25).coerceAtMost(3.5)
            else if (sessionSkipGenreCount == 1) 0.55 else 0.0
            val skip = (profile.skipTrackPenalties[tk] ?: 0.0) +
                profile.artistSkipPenalty(track.artist.name) +
                sessionGenreSkipPenalty

            val lowQuality = Regex(
                """\b(slowed|reverb|nightcore|8d\s+audio|sped\s+up|ringtone|karaoke|reaction|podcast|full\s+album|1\s+hour|bass\s+boosted)\b""",
                RegexOption.IGNORE_CASE,
            ).containsMatchIn(track.title)
            val quality = (if (!track.artwork.isNullOrBlank()) 0.35 else 0.0) +
                (if (track.durationMs in 90_000L..480_000L) 0.35 else 0.0) +
                (if (track.title.length in 2..52) 0.15 else 0.0) +
                (if (lowQuality) -2.5 else 0.0)

            val clusterBucket = TasteProfileV3.clusterBucketFor(track, genres, clusters)
            val arm = BanditArm(clusterBucket = clusterBucket, source = c.source, isDiscovery = isDiscovery)
            // One draw per arm per slate, so big candidate pools do not get more lottery tickets.
            val bandit = samples.getOrPut(arm) { ContextualBandit.sample(banditState, arm, rng) } * effectiveBanditWeight
            val exposure = if (nowMs == null || listening.pauseHistory) 0.0 else rotation.penalty(track, nowMs)
            val alias = if (recentPos == null && track.dedupKey() in recentlyPlayed) 3.0 else 0.0

            val breakdown = ScoreBreakdown(
                affinity = affinity,
                graph = graph,
                consensus = consensus,
                genre = genreScore,
                session = sessionScore,
                context = contextScore,
                repeat = repeatBoost + forgottenArtistBoost,
                bandit = bandit,
                fatigue = fatigue + exposure + alias,
                skip = skip,
                quality = quality,
            )

            val reason = buildReason(
                candidate = c,
                isForgotten = tk in profile.forgottenTrackKeys,
                genres = genres,
                session = session,
                inPeriod = primary in periodArtists,
                isDiscovery = rawAff <= 0.0,
            )
            Item(c, genres, primary, breakdown, reason, index)
        }

        // Normalize relevance to 0..1 for balanced combination with MMR and KL terms.
        val minRel = items.minOf { it.breakdown.total }
        val maxRel = items.maxOf { it.breakdown.total }
        val span = (maxRel - minRel).takeIf { it > 1e-6 } ?: 1.0
        val useCal = targetDist.isNotEmpty() && effectiveLambdaCal > 0.0
        val relWeight = (1.0 - lambdaMmr - if (useCal) effectiveLambdaCal else 0.0).coerceAtLeast(0.2)

        val remaining = items.toMutableList()
        val chosen = ArrayList<Item>(minOf(limit, remaining.size))
        val overflow = ArrayList<Item>()
        val artistCounts = HashMap<String, Int>()
        val slateGenreCounts = HashMap<String, Double>()

        fun similarity(a: Item, b: Item): Double {
            val sameArtist = if (a.primaryKey.isNotEmpty() && a.primaryKey == b.primaryKey) 1.0 else 0.0
            val gSim = TasteProfileV3.genreJaccard(a.genres, b.genres)
            return 0.65 * sameArtist + 0.35 * gSim
        }

        fun klWithCandidate(candidate: Item): Double {
            if (!useCal) return 0.0
            val added = HashMap(slateGenreCounts)
            val cg = candidate.genres
            if (cg.isNotEmpty()) {
                val share = 1.0 / cg.size.toDouble()
                for (g in cg) added[g] = (added[g] ?: 0.0) + share
            }
            val totalMass = added.values.sum().coerceAtLeast(1e-6)
            var kl = 0.0
            for ((g, p) in targetDist) {
                if (p <= 0.0) continue
                val qRaw = (added[g] ?: 0.0) / totalMass
                val qSmoothed = (1.0 - LAPLACE_EPS) * qRaw + LAPLACE_EPS * p
                kl += p * ln(p / qSmoothed)
            }
            return kl.coerceAtLeast(0.0)
        }

        while (chosen.size < limit && remaining.isNotEmpty()) {
            var bestIdx = 0
            var bestObjective = Double.NEGATIVE_INFINITY
            var bestOrder = Int.MAX_VALUE
            for (i in remaining.indices) {
                val item = remaining[i]
                val normRel = (item.breakdown.total - minRel) / span
                val maxSim = if (chosen.isEmpty()) 0.0 else chosen.maxOf { similarity(item, it) }
                val klPenalty = klWithCandidate(item)
                val adjacent = item.primaryKey.isNotBlank() && item.primaryKey == chosen.lastOrNull()?.primaryKey
                val obj = relWeight * normRel - (if (adjacent) 0.35 else 0.0) - lambdaMmr * maxSim - (if (useCal) effectiveLambdaCal * klPenalty else 0.0)
                if (obj > bestObjective || (obj == bestObjective && item.order < bestOrder)) {
                    bestObjective = obj
                    bestOrder = item.order
                    bestIdx = i
                }
            }
            val picked = remaining.removeAt(bestIdx)
            val count = artistCounts[picked.primaryKey] ?: 0
            if (picked.primaryKey.isNotEmpty() && count >= maxPerArtist && remaining.isNotEmpty()) {
                overflow += picked
            } else {
                chosen += picked
                if (picked.primaryKey.isNotEmpty()) artistCounts[picked.primaryKey] = count + 1
                if (picked.genres.isNotEmpty()) {
                    val share = 1.0 / picked.genres.size.toDouble()
                    for (g in picked.genres) slateGenreCounts[g] = (slateGenreCounts[g] ?: 0.0) + share
                }
            }
        }
        if (chosen.size < limit && overflow.isNotEmpty()) {
            overflow.sortWith(compareByDescending<Item> { it.breakdown.total }.thenBy { it.order })
            for (item in overflow) {
                if (chosen.size >= limit) break
                chosen += item
            }
        }
        return chosen.map { RankedRecommendation(it.candidate.track, it.breakdown.total, it.candidate.source, it.reason) }
    }

    /** Computes Steck KL-divergence calibration error `KL(target || slate)` (lower is better). */
    fun calibrationError(
        ranked: List<Track>,
        targetDist: Map<String, Double>,
        artistGenres: Map<String, Set<String>>,
    ): Double {
        if (targetDist.isEmpty() || ranked.isEmpty()) return 0.0
        val counts = HashMap<String, Double>()
        for (t in ranked) {
            val g = artistGenres[RecommendationEngine.primaryArtistKey(t.artist.name)].orEmpty()
            if (g.isEmpty()) continue
            val share = 1.0 / g.size.toDouble()
            for (genre in g) counts[genre] = (counts[genre] ?: 0.0) + share
        }
        val total = counts.values.sum()
        if (total <= 0.0) return 0.0
        var kl = 0.0
        for ((genre, p) in targetDist) {
            if (p <= 0.0) continue
            val q = (counts[genre] ?: 0.0) / total
            val qSmoothed = (1.0 - LAPLACE_EPS) * q + LAPLACE_EPS * p
            kl += p * ln(p / qSmoothed)
        }
        return kl.coerceAtLeast(0.0)
    }

    private fun buildReason(
        candidate: GraphCandidate,
        isForgotten: Boolean,
        genres: Set<String>,
        session: SessionContext,
        inPeriod: Boolean,
        isDiscovery: Boolean,
    ): String = when {
        isForgotten -> "Forgotten favourite"
        candidate.sourceCount >= 2 && !candidate.seedLabel.isNullOrBlank() ->
            "Matches ${candidate.seedLabel} · ${candidate.sourceCount} graphs"
        session.hasMomentum && genres.any { it in session.recentGenres } ->
            "Fits your session · ${genres.first { it in session.recentGenres }.replaceFirstChar { it.uppercase() }}"
        inPeriod && genres.isNotEmpty() ->
            "${session.dayPeriod.label} · ${genres.first().replaceFirstChar { it.uppercase() }}"
        isDiscovery && !candidate.seedLabel.isNullOrBlank() ->
            "New from ${candidate.seedLabel}"
        !candidate.seedLabel.isNullOrBlank() ->
            "${candidate.source.label} · ${candidate.seedLabel}"
        else -> candidate.source.label
    }
}
