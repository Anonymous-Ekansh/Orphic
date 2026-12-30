package org.aura.core

import kotlinx.serialization.Serializable
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
data class BetaStats(
    val alpha: Double = 1.5,
    val beta: Double = 1.5,
) {
    val mean: Double get() = alpha / (alpha + beta)
}

@Serializable
data class BanditState(
    val version: Int = 1,
    val arms: Map<String, BetaStats> = emptyMap(),
    val updatedAtMs: Long = 0L,
)

/** Contextual arm identifying `(clusterBucket, source, noveltyTier)`. */
data class BanditArm(
    val clusterBucket: String,
    val source: RecommendationSource,
    val isDiscovery: Boolean,
) {
    val key: String get() = "$clusterBucket|${source.name}|${if (isDiscovery) "disc" else "fam"}"
}

/**
 * Lightweight Beta-Thompson Sampling bandit inspired by Spotify Bart (RecSys 2018).
 *
 * Chosen over LinUCB because on-device single-listener feedback is sparse — matrix-inverse
 * ridge regression overfits easily, whereas Beta-TS with gentle forgetting (`gamma = 0.985`)
 * adapts cleanly, stays bounded, and is 100% deterministic under a seeded [Random].
 */
object ContextualBandit {
    const val DECAY_GAMMA = 0.985
    private const val PRIOR_ALPHA = 1.5
    private const val PRIOR_BETA = 1.5
    private const val MIN_PARAM = 1.0
    private const val MAX_PARAM = 40.0
    private const val MAX_ARMS = 128

    /** Updates arm posterior from a listener outcome using gentle exponential forgetting. */
    fun update(
        state: BanditState,
        arm: BanditArm,
        outcome: ListenOutcome,
        isReplay: Boolean = false,
        isFavourite: Boolean = false,
        nowMs: Long = state.updatedAtMs,
    ): BanditState {
        val (dAlpha, dBeta) = when {
            isFavourite -> 1.2 to 0.0
            isReplay && !outcome.isSkip -> 1.1 to 0.0
            outcome == ListenOutcome.Complete -> 1.0 to 0.0
            outcome == ListenOutcome.Substantial -> 0.85 to 0.1
            outcome == ListenOutcome.Partial -> 0.35 to 0.2
            outcome == ListenOutcome.EarlySkip -> 0.0 to 0.65
            outcome == ListenOutcome.InstantSkip -> 0.0 to 1.0
            else -> return state
        }
        val prev = state.arms[arm.key] ?: BetaStats(PRIOR_ALPHA, PRIOR_BETA)
        val nextAlpha = ((prev.alpha - PRIOR_ALPHA) * DECAY_GAMMA + PRIOR_ALPHA + dAlpha).coerceIn(MIN_PARAM, MAX_PARAM)
        val nextBeta = ((prev.beta - PRIOR_BETA) * DECAY_GAMMA + PRIOR_BETA + dBeta).coerceIn(MIN_PARAM, MAX_PARAM)
        val nextArms = LinkedHashMap(state.arms)
        nextArms[arm.key] = BetaStats(nextAlpha, nextBeta)
        while (nextArms.size > MAX_ARMS) {
            val first = nextArms.keys.firstOrNull() ?: break
            nextArms.remove(first)
        }
        return state.copy(arms = nextArms, updatedAtMs = nowMs)
    }

    /** Samples an exploration score in `0.0..1.0` for [arm] from `Beta(alpha, beta)`. */
    fun sample(state: BanditState, arm: BanditArm, rng: Random): Double {
        val stats = state.arms[arm.key] ?: BetaStats(PRIOR_ALPHA, PRIOR_BETA)
        val x = sampleGamma(stats.alpha.coerceAtLeast(MIN_PARAM), rng)
        val y = sampleGamma(stats.beta.coerceAtLeast(MIN_PARAM), rng)
        val sum = x + y
        return if (sum <= 0.0) 0.5 else (x / sum).coerceIn(0.0, 1.0)
    }

    /** Marsaglia & Tsang Gamma(shape, 1) sampler for shape >= 1. */
    private fun sampleGamma(shape: Double, rng: Random): Double {
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            val z = nextGaussian(rng)
            val v0 = 1.0 + c * z
            if (v0 <= 0.0) continue
            val v = v0 * v0 * v0
            val u = rng.nextDouble().coerceAtLeast(1e-12)
            if (u < 1.0 - 0.0331 * (z * z) * (z * z)) return d * v
            if (ln(u) < 0.5 * z * z + d * (1.0 - v + ln(v))) return d * v
        }
    }

    private fun nextGaussian(rng: Random): Double {
        val u1 = rng.nextDouble().coerceAtLeast(1e-12)
        val u2 = rng.nextDouble()
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * kotlin.math.PI * u2)
    }
}
