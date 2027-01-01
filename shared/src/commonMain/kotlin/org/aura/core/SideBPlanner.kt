package org.aura.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.PI

@Serializable enum class SideBDuration(val label: String, val minutes: Int) {
    M15("15 min", 15),
    M30("30 min", 30),
    M45("45 min", 45),
    M60("60 min", 60),
    M90("90 min", 90),
}

@Serializable enum class SideBEnergyCurve(val label: String) {
    Steady("Steady"),
    Rising("Rising"),
    Falling("Falling"),
    Wave("Wave"),
}

@Serializable enum class SideBFamiliarity(val label: String) {
    Familiar("Familiar"),
    Balanced("Balanced"),
    Discovery("Discovery"),
}

@Serializable enum class SideBLanguageScope(val label: String) {
    Any("Any language"),
    Preferred("Preferred"),
}

@Serializable enum class SideBAvailability(val label: String) {
    Online("Online"),
    DownloadedOnly("Offline only"),
}

@Serializable enum class SideBDirection(val label: String) {
    Smooth("Smooth"),
    Adventurous("Adventurous"),
}

/** User-controlled Side B 2.0 mixtape parameters. */
@Serializable
data class SideBOptions(
    val duration: SideBDuration? = null,
    val energyCurve: SideBEnergyCurve = SideBEnergyCurve.Steady,
    val familiarity: SideBFamiliarity = SideBFamiliarity.Balanced,
    val language: SideBLanguageScope = SideBLanguageScope.Any,
    val availability: SideBAvailability = SideBAvailability.Online,
    val direction: SideBDirection = SideBDirection.Smooth,
) {
    fun targetEnergy(progress: Double): Double = when (energyCurve) {
        SideBEnergyCurve.Steady -> 0.55
        SideBEnergyCurve.Rising -> (0.25 + 0.65 * progress).coerceIn(0.0, 1.0)
        SideBEnergyCurve.Falling -> (0.90 - 0.65 * progress).coerceIn(0.0, 1.0)
        SideBEnergyCurve.Wave -> (0.55 + 0.30 * sin(progress * 2.0 * PI)).coerceIn(0.0, 1.0)
    }

    fun targetTrackCount(defaultCount: Int): Int {
        val mins = duration?.minutes ?: return defaultCount
        return ((mins * 60_000L) / 210_000L).toInt().coerceIn(4, 28)
    }
}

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
    val reasons: Map<String, String> = emptyMap(),
    val acousticMatchCount: Int = 0,
    val options: SideBOptions = SideBOptions(),
) {
    val intermediates: List<Track>
        get() = if (tracks.size > 2) tracks.subList(1, tracks.lastIndex) else emptyList()

    fun reasonFor(track: Track): String =
        reasons[DiscoveryRotation.recording(track)]
            ?: "Chosen to fit between the surrounding tracks."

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
        return "Mix: $start → $end".take(maxLen).trim()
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

sealed interface SideBSwapResult {
    data class Replaced(val plan: SideBPlan, val previous: Track, val replacement: Track) : SideBSwapResult
    data class Unavailable(val message: String) : SideBSwapResult
}

/** Single-step session-local undo snapshot for Side B swaps and refreshes. */
data class SideBUndo(
    val plan: SideBPlan,
    val keptKeys: Set<String>,
    val manualKeys: Set<String>,
    val excludedRecordings: Set<String>,
)

data class SideBState(
    val open: Boolean = false,
    val opener: Track? = null,
    val closer: Track? = null,
    val plan: SideBPlan? = null,
    val error: String? = null,
    val notice: String? = null,
    val planning: Boolean = false,
    val enriching: Boolean = false,
    val refreshing: Boolean = false,
    val sourceTab: SideBSourceTab = SideBSourceTab.Library,
    val searchQuery: String = "",
    val searchResults: List<Track> = emptyList(),
    val searching: Boolean = false,
    val keptKeys: Set<String> = emptySet(),
    val manualKeys: Set<String> = emptySet(),
    val excludedRecordings: Set<String> = emptySet(),
    val undo: SideBUndo? = null,
    val expandedWhyKey: String? = null,
    val revision: Long = 0L,
    val options: SideBOptions = SideBOptions(),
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
        options: SideBOptions = SideBOptions(),
        acoustic: Map<String, AcousticProfile> = emptyMap(),
        isOfflineAvailable: (Track) -> Boolean = { true },
    ): SideBOutcome {
        val goal = options.duration?.minutes?.times(60_000L)
        val context = prepare(
            opener, closer, candidates, listening, snapshot, nowMs,
            artistGenres, graphEdges, similarArtistEdges, targetSize,
            options, acoustic, isOfflineAvailable,
        ) ?: return rejectReason(opener, closer)
        if (context.error != null) return SideBOutcome.Rejected(context.error)

        // Estimate only from the bounded, playable pool. Online or excluded tracks must
        // not determine the search depth of a downloaded-only mix.
        val lengths = if (goal == null) emptyList() else context.pool.map { it.durationMs }.filter { it > 0 }.sorted()
        val typical = lengths.getOrNull(lengths.size / 2)?.coerceIn(60_000L, 600_000L) ?: 210_000L
        fun length(t: Track) = t.durationMs.takeIf { it > 0 } ?: typical
        val ends = length(opener) + length(closer)
        val steps = when {
            goal == null -> context.target - 2
            goal <= ends -> 0
            else -> ((goal - ends + typical / 2) / typical).coerceIn(1L, 58L).toInt()
        }
        if (steps == 0 || context.pool.isEmpty()) {
            return SideBOutcome.Ready(context.finish(emptyList(), 0.0, usedOnlineEnrichment, plannedCount = steps + 2))
        }

        data class Beam(
            val path: List<Int>,
            val usedArtists: Map<String, Int>,
            val score: Double,
            val elapsed: Long = ends,
        )

        var beams = listOf(Beam(emptyList(), mapOf(context.openerArtist to 1), 0.0))
        var bestComplete: Beam = Beam(emptyList(), mapOf(context.openerArtist to 1), context.pairEdge(context.opener, context.closer))

        var nearest = bestComplete
        var distance = kotlin.math.abs((goal ?: ends) - ends)
        val searchSteps = if (goal == null) steps else (steps + 5).coerceAtMost(58)
        for (step in 0 until searchSteps) {
            val progress = (step + 1.0) / (steps + 1.0)
            val expanded = ArrayList<Beam>(beams.size * minOf(context.pool.size, 24))
            for (beam in beams) {
                val lastTrack = if (beam.path.isEmpty()) context.opener else context.pool[beam.path.last()]
                val usedSet = beam.path.toHashSet()
                for (i in context.pool.indices) {
                    if (i in usedSet) continue
                    val next = context.pool[i]
                    val nextArtist = context.artistOf(next)
                    val elapsed = beam.elapsed + length(next)
                    val position = if (goal == null) progress else
                        ((elapsed - length(closer)).toDouble() / goal).coerceIn(0.0, 1.0)
                    val gain = context.stepScore(lastTrack, next, position, beam.usedArtists, nextArtist)
                    val updatedArtists = beam.usedArtists.toMutableMap()
                    if (nextArtist.isNotEmpty()) updatedArtists[nextArtist] = (updatedArtists[nextArtist] ?: 0) + 1
                    val nextBeam = Beam(beam.path + i, updatedArtists, beam.score + gain, elapsed)
                    if (goal != null) {
                        val delta = kotlin.math.abs(goal - elapsed)
                        val score = nextBeam.score + context.closingBridgeBonus(next, updatedArtists, context.closerArtist)
                        if (delta < distance || (delta == distance && score > nearest.score)) {
                            distance = delta
                            nearest = nextBeam.copy(score = score)
                        }
                        if (elapsed >= goal) continue
                    }
                    expanded += nextBeam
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
        val chosen = if (goal != null) nearest else beams.maxByOrNull { b ->
            val tail = context.pool[b.path.last()]
            b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist)
        }?.let { b ->
            val tail = context.pool[b.path.last()]
            b.copy(score = b.score + context.closingBridgeBonus(tail, b.usedArtists, context.closerArtist))
        } ?: bestComplete

        val intermediates = chosen.path.map { context.pool[it] }
        return SideBOutcome.Ready(context.finish(intermediates, chosen.score, usedOnlineEnrichment, plannedCount = steps + 2))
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

    /** Recompute explanations for the new neighbours without rescanning the library on a UI edit. */
    fun edited(
        plan: SideBPlan, mids: List<Track>, saved: Listening, snapshot: TasteSnapshot?, nowMs: Long,
        genres: Map<String, Set<String>>, graph: Map<String, Set<String>>, similar: Map<String, Set<String>>,
    ): SideBPlan {
        val context = prepare(plan.opener, plan.closer, emptyList(), saved.copy(playlists = emptyList()), snapshot, nowMs,
            genres, graph, similar, plan.targetSize) ?: return plan
        return context.finish(mids, 0.0, plan.usedOnlineEnrichment, saved)
    }

    /**
     * Replaces exactly one intermediate track at [intermediateIndex] with the best valid candidate
     * that fits both neighbours. Never modifies global preferences or dislikes.
     */
    fun swapOne(
        plan: SideBPlan,
        intermediateIndex: Int,
        candidates: List<Track>,
        listening: Listening,
        snapshot: TasteSnapshot? = null,
        nowMs: Long = snapshot?.nowMs ?: 0L,
        artistGenres: Map<String, Set<String>> = emptyMap(),
        graphEdges: Map<String, Set<String>> = emptyMap(),
        similarArtistEdges: Map<String, Set<String>> = emptyMap(),
        excludedRecordings: Set<String> = emptySet(),
        acoustic: Map<String, AcousticProfile> = emptyMap(),
        isOfflineAvailable: (Track) -> Boolean = { true },
    ): SideBSwapResult {
        val mids = plan.intermediates
        if (intermediateIndex !in mids.indices) {
            return SideBSwapResult.Unavailable("That slot cannot be swapped.")
        }
        val context = prepare(
            plan.opener, plan.closer, candidates, listening, snapshot, nowMs,
            artistGenres, graphEdges, similarArtistEdges, plan.targetSize,
            plan.options, acoustic, isOfflineAvailable,
        ) ?: return SideBSwapResult.Unavailable("No eligible replacement is available right now.")

        val previous = mids[intermediateIndex]
        val left = plan.tracks[intermediateIndex]
        val right = plan.tracks[intermediateIndex + 2]
        val occupied = plan.tracks.mapTo(HashSet(), DiscoveryRotation::recording)
        val blocked = occupied + excludedRecordings + DiscoveryRotation.recording(previous)
        val otherArtists = HashMap<String, Int>()
        plan.tracks.forEachIndexed { idx, track ->
            if (idx == intermediateIndex + 1) return@forEachIndexed
            val a = context.artistOf(track)
            if (a.isNotEmpty()) otherArtists[a] = (otherArtists[a] ?: 0) + 1
        }
        val progress = (intermediateIndex + 1.0) / (mids.size + 1.0)
        var best: Track? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (cand in context.pool) {
            if (DiscoveryRotation.recording(cand) in blocked) continue
            val candArtist = context.artistOf(cand)
            val adjLeft = context.pairEdge(left, cand)
            val adjRight = context.pairEdge(cand, right)
            val blend = (1.0 - progress) * context.pairEdge(plan.opener, cand) +
                progress * context.pairEdge(cand, plan.closer)
            val personal = context.personalBonus(cand) - context.exposurePenalty(cand)
            val prevArtist = context.artistOf(left)
            val nextArtist = context.artistOf(right)
            val priorCount = if (candArtist.isEmpty()) 0 else otherArtists[candArtist] ?: 0
            val runPenalty = when {
                candArtist.isNotEmpty() && (candArtist == prevArtist || candArtist == nextArtist) -> 2.4
                priorCount > 0 -> priorCount * 0.85
                else -> 0.0
            }
            val score = (adjLeft + adjRight) * 1.15 + blend * 0.5 + personal - runPenalty
            if (score > bestScore) {
                bestScore = score
                best = cand
            }
        }
        val replacement = best
            ?: return SideBSwapResult.Unavailable("No other matching song is available for this slot right now.")
        val nextMids = mids.toMutableList().apply { set(intermediateIndex, replacement) }
        val updated = context.finish(nextMids, plan.pathScore, plan.usedOnlineEnrichment, listening)
        return SideBSwapResult.Replaced(updated, previous, replacement)
    }

    /**
     * Re-plans only unlocked intermediate positions, preserving exact endpoints and every
     * intermediate index in [lockedIntermediateIndices] (kept, manually edited, or already played/playing).
     */
    fun refreshRemaining(
        plan: SideBPlan,
        lockedIntermediateIndices: Set<Int>,
        candidates: List<Track>,
        listening: Listening,
        snapshot: TasteSnapshot? = null,
        nowMs: Long = snapshot?.nowMs ?: 0L,
        artistGenres: Map<String, Set<String>> = emptyMap(),
        graphEdges: Map<String, Set<String>> = emptyMap(),
        similarArtistEdges: Map<String, Set<String>> = emptyMap(),
        excludedRecordings: Set<String> = emptySet(),
        acoustic: Map<String, AcousticProfile> = emptyMap(),
        isOfflineAvailable: (Track) -> Boolean = { true },
    ): SideBPlan {
        val mids = plan.intermediates
        if (mids.isEmpty()) return plan
        val context = prepare(
            plan.opener, plan.closer, candidates, listening, snapshot, nowMs,
            artistGenres, graphEdges, similarArtistEdges, plan.targetSize,
            plan.options, acoustic, isOfflineAvailable,
        ) ?: return plan

        val result = mids.toMutableList()
        val lockedRecs = HashSet<String>()
        lockedRecs += DiscoveryRotation.recording(plan.opener)
        lockedRecs += DiscoveryRotation.recording(plan.closer)
        val usedArtists = HashMap<String, Int>()
        fun bump(track: Track) {
            val a = context.artistOf(track)
            if (a.isNotEmpty()) usedArtists[a] = (usedArtists[a] ?: 0) + 1
        }
        bump(plan.opener)
        bump(plan.closer)
        for (idx in mids.indices) {
            if (idx in lockedIntermediateIndices) {
                lockedRecs += DiscoveryRotation.recording(mids[idx])
                bump(mids[idx])
            }
        }
        val usedRecs = HashSet(lockedRecs)
        val previousUnlocked = mids.indices.filter { it !in lockedIntermediateIndices }
            .mapTo(HashSet()) { DiscoveryRotation.recording(mids[it]) }

        // Track previous candidate choices as a soft penalty so Refresh actually refreshes when alternatives exist.
        var replacedAny = false
        for (idx in mids.indices) {
            if (idx in lockedIntermediateIndices) continue
            val original = DiscoveryRotation.recording(mids[idx])
            val left = if (idx == 0) plan.opener else result[idx - 1]
            val nextLockedIdx = ((idx + 1) until mids.size).firstOrNull { it in lockedIntermediateIndices }
            val rightAnchor = if (nextLockedIdx != null) mids[nextLockedIdx] else plan.closer
            val progress = (idx + 1.0) / (mids.size + 1.0)
            var best: Track? = null
            var bestScore = Double.NEGATIVE_INFINITY
            for (cand in context.pool) {
                val rec = DiscoveryRotation.recording(cand)
                // Reserve each untouched slot's original so a sparse refresh cannot duplicate it.
                if (rec in usedRecs || rec in excludedRecordings ||
                    (rec in previousUnlocked && rec != original)) continue
                val candArtist = context.artistOf(cand)
                val gain = context.stepScore(left, cand, progress, usedArtists, candArtist) +
                    context.pairEdge(cand, rightAnchor) * 0.55 -
                    if (rec in previousUnlocked) 1.25 else 0.0
                if (gain > bestScore) {
                    bestScore = gain
                    best = cand
                }
            }
            val pick = best ?: result[idx]
            val pickRec = DiscoveryRotation.recording(pick)
            if (pickRec != DiscoveryRotation.recording(result[idx])) replacedAny = true
            result[idx] = pick
            usedRecs += pickRec
            bump(pick)
        }
        return if (!replacedAny) plan else context.finish(result, plan.pathScore, plan.usedOnlineEnrichment, listening)
    }

    private fun rejectReason(opener: Track, closer: Track): SideBOutcome.Rejected = when {
        !opener.hasPlaybackSource() -> SideBOutcome.Rejected("The opening track cannot be played directly.")
        !closer.hasPlaybackSource() -> SideBOutcome.Rejected("The closing track cannot be played directly.")
        else -> SideBOutcome.Rejected("Choose a different closing track for Mix Builder.")
    }

    private class Context(
        val opener: Track,
        val closer: Track,
        val pool: List<Track>,
        val target: Int,
        val pausedHistory: Boolean,
        val snapshot: TasteSnapshot?,
        val nowMs: Long,
        val adventure: AdventureLevel,
        val playlistArtistKeys: Set<String>,
        val artistGenres: Map<String, Set<String>>,
        val graphEdges: Map<String, Set<String>>,
        val similarArtistEdges: Map<String, Set<String>>,
        val options: SideBOptions = SideBOptions(),
        val acoustic: Map<String, AcousticProfile> = emptyMap(),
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
        fun acousticOf(track: Track): AcousticProfile? = acoustic[downloadKey(track)]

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
            val aa = acousticOf(a)
            val ab = acousticOf(b)
            val acousticBonus = if (aa != null && ab != null) AcousticAnalyzer.transition(aa, ab).score * 1.4 else 0.0
            return meaningful + langBonus + acousticBonus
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

        fun personalBonus(next: Track): Double {
            var personal = 0.0
            val known = !pausedHistory && snapshot != null && (snapshot.signal(next) != null || snapshot.isKnownArtist(next))
            if (!pausedHistory && snapshot != null) {
                val rawAff = snapshot.artistAffinity(next.artist.name)
                if (rawAff > 0.0) {
                    val famBoost = when (options.familiarity) {
                        SideBFamiliarity.Familiar -> 1.35
                        SideBFamiliarity.Balanced -> 0.35 + adventure.familiarityBias * 0.35
                        SideBFamiliarity.Discovery -> -0.35
                    }
                    personal += famBoost * (1.0 - exp(-rawAff / 3.0))
                }
                personal += snapshot.genreMatch(next, tagsOf(next)) * 0.25
                personal += snapshot.languageMatch(next, tagsOf(next)) * 0.15
            }
            if (!known) {
                personal += when (options.familiarity) {
                    SideBFamiliarity.Familiar -> -0.55
                    SideBFamiliarity.Balanced -> 0.1 + adventure.discoveryShare * 0.45
                    SideBFamiliarity.Discovery -> 1.25
                }
            }
            return personal
        }

        fun exposurePenalty(next: Track): Double {
            if (pausedHistory || snapshot == null) return 0.0
            return snapshot.rotation.penalty(next, nowMs) * 0.25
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

            val personal = personalBonus(next)
            val exposure = exposurePenalty(next)

            val prevArtist = artistOf(prev)
            val priorCount = if (nextArtist.isEmpty()) 0 else usedArtists[nextArtist] ?: 0
            val adjWeight = if (options.direction == SideBDirection.Smooth) 1.35 else 0.75
            val divWeight = if (options.direction == SideBDirection.Adventurous) 1.4 else 1.0
            val runPenalty = when {
                nextArtist.isNotEmpty() && nextArtist == prevArtist -> 2.4 * divWeight
                priorCount > 0 -> priorCount * 0.85 * divWeight
                else -> 0.0
            }
            val energyScore = acousticOf(next)?.let { prof ->
                (1.0 - abs(prof.energy - options.targetEnergy(progress)) * 1.8) * 1.1
            } ?: 0.0

            return adj * adjWeight + blend * 0.85 + bridge + personal + energyScore - exposure - runPenalty
        }

        private fun explain(prev: Track, track: Track, next: Track): String {
            val parts = ArrayList<String>(2)
            val trackArtist = artistOf(track)
            val trackTokens = tokensOf(track)
            val prevArtist = artistOf(prev)
            val nextArtist = artistOf(next)
            val closerGenres = tagsOf(closer).genres - MusicGenre.World
            val openerGenres = tagsOf(opener).genres - MusicGenre.World
            val trackGenres = tagsOf(track).genres - MusicGenre.World
            val trackWiki = artistGenres[trackArtist].orEmpty()
            val prevWiki = artistGenres[prevArtist].orEmpty()
            val nextWiki = artistGenres[nextArtist].orEmpty()
            val key = keyOf(track)

            val aa = acousticOf(prev)
            val ab = acousticOf(track)
            if (aa != null && ab != null) {
                val tr = AcousticAnalyzer.transition(aa, ab)
                if (tr.bpmCompatible) parts += "Matched tempo (${aa.bpm.toInt()}→${ab.bpm.toInt()} BPM, measured)"
                else if (tr.keyCompatible && aa.keyLabel != null && ab.keyLabel != null) {
                    parts += "Compatible key (${aa.keyLabel}→${ab.keyLabel}, measured)"
                }
            }
            when {
                parts.isNotEmpty() -> Unit
                trackArtist.isNotEmpty() && trackArtist == prevArtist ->
                    parts += "Same artist as ${prev.title}"
                trackTokens.any { it in tokensOf(prev) } ->
                    parts += "Shares a credited artist with ${prev.title}"
                key in graphEdges[keyOf(prev)].orEmpty() || keyOf(prev) in graphEdges[key].orEmpty() ->
                    parts += "Linked directly to ${prev.title}"
                trackArtist in similarArtistEdges[prevArtist].orEmpty() || prevArtist in similarArtistEdges[trackArtist].orEmpty() ->
                    parts += "Similar artist link from ${prev.artist.name}"
                !pausedHistory && snapshot != null && snapshot.transitionBetween(prev, track) > 0.0 ->
                    parts += "Follows ${prev.artist.name} in your local listening"
                else -> {
                    val sharedPrev = trackGenres.intersect(tagsOf(prev).genres - MusicGenre.World).firstOrNull()
                    val sharedPrevWiki = trackWiki.intersect(prevWiki).firstOrNull()
                    when {
                        sharedPrev != null -> parts += "Shares ${sharedPrev.label.lowercase()} with ${prev.title}"
                        sharedPrevWiki != null -> parts += "Shares ${sharedPrevWiki.lowercase()} with ${prev.artist.name}"
                    }
                }
            }

            if (parts.size < 2) {
                val sharedCloser = trackGenres.intersect(closerGenres).firstOrNull()
                val sharedCloserWiki = trackWiki.intersect(artistGenres[closerArtist].orEmpty()).firstOrNull()
                val sharedNextWiki = trackWiki.intersect(nextWiki).firstOrNull()
                when {
                    key in graphEdges[keyOf(closer)].orEmpty() || keyOf(closer) in graphEdges[key].orEmpty() ->
                        parts += "Linked directly to ${closer.title}"
                    sharedCloser != null ->
                        parts += "Shares ${sharedCloser.label.lowercase()} with the destination"
                    sharedCloserWiki != null ->
                        parts += "Shares ${sharedCloserWiki.lowercase()} with ${closer.artist.name}"
                    sharedNextWiki != null ->
                        parts += "Bridges toward ${next.artist.name}"
                    trackArtist in playlistArtistKeys ->
                        parts += "Artist appears in your saved playlists"
                    trackGenres.intersect(openerGenres).firstOrNull() != null ->
                        parts += "Shares ${trackGenres.intersect(openerGenres).first().label.lowercase()} with the opener"
                    !pausedHistory && snapshot != null && snapshot.signal(track) == null && !snapshot.isKnownArtist(track) ->
                        parts += "Unfamiliar artist matching your ${adventure.label.lowercase()} setting"
                }
            }

            return if (parts.isEmpty()) "Selected to fill the gap with minimal artist repetition."
            else parts.joinToString(" · ")
        }

        fun finish(
            intermediates: List<Track>,
            pathScore: Double,
            usedOnlineEnrichment: Boolean,
            listening: Listening? = null,
            plannedCount: Int = target,
        ): SideBPlan {
            val tracks = listOf(opener) + intermediates + listOf(closer)
            val (durationMs, unknownDuration) = SideBPlan.computeDuration(tracks)
            var sharedEdges = 0
            var acousticMatches = 0
            for (i in 0 until tracks.lastIndex) {
                if (meaningfulEdge(tracks[i], tracks[i + 1]) > 0.0) sharedEdges++
                if (acousticOf(tracks[i]) != null && acousticOf(tracks[i + 1]) != null) acousticMatches++
            }
            val reasons = LinkedHashMap<String, String>(intermediates.size)
            for (i in intermediates.indices) {
                val track = intermediates[i]
                reasons[DiscoveryRotation.recording(track)] = explain(tracks[i], track, tracks[i + 2])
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
                tracks.size < plannedCount && ratio >= 0.5 ->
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
                targetSize = plannedCount,
                totalDurationMs = durationMs,
                hasUnknownDuration = unknownDuration,
                pausedHistory = pausedHistory,
                usedOnlineEnrichment = usedOnlineEnrichment,
                reasons = reasons,
                acousticMatchCount = acousticMatches,
                options = options,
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
        options: SideBOptions = SideBOptions(),
        acoustic: Map<String, AcousticProfile> = emptyMap(),
        isOfflineAvailable: (Track) -> Boolean = { true },
    ): Context? {
        if (!opener.hasPlaybackSource() || !closer.hasPlaybackSource()) return null
        val openerRec = DiscoveryRotation.recording(opener)
        val closerRec = DiscoveryRotation.recording(closer)
        if (opener.sameAs(closer) || openerRec == closerRec) return null

        val paused = listening.pauseHistory
        val prefLangs = listening.preferredLanguages.mapNotNull { MusicLanguage.fromKey(it) }.toSet()
        val seen = hashSetOf(openerRec, closerRec)
        val seenIds = hashSetOf(RecommendationEngine.trackKey(opener), RecommendationEngine.trackKey(closer))
        val pool = ArrayList<Track>()
        for (track in candidates) {
            if (!track.hasPlaybackSource()) continue
            if (track.availability != Availability.Stream && track.provider != "Device") continue
            if (options.availability == SideBAvailability.DownloadedOnly && !isOfflineAvailable(track)) continue
            if (options.language == SideBLanguageScope.Preferred && prefLangs.isNotEmpty()) {
                val langs = TasteTagger.tagsFor(track, artistGenres).languages
                if (langs.none { it in prefLangs }) continue
            }
            if (listening.isHidden(track)) continue
            if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) continue
            if (!paused && snapshot?.coolingDown(track) == true) continue
            val idKey = RecommendationEngine.trackKey(track)
            val recKey = DiscoveryRotation.recording(track)
            if (!seenIds.add(idKey) || !seen.add(recKey)) continue
            pool += track
        }
        // Bound the beam expansion even when a listener has thousands of saved songs.
        // Preserve a mix of endpoint-related candidates and the supplied discovery order.
        val boundedPool = if (pool.size <= 240) pool else {
            val anchorArtists = setOf(opener, closer).map { RecommendationEngine.primaryArtistKey(it.artist.name) }
            val anchors = listOf(opener, closer)
            val anchorGenres = anchors.flatMap { TasteTagger.tagsFor(it, artistGenres).genres }.toSet() - MusicGenre.World
            val linked = anchors.flatMap { graphEdges[RecommendationEngine.trackKey(it)].orEmpty() }.toSet()
            val closest = pool.map { track ->
                track to run {
                    val artist = RecommendationEngine.primaryArtistKey(track.artist.name)
                    (if (RecommendationEngine.trackKey(track) in linked) 4 else 0) +
                        (if (artist in anchorArtists) 2 else 0) +
                        TasteTagger.tagsFor(track, artistGenres).genres.count { it in anchorGenres }
                }
            }.sortedByDescending { it.second }.take(160).map { it.first }
            (closest + pool).distinctBy(RecommendationEngine::trackKey).take(240)
        }
        val playlistArtistKeys = listening.playlists.asSequence()
            .flatMap { it.tracks.asSequence() }
            .map { RecommendationEngine.primaryArtistKey(it.artist.name) }
            .filter { it.isNotEmpty() }
            .toSet()
        return Context(
            opener = opener,
            closer = closer,
            pool = boundedPool,
            target = targetSize.coerceAtLeast(2),
            pausedHistory = paused,
            snapshot = if (paused) null else snapshot,
            nowMs = nowMs,
            adventure = listening.adventure,
            playlistArtistKeys = playlistArtistKeys,
            artistGenres = artistGenres,
            graphEdges = graphEdges,
            similarArtistEdges = similarArtistEdges,
            options = options,
            acoustic = acoustic,
        )
    }
}
