package org.aura.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Persisted state of the on-device recommendation ranker.
 * Only a small weight vector is stored. No audio, titles or listening data leave the device.
 */
@Serializable
data class RankerState(
    val version: Int = 1,
    val weights: List<Double> = emptyList(),
    val bias: Double = 0.0,
    val samples: Int = 0,
)

/**
 * Deterministic on-device logistic-regression ranker.
 *
 * The planner already scores candidates with explicit taste rules. This model learns a
 * correction from real feedback (plays, completions, skips, repeats, saves) using online
 * gradient descent. Its influence ramps up over the first [MIN_SAMPLES] labelled outcomes.
 * The content and session scores dominate while evidence is sparse.
 */
class OnDeviceRanker private constructor(
    private val weights: DoubleArray,
    private val bias: Double,
    val samples: Int,
) {
    val isTrained: Boolean get() = samples >= MIN_SAMPLES
    val weightCount: Int get() = weights.size

    fun weight(index: Int): Double = weights[index]

    fun predict(features: DoubleArray): Double {
        require(features.size == FEATURE_COUNT) { "Expected $FEATURE_COUNT features" }
        var z = bias
        for (i in 0 until FEATURE_COUNT) z += weights[i] * features[i]
        return sigmoid(z)
    }

    /** Returns a new ranker after one SGD step toward [target] (1 = good outcome, 0 = bad). */
    fun trainOne(
        features: DoubleArray,
        target: Double,
        learningRate: Double = 0.06,
        l2: Double = 0.0005,
    ): OnDeviceRanker {
        require(features.size == FEATURE_COUNT) { "Expected $FEATURE_COUNT features" }
        val clampedTarget = target.coerceIn(0.0, 1.0)
        val prediction = predict(features)
        val error = clampedTarget - prediction
        val next = DoubleArray(FEATURE_COUNT) { i ->
            val updated = weights[i] + learningRate * (error * features[i] - l2 * weights[i])
            updated.coerceIn(-3.0, 3.0)
        }
        val nextBias = (bias + learningRate * error).coerceIn(-3.0, 3.0)
        return OnDeviceRanker(next, nextBias, samples + 1)
    }

    /**
     * Score adjustment added to the planner's base score.
     * Use a small correction from the first outcome and full weight after warm-up.
     */
    fun adjustment(features: DoubleArray): Double {
        if (samples == 0) return 0.0
        val confidence = min(1.0, samples.toDouble() / MIN_SAMPLES)
        return ((predict(features) - 0.5) * 2.0 * LEARNED_ADJUSTMENT * confidence).coerceIn(-LEARNED_ADJUSTMENT, LEARNED_ADJUSTMENT)
    }

    fun toState(): RankerState = RankerState(
        version = STATE_VERSION,
        weights = weights.toList(),
        bias = bias,
        samples = samples,
    )

    companion object {
        const val MIN_SAMPLES = 8
        const val LEARNED_ADJUSTMENT = 0.9
        const val STATE_VERSION = 2
        const val FEATURE_COUNT = 16

        val FEATURE_NAMES: List<String> = listOf(
            "artist_affinity",
            "genre_match",
            "language_match",
            "novelty",
            "familiar_artist",
            "completion_history",
            "repeat_history",
            "skip_penalty",
            "recent_penalty",
            "hour_match",
            "track_quality",
            "favourite_artist",
            "playlist_adds",
            "session_transition",
            "similar_artist",
            "forgotten_favourite",
        )

        // The planner already scores affinity, novelty and quality. A second set of
        // hand-tuned priors here can turn the first explicit rejection into a boost.
        val untrained: OnDeviceRanker = OnDeviceRanker(DoubleArray(FEATURE_COUNT), bias = 0.0, samples = 0)

        fun fromState(state: RankerState): OnDeviceRanker {
            if (state.samples <= 0 || state.weights.size != FEATURE_COUNT) return untrained
            val clean = state.weights.map { it.takeIf(Double::isFinite)?.coerceIn(-3.0, 3.0) ?: 0.0 }.toDoubleArray()
            val cleanBias = state.bias.takeIf(Double::isFinite)?.coerceIn(-3.0, 3.0) ?: 0.0
            return OnDeviceRanker(clean, cleanBias, state.samples.coerceAtLeast(0))
        }

        private fun sigmoid(z: Double): Double {
            val clamped = z.coerceIn(-30.0, 30.0)
            return 1.0 / (1.0 + exp(-clamped))
        }
    }
}

/** Builds the normalized feature vector used by [OnDeviceRanker]. */
object RankerFeatures {
    private val LOW_QUALITY_TAGS = Regex(
        """\b(slowed|reverb|nightcore|8d\s+audio|sped\s+up|ringtone|karaoke|reaction|podcast|full\s+album|1\s+hour|bass\s+boosted)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun extract(
        track: Track,
        snapshot: TasteSnapshot,
        listening: Listening,
        hourOfDay: Int,
        tags: TrackTags = TasteTagger.tagsFor(track),
        favourite: Boolean? = null,
    ): DoubleArray {
        val key = RecommendationEngine.trackKey(track)
        val signal = snapshot.trackSignals[key]
        val knownArtist = snapshot.isKnownArtist(track)
        val recentIndex = snapshot.recentTrackKeys.indexOf(key)
        val favouriteArtist = favourite ?: listening.favourites.any { fav ->
            RecommendationEngine.splitArtistTokens(fav.artist.name).any { token ->
                token in RecommendationEngine.splitArtistTokens(track.artist.name)
            }
        }
        val quality = buildList {
            add(if (!track.artwork.isNullOrBlank()) 0.35 else 0.0)
            add(if (track.durationMs in 90_000L..480_000L) 0.35 else 0.0)
            add(if (track.title.length in 2..52) 0.15 else 0.0)
            add(if (LOW_QUALITY_TAGS.containsMatchIn(track.title)) -0.85 else 0.0)
        }.sum().coerceIn(0.0, 1.0)

        val skip = (snapshot.trackSkipPenalty(track) + snapshot.artistSkipPenalty(track.artist.name)).coerceIn(0.0, 3.5) / 3.5
        val recentPenalty = when {
            recentIndex < 0 -> 0.0
            recentIndex < 5 -> 1.0
            recentIndex < 12 -> 0.55
            else -> 0.25
        }
        val novelty = when {
            signal == null && !knownArtist -> 1.0
            signal == null -> 0.55
            else -> 0.0
        }
        return doubleArrayOf(
            snapshot.artistAffinity(track.artist.name).coerceIn(0.0, 5.0) / 4.0,
            snapshot.genreMatch(track, tags),
            snapshot.languageMatch(track, tags),
            novelty,
            if (knownArtist) 1.0 else 0.0,
            signal?.completionRate ?: 0.0,
            ((signal?.repeats ?: 0) / 2.0).coerceIn(0.0, 1.0),
            skip,
            recentPenalty,
            snapshot.contextMatch(track, hourOfDay, tags),
            quality,
            if (favouriteArtist) 1.0 else 0.0,
            ((signal?.playlistAdds ?: 0) / 2.0).coerceIn(0.0, 1.0),
            snapshot.sessionTransitionScore(track),
            snapshot.similarArtistAffinity(track.artist.name),
            if (key in snapshot.forgottenKeys) 1.0 else 0.0,
        )
    }
}

/** Outcome event types used to measure recommendation quality. */
@Serializable
enum class RecommendationFeedbackKind { Impression, Play, Skip, Complete, Repeat, Save, NotForMe }

/** Counters that describe how recommendations performed. */
@Serializable
data class QualityCounters(
    val impressions: Int = 0,
    val plays: Int = 0,
    val skips: Int = 0,
    val completions: Int = 0,
    val repeats: Int = 0,
    val saves: Int = 0,
    val notForMe: Int = 0,
) {
    val completionRate: Double get() = if (plays > 0) completions.toDouble() / plays else 0.0
    val skipRate: Double get() = if (plays > 0) skips.toDouble() / plays else 0.0
    val saveRate: Double get() = if (plays > 0) saves.toDouble() / plays else 0.0
    val repeatRate: Double get() = if (plays > 0) repeats.toDouble() / plays else 0.0

    fun bump(kind: RecommendationFeedbackKind): QualityCounters = when (kind) {
        RecommendationFeedbackKind.Impression -> copy(impressions = impressions + 1)
        RecommendationFeedbackKind.Play -> copy(plays = plays + 1)
        RecommendationFeedbackKind.Skip -> copy(skips = skips + 1)
        RecommendationFeedbackKind.Complete -> copy(completions = completions + 1)
        RecommendationFeedbackKind.Repeat -> copy(repeats = repeats + 1)
        RecommendationFeedbackKind.Save -> copy(saves = saves + 1)
        RecommendationFeedbackKind.NotForMe -> copy(notForMe = notForMe + 1)
    }
}

/**
 * Aggregate recommendation quality across sections. Measured through skips, saves,
 * completion rates and repeat listening. Stored on device and shown in the recap sheet.
 */
@Serializable
data class RecommendationQuality(
    val overall: QualityCounters = QualityCounters(),
    val bySection: Map<String, QualityCounters> = emptyMap(),
    val discoveries: Map<String, DiscoveryFeedback> = emptyMap(),
) {
    val hasData: Boolean get() = overall.plays > 0 || overall.notForMe > 0

    fun section(sectionId: String): QualityCounters = bySection[sectionId] ?: QualityCounters()

    fun record(sectionId: String, kind: RecommendationFeedbackKind): RecommendationQuality {
        val section = bySection[sectionId] ?: QualityCounters()
        return copy(
            overall = overall.bump(kind),
            bySection = bySection + (sectionId to section.bump(kind)),
        )
    }

    /** Compact one-line summary for headers and tests. */
    fun summaryLine(): String {
        if (!hasData) return ""
        val completion = (overall.completionRate * 100).toInt()
        val skip = (overall.skipRate * 100).toInt()
        val save = (overall.saveRate * 100).toInt()
        return "Completion $completion% · Skips $skip% · Saves $save%"
    }
}

/** Decayed outcomes for unfamiliar artists. A run of skips in radio should not
 * permanently narrow a listener's weekly discoveries. */
@Serializable
data class DiscoveryFeedback(val positive: Double = 0.0, val negative: Double = 0.0) {
    fun observe(kind: RecommendationFeedbackKind): DiscoveryFeedback {
        val weight = when (kind) {
            RecommendationFeedbackKind.Save, RecommendationFeedbackKind.NotForMe -> 1.5
            RecommendationFeedbackKind.Complete, RecommendationFeedbackKind.Skip -> 1.0
            RecommendationFeedbackKind.Repeat -> 0.5
            else -> return this
        }
        return if (RecommendationFeedback.goodOutcome(kind)) DiscoveryFeedback(positive * 0.94 + weight, negative * 0.94)
            else DiscoveryFeedback(positive * 0.94, negative * 0.94 + weight)
    }

    val preference: Double get() = (positive - negative) / (positive + negative + 5.0)
}

/** Stage of one recommended play. A play reaches at most one of Completed or Skipped. */
enum class RecommendationPlayStage { Active, Completed, Skipped, Closed }

/** State for the single recommended play currently tracked for a track. */
data class RecommendationPlayState(
    val stage: RecommendationPlayStage = RecommendationPlayStage.Active,
    val repeated: Boolean = false,
)

/** Feedback kinds to record for one play-tracker outcome, with the next play state. */
data class RecommendationOutcomeDecision(
    val state: RecommendationPlayState,
    val kinds: List<RecommendationFeedbackKind> = emptyList(),
)

/**
 * Pure rules that map play-tracker outcomes to For You feedback for one recommended play.
 *
 * - A play has one terminal outcome: Skip or Complete, never both.
 * - A skip from an InsertEvent only counts before the engaged threshold. At that threshold
 *   the tracker inserts a row labelled as an early skip while the listener is still playing.
 * - Repeat is recorded at most once and never for a skipped play.
 * - Partial listens are not final outcomes.
 */
object RecommendationOutcomeTracker {
    /** Closes an open play when the track changes, so a later play cannot reuse its state. */
    fun close(state: RecommendationPlayState): RecommendationPlayState =
        if (state.stage == RecommendationPlayStage.Active) state.copy(stage = RecommendationPlayStage.Closed) else state

    fun decide(
        state: RecommendationPlayState,
        outcome: ListenOutcome,
        isReplay: Boolean,
        fromInsert: Boolean = false,
        playTimeMs: Long = 0L,
        engagedThresholdMs: Long = 10_000L,
    ): RecommendationOutcomeDecision {
        if (fromInsert) {
            if (!outcome.isSkip || playTimeMs >= engagedThresholdMs) {
                return RecommendationOutcomeDecision(state)
            }
            return decide(state, outcome, isReplay, fromInsert = false)
        }
        if (outcome.isSkip) {
            if (state.stage != RecommendationPlayStage.Active) return RecommendationOutcomeDecision(state)
            return RecommendationOutcomeDecision(
                state.copy(stage = RecommendationPlayStage.Skipped),
                listOf(RecommendationFeedbackKind.Skip),
            )
        }
        if (state.stage == RecommendationPlayStage.Skipped || state.stage == RecommendationPlayStage.Closed) {
            return RecommendationOutcomeDecision(state)
        }
        if (outcome == ListenOutcome.Partial) return RecommendationOutcomeDecision(state)
        var next = state
        val kinds = ArrayList<RecommendationFeedbackKind>(2)
        if (next.stage == RecommendationPlayStage.Active) {
            next = next.copy(stage = RecommendationPlayStage.Completed)
            kinds += RecommendationFeedbackKind.Complete
        }
        if (isReplay && !next.repeated) {
            next = next.copy(repeated = true)
            kinds += RecommendationFeedbackKind.Repeat
        }
        return RecommendationOutcomeDecision(next, kinds)
    }
}

/** Serializable on-device state for the adaptive ranker and quality metrics. */
@Serializable
data class RecommendationTasteState(
    val ranker: RankerState = RankerState(),
    val quality: RecommendationQuality = RecommendationQuality(),
    val rotation: RotationHistory = RotationHistory(),
)

/**
 * Pure feedback update: one observed outcome increments quality counters and,
 * for actual plays, updates the on-device ranker with one labelled sample.
 */
object RecommendationFeedback {
    fun apply(
        state: RecommendationTasteState,
        sectionId: String,
        kind: RecommendationFeedbackKind,
        features: DoubleArray?,
        goodOutcome: Boolean,
    ): RecommendationTasteState {
        var quality = state.quality.record(sectionId, kind)
        val trainable = kind != RecommendationFeedbackKind.Impression &&
            kind != RecommendationFeedbackKind.Play &&
            features != null && features.size == OnDeviceRanker.FEATURE_COUNT
        if (trainable && features!![3] == 1.0) {
            val response = quality.discoveries[sectionId] ?: DiscoveryFeedback()
            quality = quality.copy(discoveries = quality.discoveries + (sectionId to response.observe(kind)))
        }
        val ranker = if (trainable) {
            OnDeviceRanker.fromState(state.ranker).trainOne(features!!, if (goodOutcome) 1.0 else 0.0).toState()
        } else state.ranker
        return state.copy(ranker = ranker, quality = quality)
    }

    /** Maps a completed play outcome to the matching feedback kind. */
    fun kindFor(outcome: ListenOutcome, isReplay: Boolean): RecommendationFeedbackKind? = when {
        outcome.isSkip -> RecommendationFeedbackKind.Skip
        isReplay -> RecommendationFeedbackKind.Repeat
        outcome == ListenOutcome.Complete || outcome == ListenOutcome.Substantial -> RecommendationFeedbackKind.Complete
        else -> null
    }

    /** Label for the ranker: completions and repeats are positive, skips and "not for me" are negative. */
    fun goodOutcome(kind: RecommendationFeedbackKind): Boolean = when (kind) {
        RecommendationFeedbackKind.Complete, RecommendationFeedbackKind.Repeat, RecommendationFeedbackKind.Save -> true
        RecommendationFeedbackKind.Skip, RecommendationFeedbackKind.NotForMe -> false
        else -> false
    }

    fun clampQuality(quality: RecommendationQuality): RecommendationQuality {
        fun clean(c: QualityCounters) = c.copy(
            impressions = max(0, min(c.impressions, 1_000_000)),
            plays = max(0, min(c.plays, 1_000_000)),
            skips = max(0, min(c.skips, 1_000_000)),
            completions = max(0, min(c.completions, 1_000_000)),
            repeats = max(0, min(c.repeats, 1_000_000)),
            saves = max(0, min(c.saves, 1_000_000)),
            notForMe = max(0, min(c.notForMe, 1_000_000)),
        )
        return RecommendationQuality(
            overall = clean(quality.overall),
            discoveries = quality.discoveries.entries.take(64).associate { (id, signal) ->
                id to DiscoveryFeedback(signal.positive.coerceIn(0.0, 30.0), signal.negative.coerceIn(0.0, 30.0))
            },
            bySection = quality.bySection.entries.take(64).associate { it.key to clean(it.value) },
        )
    }
}

/** Internal, privacy-safe discovery evaluation metrics (never sent to any server). */
@Serializable
data class DiscoveryMetricsReport(
    val firstSessionAcceptanceRate: Double = 0.0,
    val shortSkipRate30s: Double = 0.0,
    val savesPer100Recommendations: Double = 0.0,
    val newArtistReplay7dRate: Double = 0.0,
    val repetition30dRate: Double = 0.0,
    val longTermArtistDiversity: Double = 0.0,
    val evaluatedPlays: Int = 0,
    val evaluatedImpressions: Int = 0,
    val truncated: Boolean = false,
) {
    fun exportJson(): String = kotlinx.serialization.json.Json.encodeToString(serializer(), this)
}

object DiscoveryMetrics {
    private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    private const val THIRTY_DAYS_MS = 30L * 24L * 60L * 60L * 1000L
    private fun round4(v: Double): Double = if (!v.isFinite()) 0.0 else kotlin.math.round(v * 10_000.0) / 10_000.0

    fun compute(
        events: List<PlayRecord>,
        memory: List<DiscoveryMemoryEntry>,
        quality: RecommendationQuality,
        nowMs: Long,
        paused: Boolean = false,
        truncated: Boolean = false,
    ): DiscoveryMetricsReport {
        if (paused) return DiscoveryMetricsReport()
        val ordered = events.sortedBy { it.playedAtMs }
        val totalPlays = ordered.size
        val firstSessionId = ordered.firstOrNull { it.sessionId > 0L }?.sessionId
        val firstSession = when {
            firstSessionId != null -> ordered.filter { it.sessionId == firstSessionId }
            ordered.isNotEmpty() -> {
                val start = ordered.first().playedAtMs
                ordered.filter { it.playedAtMs - start <= 60L * 60L * 1000L }
            }
            else -> emptyList()
        }
        val firstAccept = if (firstSession.isEmpty()) 0.0 else {
            val savedKeys = memory.filter { it.saved }.mapTo(HashSet()) { it.recordingKey }
            val accepted = firstSession.count {
                it.outcome == ListenOutcome.Complete || it.outcome == ListenOutcome.Substantial ||
                    DiscoveryVariant.recordingKey(it.track) in savedKeys
            }
            accepted.toDouble() / firstSession.size.toDouble()
        }
        val shortSkips = if (totalPlays == 0) 0.0 else {
            ordered.count { it.outcome.isSkip && it.playTimeMs < 30_000L }.toDouble() / totalPlays.toDouble()
        }
        val impressions = quality.overall.impressions
        val savesPer100 = if (impressions <= 0) 0.0 else (quality.overall.saves * 100.0) / impressions.toDouble()

        val artistFirstPlay = HashMap<String, Long>()
        val artistReplayed7d = HashSet<String>()
        for (ev in ordered) {
            if (ev.outcome.isSkip) continue
            val artist = RecommendationEngine.primaryArtistKey(ev.track.artist.name)
            if (artist.isEmpty()) continue
            val first = artistFirstPlay[artist]
            if (first == null) {
                artistFirstPlay[artist] = ev.playedAtMs
            } else if (ev.playedAtMs - first in 1L..SEVEN_DAYS_MS) {
                artistReplayed7d += artist
            }
        }
        val newArtistReplay7d = if (artistFirstPlay.isEmpty()) 0.0 else {
            artistReplayed7d.size.toDouble() / artistFirstPlay.size.toDouble()
        }

        val recent30 = ordered.filter { !it.outcome.isSkip && it.playedAtMs in (nowMs - THIRTY_DAYS_MS)..nowMs }
        val unique30 = recent30.map { DiscoveryVariant.recordingKey(it.track) }.toSet().size
        val repetition30 = if (recent30.isEmpty()) 0.0 else {
            (recent30.size - unique30).coerceAtLeast(0).toDouble() / recent30.size.toDouble()
        }

        val positives = ordered.filter { !it.outcome.isSkip }
        val uniqueArtists = positives.map { RecommendationEngine.primaryArtistKey(it.track.artist.name) }
            .filter(String::isNotEmpty).toSet().size
        val diversity = if (positives.isEmpty()) 0.0 else uniqueArtists.toDouble() / positives.size.toDouble()

        return DiscoveryMetricsReport(
            firstSessionAcceptanceRate = round4(firstAccept),
            shortSkipRate30s = round4(shortSkips),
            savesPer100Recommendations = round4(savesPer100),
            newArtistReplay7dRate = round4(newArtistReplay7d),
            repetition30dRate = round4(repetition30),
            longTermArtistDiversity = round4(diversity),
            evaluatedPlays = totalPlays,
            evaluatedImpressions = impressions,
            truncated = truncated,
        )
    }
}
