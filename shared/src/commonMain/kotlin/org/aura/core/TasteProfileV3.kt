package org.aura.core

import kotlin.math.pow

/** Long-term taste cluster grouping artists that share genres or co-occurrence edges. */
data class TasteCluster(
    val id: String,
    val label: String,
    val artistKeys: Set<String>,
    val artists: List<String>,
    val genres: Set<String>,
    val weight: Double,
    val seedTracks: List<Track> = emptyList(),
)

/** Short-term momentum derived from the listener's active session (last 30–60 min). */
data class SessionContext(
    val sessionId: Long = 0L,
    val recentGenres: Map<String, Double> = emptyMap(),
    val recentArtists: Set<String> = emptySet(),
    val sessionSkipGenres: Map<String, Int> = emptyMap(),
    val dayPeriod: DayPeriod = DayPeriod.Afternoon,
    val temporaryMoodTags: Set<String> = emptySet(),
    val isTemporaryMoodShift: Boolean = false,
) {
    val hasMomentum: Boolean get() = recentArtists.isNotEmpty() || recentGenres.isNotEmpty()
}

/** Auto-clustered Daily Mix combining familiar anchors with graph bridge discoveries. */
data class DailyMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>,
    val artwork: String? = tracks.firstOrNull { !it.artwork.isNullOrBlank() }?.artwork,
)

/**
 * Dual-timescale taste representation combining:
 * 1. Long-term taste clusters (genre Jaccard + local co-occurrence edges)
 * 2. Short-term session momentum + skip-velocity genre cooldowns
 * 3. Surface-specific Daily Mix assembly
 */
object TasteProfileV3 {
    private const val SESSION_WINDOW_MS = 60L * 60L * 1000L
    private const val SESSION_DECAY = 0.75
    private const val MAX_CLUSTERS = 4
    private const val CLUSTER_LINK_THRESHOLD = 0.18

    fun normalizeGenre(raw: String): String =
        raw.trim().lowercase()
            .replace(Regex("""\s+music$"""), "")
            .replace(Regex("""\s+"""), " ")

    fun genreSet(rawGenres: Collection<String>): Set<String> =
        rawGenres.map(::normalizeGenre).filter { it.length >= 2 }.toSet()

    fun genreJaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = (a intersect b).size
        if (inter == 0) return 0.0
        return inter.toDouble() / (a union b).size.toDouble()
    }

    /** Computes the listener's normalized long-term genre distribution across top weighted artists. */
    fun targetGenreDistribution(
        profile: TasteProfile,
        artistGenres: Map<String, Set<String>>,
    ): Map<String, Double> {
        val raw = LinkedHashMap<String, Double>()
        for ((artistKey, weight) in profile.artistWeights) {
            if (weight <= 0.0) continue
            val genres = artistGenres[artistKey].orEmpty()
            if (genres.isEmpty()) continue
            val share = weight / genres.size.toDouble()
            for (g in genres) raw[g] = (raw[g] ?: 0.0) + share
        }
        val strongest = raw.entries.sortedByDescending { it.value }.take(12)
        val total = strongest.sumOf { it.value }
        if (total <= 0.0) return emptyMap()
        return strongest.associate { it.key to (it.value / total) }
    }

    /**
     * Groups the listener's top artists into up to [maxClusters] deterministic taste clusters
     * using `0.60 * genreJaccard + 0.40 * cooccurrenceWeight`.
     * Works gracefully even when Wikidata genres are not cached yet (falls back to co-occurrence).
     */
    fun buildTasteClusters(
        profile: TasteProfile,
        displayNames: Map<String, String>,
        artistGenres: Map<String, Set<String>>,
        listening: Listening,
        recentEvents: List<PlayRecord>,
        maxClusters: Int = MAX_CLUSTERS,
    ): List<TasteCluster> {
        val topArtists = profile.artistWeights.entries
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
            .take(16)
        if (topArtists.isEmpty()) return emptyList()

        val keys = topArtists.map { it.key }
        val names = keys.map { displayNames[it] ?: it }
        val weights = topArtists.associate { it.key to it.value }

        // Precompute local co-occurrence adjacency between top artists.
        val cooc = HashMap<Pair<String, String>, Double>()
        val edges = LocalCooccurrenceGraph.edgesForArtists(names, listening, recentEvents, limit = 40)
        for (edge in edges) {
            val a = RecommendationEngine.primaryArtistKey(edge.seedArtist)
            val b = RecommendationEngine.primaryArtistKey(edge.targetName)
            if (a.isEmpty() || b.isEmpty() || a == b) continue
            cooc[a to b] = maxOf(cooc[a to b] ?: 0.0, edge.weight)
            cooc[b to a] = maxOf(cooc[b to a] ?: 0.0, edge.weight)
        }

        // Union-Find clustering for complete determinism.
        val parent = IntArray(keys.size) { it }
        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        for (i in keys.indices) {
            val gi = artistGenres[keys[i]].orEmpty()
            for (j in i + 1 until keys.size) {
                val gj = artistGenres[keys[j]].orEmpty()
                val gSim = genreJaccard(gi, gj)
                val cSim = cooc[keys[i] to keys[j]] ?: 0.0
                val combined = 0.60 * gSim + 0.40 * cSim
                if (combined >= CLUSTER_LINK_THRESHOLD) union(i, j)
            }
        }

        val groups = keys.indices.groupBy { find(it) }.values.toList()
        val rawClusters = groups.map { indices ->
            val memberKeys = indices.map { keys[it] }.toSet()
            val memberNames = indices
                .sortedByDescending { weights[keys[it]] ?: 0.0 }
                .map { displayNames[keys[it]] ?: keys[it] }
            val clusterWeight = indices.sumOf { weights[keys[it]] ?: 0.0 }
            val genreCounts = HashMap<String, Double>()
            for (idx in indices) {
                val w = weights[keys[idx]] ?: 0.0
                for (g in artistGenres[keys[idx]].orEmpty()) {
                    genreCounts[g] = (genreCounts[g] ?: 0.0) + w
                }
            }
            val topGenres = genreCounts.entries
                .sortedByDescending { it.value }
                .take(4)
                .map { it.key }
                .toSet()

            val seedPool = (
                listening.favourites.asSequence() +
                    recentEvents.asSequence().filter { !it.outcome.isSkip }.map { it.track } +
                    listening.playlists.asSequence().flatMap { it.tracks.asSequence() }
                )
                .filter {
                    it.hasPlaybackSource() &&
                        !listening.isHidden(it) &&
                        RecommendationEngine.primaryArtistKey(it.artist.name) in memberKeys
                }
                .distinctBy { it.provider to it.id }
                .take(6).toList()

            Triple(Triple(memberKeys, memberNames, topGenres), clusterWeight, seedPool)
        }.sortedByDescending { it.second }.take(maxClusters)

        val totalWeight = rawClusters.sumOf { it.second }.coerceAtLeast(1e-6)
        return rawClusters.mapIndexed { idx, (meta, weight, seeds) ->
            val (memberKeys, memberNames, topGenres) = meta
            val label = topGenres.firstOrNull()
                ?.replaceFirstChar { it.uppercase() }
                ?.let { "$it Mix" }
                ?: memberNames.firstOrNull()?.let { "$it Radio" }
                ?: "Daily Mix ${idx + 1}"
            TasteCluster(
                // Stable across reorderings of equally weighted clusters.
                id = "cluster_" + memberKeys.sorted().joinToString("|").hashCode().toString(36),
                label = label,
                artistKeys = memberKeys,
                artists = memberNames,
                genres = topGenres,
                weight = weight / totalWeight,
                seedTracks = seeds,
            )
        }
    }

    /** Identifies which cluster best matches a track by artist membership or genre overlap. */
    fun clusterBucketFor(
        track: Track,
        trackGenres: Set<String>,
        clusters: List<TasteCluster>,
    ): String {
        if (clusters.isEmpty()) return "general"
        val primary = RecommendationEngine.primaryArtistKey(track.artist.name)
        clusters.firstOrNull { primary in it.artistKeys }?.let { return it.id }
        if (trackGenres.isNotEmpty()) {
            val best = clusters
                .map { it to genreJaccard(trackGenres, it.genres) }
                .maxByOrNull { it.second }
            if (best != null && best.second > 0.0) return best.first.id
        }
        return "explore"
    }

    /**
     * Captures short-term session momentum from the latest active session (`sessionId`),
     * plus skip-velocity genre cooldowns so skipping 2 tracks of a genre immediately pivots.
     */
    fun buildSessionContext(
        recentEvents: List<PlayRecord>,
        artistGenres: Map<String, Set<String>>,
        listening: Listening,
        nowMs: Long,
        currentHour: Int,
        longTermGenres: Map<String, Double> = emptyMap(),
    ): SessionContext {
        val period = dayPeriodForHour(currentHour)
        if (listening.pauseHistory || recentEvents.isEmpty()) {
            return SessionContext(dayPeriod = period)
        }
        val windowStart = nowMs - SESSION_WINDOW_MS
        val activeEvents = recentEvents
            .filter { it.playedAtMs >= windowStart }
            .sortedByDescending { it.playedAtMs }
        if (activeEvents.isEmpty()) return SessionContext(dayPeriod = period)

        val latestSessionId = activeEvents.firstOrNull { it.sessionId > 0L }?.sessionId ?: 0L
        val sessionEvents = if (latestSessionId > 0L) {
            activeEvents.filter { it.sessionId == latestSessionId }
        } else activeEvents

        val positives = sessionEvents.filter { !it.outcome.isSkip }.take(5)
        val recentArtists = LinkedHashSet<String>()
        val rawGenres = LinkedHashMap<String, Double>()
        positives.forEachIndexed { idx, event ->
            val decay = SESSION_DECAY.pow(idx.toDouble())
            val primary = RecommendationEngine.primaryArtistKey(event.track.artist.name)
            if (primary.isNotEmpty()) recentArtists += primary
            for (g in artistGenres[primary].orEmpty()) {
                rawGenres[g] = (rawGenres[g] ?: 0.0) + decay
            }
        }
        val total = rawGenres.values.sum()
        val normGenres = if (total > 0.0) rawGenres.mapValues { it.value / total } else emptyMap()

        val skipGenres = LinkedHashMap<String, Int>()
        for (event in sessionEvents) {
            if (!event.outcome.isSkip) continue
            val primary = RecommendationEngine.primaryArtistKey(event.track.artist.name)
            for (g in artistGenres[primary].orEmpty()) {
                skipGenres[g] = (skipGenres[g] ?: 0) + 1
            }
        }

        val moodTags = if (positives.size >= 3) {
            normGenres.entries.filter { it.value >= 0.45 && (longTermGenres[it.key] ?: 0.0) < 0.15 }
                .mapTo(LinkedHashSet()) { it.key }
        } else emptySet()

        return SessionContext(
            sessionId = latestSessionId,
            recentGenres = normGenres,
            recentArtists = recentArtists,
            sessionSkipGenres = skipGenres,
            dayPeriod = period,
            temporaryMoodTags = moodTags,
            isTemporaryMoodShift = moodTags.isNotEmpty(),
        )
    }

    /**
     * Builds up to [maxMixes] Spotify-style Daily Mixes blending familiar cluster anchors
     * with ~30% graph-adjacent bridge tracks drawn from [candidates].
     */
    fun buildDailyMixes(
        clusters: List<TasteCluster>,
        candidates: List<GraphCandidate>,
        artistGenres: Map<String, Set<String>>,
        listening: Listening,
        maxMixes: Int = 3,
        tracksPerMix: Int = 10,
        rotation: RotationHistory = RotationHistory(),
        nowMs: Long = 0L,
        recentEvents: List<PlayRecord> = emptyList(),
    ): List<DailyMix> {
        if (clusters.isEmpty() || listening.pauseHistory) return emptyList()
        val used = hashSetOf<String>()
        val latest = recentEvents.filter { it.playedAtMs in (nowMs - TasteEngine.DAY_MS)..nowMs }
            .sortedBy { it.playedAtMs }.associateBy { it.track.dedupKey() }
        fun eligible(track: Track) = track.availability != Availability.MetadataOnly && track.hasPlaybackSource() &&
            !track.isCompilationSpam() && !listening.isHidden(track) && track.dedupKey() !in used &&
            latest[track.dedupKey()]?.outcome?.isSkip != true
        val mixes = ArrayList<DailyMix>(maxMixes)
        for (cluster in clusters.take(maxMixes)) {
            val anchors = cluster.seedTracks
                .filter(::eligible)
                .distinctBy(Track::dedupKey)
                .sortedBy { rotation.penalty(it, nowMs) + if (it.dedupKey() in latest) 2.0 else 0.0 }
            val anchorKeys = anchors.mapTo(HashSet()) { RecommendationEngine.trackKey(it) }

            val bridges = candidates
                .filter {
                    val key = RecommendationEngine.trackKey(it.track)
                    eligible(it.track) &&
                        key !in anchorKeys
                }
                .map { c ->
                    val pk = RecommendationEngine.primaryArtistKey(c.track.artist.name)
                    val gSim = genreJaccard(artistGenres[pk].orEmpty(), cluster.genres)
                    val inCluster = if (pk in cluster.artistKeys) 0.5 else 0.0
                    val seedMatch = if (c.seedLabel != null &&
                        RecommendationEngine.primaryArtistKey(c.seedLabel) in cluster.artistKeys
                    ) 0.7 else 0.0
                    c to (c.edgeWeight + gSim + inCluster + seedMatch - rotation.penalty(c.track, nowMs) * 0.25)
                }
                .filter { it.second >= 0.45 }
                .sortedByDescending { it.second }
                .map { it.first.track }
                .distinctBy { it.provider to it.id }

            // Interleave ~2 anchors per 1 bridge track for effortless, familiar-first mixes.
            val targetAnchors = (tracksPerMix * 7) / 10
            val selectedAnchors = anchors.take(targetAnchors)
            val selectedBridges = bridges.take(tracksPerMix - selectedAnchors.size)
            val combined = buildList {
                var ai = 0
                var bi = 0
                while (size < tracksPerMix && (ai < selectedAnchors.size || bi < selectedBridges.size)) {
                    repeat(2) { if (ai < selectedAnchors.size && size < tracksPerMix) add(selectedAnchors[ai++]) }
                    if (bi < selectedBridges.size && size < tracksPerMix) add(selectedBridges[bi++])
                }
            }.distinctBy(Track::dedupKey)

            if (combined.size < 2) continue
            used += combined.map(Track::dedupKey)
            val subtitle = cluster.artists.take(3).joinToString(", ")
            mixes += DailyMix(
                id = cluster.id,
                title = cluster.label,
                subtitle = subtitle,
                tracks = combined,
            )
        }
        return mixes
    }
}
