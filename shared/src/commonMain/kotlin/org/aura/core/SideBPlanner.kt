package org.aura.core

import kotlin.math.exp

enum class SideBSourceTab(val label: String) {
    Library("Library"),
    Recent("Recent"),
    Search("Search"),
}

enum class SideBConnection(val label: String) {
    Strong("Connected mix"),
    Partial("Short bridge"),
    Weak("Loose link"),
    Insufficient("Endpoints only"),
}

/**
 * Editable Side B mix travelling from [opener] to [closer].
 * Only measured metadata, graph edges, and (when history is active) local listening signals are used.
 * Never claims acoustic similarity, BPM, or musical key.
 */
data class SideBPlan(
    val opener: Track,
    val closer: Track,
    val tracks: List<Track>,
    val connection: SideBConnection,
    val note: String,
    val pathScore: Double,
    val sharedEdgeCount: Int,
    val targetSize: Int,
    val totalDurationMs: Long,
    val hasUnknownDuration: Boolean,
    val pausedHistory: Boolean,
    val usedOnlineEnrichment: Boolean = false,
) {
    val intermediates: List<Track>
        get() = if (tracks.size > 2) tracks.subList(1, tracks.lastIndex) else emptyList()

    fun withIntermediates(next: List<Track>): SideBPlan {
        val combined = listOf(opener) + next + listOf(closer)
        val duration = computeDuration(combined)
        return copy(
            tracks = combined,
            totalDurationMs = duration.first,
            hasUnknownDuration = duration.second,
        )
    }

    fun defaultPlaylistName(maxLen: Int = 60): String {
        val start = opener.title.trim().ifBlank { "Start" }.take(22).trim()
        val end = closer.title.trim().ifBlank { "End" }.take(22).trim()
        return "Side B: $start → $end".take(maxLen).trim()
    }

    companion object {
        internal fun computeDuration(tracks: List<Track>): Pair<Long, Boolean> {
            var total = 0L
            var unknown = false
            for (t in tracks) {
                if (t.durationMs > 0L) total += t.durationMs else unknown = true
            }
            return total to unknown
        }
    }
}

sealed interface SideBOutcome {
    data class Ready(val plan: SideBPlan) : SideBOutcome
    data class Rejected(val reason: String) : SideBOutcome
}

data class SideBState(
    val open: Boolean = false,
    val opener: Track? = null,
    val closer: Track? = null,
    val plan: SideBPlan? = null,
    val error: String? = null,
    val planning: Boolean = false,
    val enriching: Boolean = false,
    val sourceTab: SideBSourceTab = SideBSourceTab.Library,
    val searchQuery: String = "",
    val searchResults: List<Track> = emptyList(),
    val searching: Boolean = false,
)

/**
 * Deterministic planner that builds a Side B sequence from an exact [opener] to an exact [closer].
 *
 * Signals reused:
 * - Same artist or credited collaborator overlap
 * - Local co-occurrence edges (`TasteSnapshot.artistNeighbors`) when history is active
 * - Session transitions (`TasteSnapshot.trackTransitions`) when history is active
 * - Optional endpoint/graph edges (`graphEdges`, `similarArtistEdges`)
 * - Known genre/language tags (`TasteTagger` + optional cached Wikidata `artistGenres`)
 * - Bounded personal relevance & exposure rotation when history is active
 *
 * Never infers playback rights, never substitutes endpoints, and never claims BPM/key/acoustic data.
 */
object SideBPlanner {
    const val DEFAULT_TARGET = 10
    const val DEFAULT_BEAM_WIDTH = 10

    private val LOW_QUALITY_TAGS = Regex(
        """\b(slowed|reverb|nightcore|8d\s+audio|sped\s+up|ringtone|karaoke|reaction|podcast|full\s+album|1\s+hour|bass\s+boosted)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** Explains how active Shuffle or Repeat affects an explicit Side B queue without changing settings. */
    fun playbackNotice(playback: Playback): String? = when {
        playback.repeat == Repeat.One && playback.shuffle ->
            "Shuffle and Repeat One are on. Playback will loop the opener instead of playing this sequence."
        playback.repeat == Repeat.One ->
            "Repeat One is on. Playback will loop the opener instead of finishing at the closer."
        playback.repeat == Repeat.All && playback.shuffle ->
            "Shuffle and Repeat All are on. Songs will play in random order and repeat instead of finishing at the closer."
        playback.shuffle ->
            "Shuffle is on. Songs will play in random order instead of this sequence."
        playback.repeat == Repeat.All ->
            "Repeat All is on. Playback will loop this mix after the closer."
        else -> null
    }

    /**
     * Plans a Side B path using bounded beam search so a dead-end first step does not trap the mix.
     */
    fun plan(
        opener: Track,
        closer: Track,
        candidates: List<Track>,
        listening: Listening,
        snapshot: TasteSnapshot? = null,
        nowMs: Long = snapshot?.nowMs ?: 0L,
        artistGenres: Map<String, Set<String>> = emptyMap(),
        graphEdges: Map<String, Set<String>> = emptyMap(),
        similarArtistEdges: Map<String, Set<String>> = emptyMap(),
        targetSize: Int = DEFAULT_TARGET,
        beamWidth: Int = DEFAULT_BEAM_WIDTH,
        usedOnlineEnrichment: Boolean = false,
    ): SideBOutcome {
        val context = prepare(
            opener, closer, candidates, listening, snapshot, nowMs,
            artistGenres, graphEdges, similarArtistEdges, targetSize,
        ) ?: return rejectReason(opener, closer)
        if (context.error != null) return SideBOutcome.Rejected(context.error)

        val steps = (context.target - 2).coerceAtLeast(0)
        if (steps == 0 || context.pool.isEmpty()) {
            return SideBOutcome.Ready(context.finish(emptyList(), 0.0, usedOnlineEnrichment))
        }

        data class Beam(
            val path: List<Int>,
            val usedArtists: Map<String, Int>,
            val score: Double,
        )

        var beams = listOf(Beam(emptyList(), mapOf(context.openerArtist to 1), 0.0))
        var bestComplete: Beam = Beam(emptyList(), mapOf(context.openerArtist to 1), context.pairEdge(context.opener, context.closer))

        for (step in 0 until steps) {
            val progress = (step + 1.0) / (steps + 1.0)
            val expanded = ArrayList<Beam>(beams.size * minOf(context.pool.size, 24))
            for (beam in beams) {
                val lastTrack = if (beam.path.isEmpty()) context.opener else context.pool[beam.path.last()]
                val usedSet = beam.path.toHashSet()
                for (i in context.pool.indices) {
                    if (i in usedSet) continue
                    val next = context.pool[i]
                    val nextArtist = context.artistOf(next)
                    val gain = context.stepScore(lastTrack, next, progress, beam.usedArtists, nextArtist)
                    val updatedArtists = beam.usedArtists.toMutableMap()
                    if (nextArtist.isNotEmpty()) updatedArtists[nextArtist] = (updatedArtists[nextArtist] ?: 0) + 1
                    expanded += Beam(beam.path + i, updatedArtists, beam.score + gain)
                }
            }
            if (expanded.isEmpty()) break
            // Rank beams with a lookahead edge toward the closer so dead ends are pruned early.
            beams = expanded.sortedWith(
                compareByDescending<Beam> { b ->
                    val tail = context.pool[b.path.last()]
                    b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist)
                }.thenBy { b -> b.path.firstOrNull() ?: Int.MAX_VALUE }
            ).take(beamWidth.coerceAtLeast(1))

            val stepBest = beams.maxByOrNull { b ->
                val tail = context.pool[b.path.last()]
                b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist)
            }
            if (stepBest != null) {
                val closingScore = stepBest.score + context.closingBridgeBonus(
                    context.pool[stepBest.path.last()],
                    stepBest.usedArtists,
                    context.closerArtist,
                )
                // Prefer full-target mixes when supply permits; allow shorter only if nothing longer beats it clearly.
                val lengthBonus = (stepBest.path.size - bestComplete.path.size) * 0.25
                if (bestComplete.path.isEmpty() || closingScore + lengthBonus >= bestComplete.score) {
                    bestComplete = stepBest.copy(score = closingScore)
                }
            }
        }

        // Choose the highest-scoring beam of maximum achieved length (preferring targetSize).
        val chosen = beams.maxByOrNull { b ->
            val tail = context.pool[b.path.last()]
            b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist)
        }?.let { b ->
            val tail = context.pool[b.path.last()]
            b.copy(score = b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist))
        } ?: bestComplete

        val intermediates = chosen.path.map { context.pool[it] }
        return SideBOutcome.Ready(context.finish(intermediates, chosen.score, usedOnlineEnrichment))
    }

    /** Simple single-step greedy baseline used in tests to compare against bounded beam search. */
    fun planGreedy(
        opener: Track,
        closer: Track,
        candidates: List<Track>,
        listening: Listening,
        snapshot: TasteSnapshot? = null,
        nowMs: Long = snapshot?.nowMs ?: 0L,
        artistGenres: Map<String, Set<String>> = emptyMap(),
        graphEdges: Map<String, Set<String>> = emptyMap(),
        similarArtistEdges: Map<String, Set<String>> = emptyMap(),
        targetSize: Int = DEFAULT_TARGET,
    ): SideBOutcome {
        val context = prepare(
            opener, closer, candidates, listening, snapshot, nowMs,
            artistGenres, graphEdges, similarArtistEdges, targetSize,
        ) ?: return rejectReason(opener, closer)
        if (context.error != null) return SideBOutcome.Rejected(context.error)

        val steps = (context.target - 2).coerceAtLeast(0)
        val chosen = ArrayList<Int>(steps)
        val used = HashSet<Int>()
        val usedArtists = mutableMapOf(context.openerArtist to 1)
        var current = context.opener
        var total = 0.0
        for (step in 0 until steps) {
            val progress = (step + 1.0) / (steps + 1.0)
            var bestIdx = -1
            var bestGain = Double.NEGATIVE_INFINITY
            for (i in context.pool.indices) {
                if (i in used) continue
                val next = context.pool[i]
                val gain = context.stepScore(current, next, progress, usedArtists, context.artistOf(next))
                if (gain > bestGain) {
                    bestGain = gain
                    bestIdx = i
                }
            }
            if (bestIdx < 0) break
            used += bestIdx
            chosen += bestIdx
            current = context.pool[bestIdx]
            val artist = context.artistOf(current)
            if (artist.isNotEmpty()) usedArtists[artist] = (usedArtists[artist] ?: 0) + 1
            total += bestGain
        }
        val tail = if (chosen.isEmpty()) context.opener else context.pool[chosen.last()]
        total += context.closingBridgeBonus(tail, usedArtists, context.closerArtist)
        return SideBOutcome.Ready(context.finish(chosen.map { context.pool[it] }, total, usedOnlineEnrichment = false))
    }

    private fun rejectReason(opener: Track, closer: Track): SideBOutcome.Rejected = when {
        !opener.hasPlaybackSource() -> SideBOutcome.Rejected("The opening track cannot be played directly.")
        !closer.hasPlaybackSource() -> SideBOutcome.Rejected("The closing track cannot be played directly.")
        else -> SideBOutcome.Rejected("Choose a different closing track for Side B.")
    }

    private class Context(
        val opener: Track,
        val closer: Track,
        val pool: List<Track>,
        val target: Int,
        val pausedHistory: Boolean,
        val snapshot: TasteSnapshot?,
        val nowMs: Long,
        val artistGenres: Map<String, Set<String>>,
        val graphEdges: Map<String, Set<String>>,
        val similarArtistEdges: Map<String, Set<String>>,
        val error: String? = null,
    ) {
        private val tagsCache = HashMap<String, TrackTags>()
        private val artistCache = HashMap<String, String>()
        private val tokensCache = HashMap<String, Set<String>>()
        private val keyCache = HashMap<String, String>()

        val openerArtist = artistOf(opener)
        val closerArtist = artistOf(closer)

        fun keyOf(track: Track): String =
            keyCache.getOrPut(track.provider + ":" + track.id) { RecommendationEngine.trackKey(track) }

        fun artistOf(track: Track): String =
            artistCache.getOrPut(track.artist.name) { RecommendationEngine.primaryArtistKey(track.artist.name) }

        fun tokensOf(track: Track): Set<String> =
            tokensCache.getOrPut(track.artist.name) { RecommendationEngine.splitArtistTokens(track.artist.name).toSet() }

        fun tagsOf(track: Track): TrackTags =
            tagsCache.getOrPut(track.provider + ":" + track.id) { TasteTagger.tagsFor(track) }

        /** Measured non-personal compatibility between two tracks (0.0 means no known link). */
        fun pairEdge(a: Track, b: Track): Double {
            val meaningful = meaningfulEdge(a, b)
            val langsA = tagsOf(a).languages - MusicLanguage.Other
            val langsB = tagsOf(b).languages - MusicLanguage.Other
            val sharedNonDefaultLang = langsA.any { it != MusicLanguage.English && it in langsB }
            val langBonus = when {
                sharedNonDefaultLang -> 0.45
                meaningful > 0.0 && langsA.any { it in langsB } -> 0.15
                else -> 0.0
            }
            return meaningful + langBonus
        }

        /** Connection strength excluding bare default-language overlap, for honest edge counting. */
        fun meaningfulEdge(a: Track, b: Track): Double {
            val artistA = artistOf(a)
            val artistB = artistOf(b)
            val tokensA = tokensOf(a)
            val tokensB = tokensOf(b)
            var score = 0.0

            // 1. Direct artist / collaborator match (kept moderate so artist runs don't dominate).
            if (artistA.isNotEmpty() && artistA == artistB) score += 0.9
            else if (tokensA.any { it in tokensB }) score += 1.05

            // 2. Explicit graph edges (e.g., related tracks fetched for endpoints).
            val keyA = keyOf(a)
            val keyB = keyOf(b)
            if (keyB in graphEdges[keyA].orEmpty() || keyA in graphEdges[keyB].orEmpty()) score += 1.3

            // 3. Cached external similar-artist edges.
            if (artistB in similarArtistEdges[artistA].orEmpty() || artistA in similarArtistEdges[artistB].orEmpty()) {
                score += 1.15
            }

            // 4. Local co-occurrence & session transitions (suppressed when Pause History is on).
            if (!pausedHistory && snapshot != null) {
                score += snapshot.artistNeighborScore(a.artist.name, b.artist.name) * 1.1
                score += snapshot.transitionBetween(a, b) * 1.25
            }

            // 5. Known metadata tag similarity (TasteTagger + cached Wikidata genres).
            val genresA = tagsOf(a).genres - MusicGenre.World
            val genresB = tagsOf(b).genres - MusicGenre.World
            if (genresA.isNotEmpty() && genresB.isNotEmpty()) {
                val shared = genresA.count { it in genresB }
                if (shared > 0) score += (shared.toDouble() / (genresA.size + genresB.size - shared)) * 1.4
            }
            val wikiA = artistGenres[artistA].orEmpty()
            val wikiB = artistGenres[artistB].orEmpty()
            if (wikiA.isNotEmpty() && wikiB.isNotEmpty()) {
                score += TasteProfileV3.genreJaccard(wikiA, wikiB) * 1.3
            }

            return score
        }

        fun closingBridgeBonus(last: Track, usedArtists: Map<String, Int>, closerArtist: String): Double {
            var score = pairEdge(last, closer) * 1.35
            if (closerArtist.isNotEmpty() && artistOf(last) == closerArtist) score -= 1.2
            return score
        }

        fun stepScore(
            prev: Track,
            next: Track,
            progress: Double,
            usedArtists: Map<String, Int>,
            nextArtist: String,
        ): Double {
            val adj = pairEdge(prev, next)
            val toOpener = pairEdge(opener, next)
            val toCloser = pairEdge(next, closer)
            val blend = (1.0 - progress) * toOpener + progress * toCloser
            val bridge = if (toOpener > 0.0 && toCloser > 0.0) 0.6 else 0.0

            // Personal relevance, novelty and exposure apply only when history is active.
            var personal = 0.0
            var exposure = 0.0
            if (!pausedHistory && snapshot != null) {
                val rawAff = snapshot.artistAffinity(next.artist.name)
                if (rawAff > 0.0) personal += 0.45 * (1.0 - exp(-rawAff / 3.0))
                personal += snapshot.genreMatch(next, tagsOf(next)) * 0.25
                personal += snapshot.languageMatch(next, tagsOf(next)) * 0.15
                if (snapshot.signal(next) == null && !snapshot.isKnownArtist(next)) personal += 0.2
                exposure = snapshot.rotation.penalty(next, nowMs) * 0.25
            }

            val prevArtist = artistOf(prev)
            val priorCount = if (nextArtist.isEmpty()) 0 else usedArtists[nextArtist] ?: 0
            val runPenalty = when {
                nextArtist.isNotEmpty() && nextArtist == prevArtist -> 2.4
                priorCount > 0 -> priorCount * 0.85
                else -> 0.0
            }

            return adj * 1.15 + blend * 0.85 + bridge + personal - exposure - runPenalty
        }

        fun finish(intermediates: List<Track>, pathScore: Double, usedOnlineEnrichment: Boolean): SideBPlan {
            val tracks = listOf(opener) + intermediates + listOf(closer)
            val (durationMs, unknownDuration) = SideBPlan.computeDuration(tracks)
            var sharedEdges = 0
            for (i in 0 until tracks.lastIndex) {
                if (meaningfulEdge(tracks[i], tracks[i + 1]) > 0.0) sharedEdges++
            }
            val totalEdges = (tracks.size - 1).coerceAtLeast(1)
            val ratio = sharedEdges.toDouble() / totalEdges
            val (connection, note) = when {
                tracks.size == 2 && sharedEdges == 0 ->
                    SideBConnection.Insufficient to "No playable bridge tracks found. Play both tracks back to back or choose another destination."
                tracks.size == 2 ->
                    SideBConnection.Partial to "No intermediate tracks were available, so only your two chosen songs are included."
                sharedEdges == 0 ->
                    SideBConnection.Weak to "No strong metadata or graph connection found between these songs. Review the order or pick another ending track."
                tracks.size < target && ratio >= 0.5 ->
                    SideBConnection.Partial to "Built a shorter ${tracks.size}-track mix from available songs using shared artists, tags, or graph links."
                ratio >= 0.65 ->
                    SideBConnection.Strong to if (pausedHistory) {
                        "Built using shared artists, tags, and available graph links. History is paused."
                    } else {
                        "Built using shared artists, tags, graph links, and your local listening patterns."
                    }
                ratio >= 0.35 ->
                    SideBConnection.Partial to "Some transitions have limited shared metadata. Edit any middle track before playing."
                else ->
                    SideBConnection.Weak to "Few shared links between these two songs. You can remove or reorder tracks, or pick a closer ending."
            }
            return SideBPlan(
                opener = opener,
                closer = closer,
                tracks = tracks,
                connection = connection,
                note = note,
                pathScore = pathScore,
                sharedEdgeCount = sharedEdges,
                targetSize = target,
                totalDurationMs = durationMs,
                hasUnknownDuration = unknownDuration,
                pausedHistory = pausedHistory,
                usedOnlineEnrichment = usedOnlineEnrichment,
            )
        }
    }

    private fun prepare(
        opener: Track,
        closer: Track,
        candidates: List<Track>,
        listening: Listening,
        snapshot: TasteSnapshot?,
        nowMs: Long,
        artistGenres: Map<String, Set<String>>,
        graphEdges: Map<String, Set<String>>,
        similarArtistEdges: Map<String, Set<String>>,
        targetSize: Int,
    ): Context? {
        if (!opener.hasPlaybackSource() || !closer.hasPlaybackSource()) return null
        val openerRec = DiscoveryRotation.recording(opener)
        val closerRec = DiscoveryRotation.recording(closer)
        if (opener.sameAs(closer) || openerRec == closerRec) return null

        val paused = listening.pauseHistory
        val seen = hashSetOf(openerRec, closerRec)
        val seenIds = hashSetOf(RecommendationEngine.trackKey(opener), RecommendationEngine.trackKey(closer))
        val pool = ArrayList<Track>()
        for (track in candidates) {
            if (!track.hasPlaybackSource()) continue
            if (track.availability != Availability.Stream && track.provider != "Device") continue
            if (listening.isHidden(track)) continue
            if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) continue
            if (!paused && snapshot?.coolingDown(track) == true) continue
            val idKey = RecommendationEngine.trackKey(track)
            val recKey = DiscoveryRotation.recording(track)
            if (!seenIds.add(idKey) || !seen.add(recKey)) continue
            pool += track
        }
        return Context(
            opener = opener,
            closer = closer,
            pool = pool,
            target = targetSize.coerceAtLeast(2),
            pausedHistory = paused,
            snapshot = if (paused) null else snapshot,
            nowMs = nowMs,
            artistGenres = artistGenres,
            graphEdges = graphEdges,
            similarArtistEdges = similarArtistEdges,
        )
    }
}
