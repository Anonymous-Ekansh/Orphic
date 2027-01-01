package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Measured on-device acoustic features for an authorized local/downloaded recording. */
@Serializable
data class AcousticProfile(
    val bpm: Double = 0.0,
    val beatConfidence: Double = 0.0,
    val camelotNumber: Int = 0, // 1..12 (0 = unknown)
    val camelotMajor: Boolean = true, // true = B (major), false = A (minor)
    val keyConfidence: Double = 0.0,
    val loudnessDb: Double = -24.0,
    val energy: Double = 0.5, // 0..1 normalized energy
    val vocalBalance: Double = 0.5, // 0 = mostly instrumental/low-mid, 1 = mid-heavy vocal proxy
    val introMs: Long = 0L,
    val outroMs: Long = 0L,
    val outroMeasured: Boolean = false,
    val durationMs: Long = 0L,
    val analyzedAtMs: Long = 0L,
    val beatOffsetMs: Long? = null,
    val endBeatOffsetMs: Long? = null,
    val endBpm: Double? = null,
) {
    val hasVerifiedBpm: Boolean get() = bpm in 50.0..210.0 && beatConfidence >= 0.30
    val hasVerifiedKey: Boolean get() = camelotNumber in 1..12 && keyConfidence >= 0.40
    val keyLabel: String? get() = if (hasVerifiedKey) "$camelotNumber${if (camelotMajor) "B" else "A"}" else null
}

/** Deterministic transition score breakdown between two acoustically analyzed recordings. */
data class AcousticTransition(
    val score: Double, // 0..1 compatibility
    val bpmCompatible: Boolean,
    val keyCompatible: Boolean,
    val loudnessDeltaDb: Double,
    val recommendedOverlapMs: Long,
)

/**
 * Pure Kotlin PCM acoustic analyzer and transition scorer.
 * Works strictly on decoded local PCM samples — never infers BPM or key from metadata.
 */
object AcousticAnalyzer {
    private val cacheJson = Json { ignoreUnknownKeys = true }
    private val cacheSer = MapSerializer(String.serializer(), AcousticProfile.serializer())

    fun encodeCache(entries: Map<String, AcousticProfile>): String = cacheJson.encodeToString(cacheSer, entries)
    fun decodeCache(raw: String): Map<String, AcousticProfile> =
        runCatching { cacheJson.decodeFromString(cacheSer, raw) }.getOrDefault(emptyMap())

    // Krumhansl-Schmuckler major & minor key profiles (C..B).
    private val MAJOR_PROFILE = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR_PROFILE = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)
    // Pitch class (C=0..B=11) -> Camelot wheel number (1..12).
    private val MAJOR_CAMELOT = intArrayOf(8, 3, 10, 5, 12, 7, 2, 9, 4, 11, 6, 1)
    private val MINOR_CAMELOT = intArrayOf(5, 12, 7, 2, 9, 4, 11, 6, 1, 8, 3, 10)
    // Reference frequencies for octaves 3 & 4 (C3..B4) for lightweight Goertzel chroma.
    private val PITCH_FREQS = DoubleArray(24) { i -> 130.81278265 * Math.pow(2.0, i / 12.0) }

    fun analyzePcm(
        samples: FloatArray,
        sampleRateHz: Int,
        fullDurationMs: Long = 0L,
        analyzedAtMs: Long = 0L,
    ): AcousticProfile? {
        if (samples.size < sampleRateHz * 2 || sampleRateHz <= 0) return null
        val frameSize = (sampleRateHz / 20).coerceAtLeast(256) // 50 ms frames
        val hop = frameSize
        val frameCount = samples.size / hop
        if (frameCount < 20) return null

        val rms = DoubleArray(frameCount)
        var peakRms = 0.0
        var sumSq = 0.0
        var activeFrames = 0
        var zcrSum = 0.0

        for (f in 0 until frameCount) {
            val start = f * hop
            var e = 0.0
            var crossings = 0
            var prev = samples[start]
            for (i in 0 until frameSize) {
                val s = samples[start + i]
                e += s * s
                if ((s >= 0f && prev < 0f) || (s < 0f && prev >= 0f)) crossings++
                prev = s
            }
            val r = sqrt(e / frameSize)
            rms[f] = r
            if (r > peakRms) peakRms = r
            if (r > 0.015) {
                sumSq += r * r
                activeFrames++
                zcrSum += crossings.toDouble() / frameSize
            }
        }
        if (peakRms < 0.005 || activeFrames == 0) return null

        val meanRms = sqrt(sumSq / activeFrames)
        val loudnessDb = (20.0 * log10(meanRms.coerceAtLeast(1e-6))).coerceIn(-60.0, 0.0)
        val energy = ((loudnessDb + 32.0) / 26.0).coerceIn(0.0, 1.0)
        val avgZcr = zcrSum / activeFrames
        val vocalBalance = ((avgZcr - 0.04) / 0.16).coerceIn(0.0, 1.0)

        // Intro / outro quiet-region detection relative to active track level.
        val thresh = (meanRms * 0.35).coerceAtLeast(0.01)
        val introFrames = rms.indexOfFirst { it >= thresh }.takeIf { it >= 0 } ?: 0
        val lastActive = rms.indexOfLast { it >= thresh }.takeIf { it >= 0 } ?: (frameCount - 1)
        val outroFrames = (frameCount - 1 - lastActive).coerceAtLeast(0)
        val frameMs = (hop * 1000.0) / sampleRateHz
        val introMs = (introFrames * frameMs).toLong()
        val outroMs = (outroFrames * frameMs).toLong()

        // Onset-strength envelope for BPM estimation (60..190 BPM).
        val onset = DoubleArray(frameCount - 1) { i -> max(0.0, rms[i + 1] - rms[i]) }
        val minLag = max(1, (60.0 * 1000.0 / (190.0 * frameMs)).toInt())
        val maxLag = min(onset.size / 2, (60.0 * 1000.0 / (60.0 * frameMs)).toInt())
        var bestLag = 0
        var bestCorr = 0.0
        var meanCorr = 0.0
        var lagCount = 0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            val n = onset.size - lag
            if (n <= 4) continue
            for (i in 0 until n) corr += onset[i] * onset[i + lag]
            corr /= n
            meanCorr += corr
            lagCount++
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        val avgCorr = if (lagCount > 0) meanCorr / lagCount else 0.0
        val bpm = if (bestLag > 0) (60_000.0 / (bestLag * frameMs)).coerceIn(60.0, 190.0) else 0.0
        val beatConfidence = if (bestLag > 0 && bestCorr > 0.0) {
            ((bestCorr - avgCorr) / bestCorr).coerceIn(0.0, 1.0)
        } else 0.0

        // Lightweight Goertzel 12-pitch-class chroma over a middle excerpt (up to 8 seconds).
        val chroma = DoubleArray(12)
        val excerptLen = min(samples.size, sampleRateHz * 8)
        val excerptStart = ((samples.size - excerptLen) / 2).coerceAtLeast(0)
        val blockLen = min(excerptLen, 4096)
        if (blockLen >= 512) {
            val step = max(blockLen, excerptLen / 4)
            var pos = excerptStart
            while (pos + blockLen <= excerptStart + excerptLen) {
                for (i in PITCH_FREQS.indices) {
                    chroma[i % 12] += goertzelPower(samples, pos, blockLen, PITCH_FREQS[i], sampleRateHz)
                }
                pos += step
            }
        }
        val (camelot, major, keyConf) = estimateKey(chroma)

        val analyzedDurationMs = samples.size * 1000L / sampleRateHz
        val outroMeasured = fullDurationMs > 0 && abs(analyzedDurationMs - fullDurationMs) <= 500L
        val beatOffset = if (bestLag > 0 && beatConfidence >= 0.55 && onset.size >= bestLag * 6) {
            val phases = DoubleArray(bestLag)
            for (i in onset.indices) phases[(i + 1) % bestLag] += onset[i]
            val strongest = phases.indices.maxByOrNull { phases[it] } ?: 0
            if (phases[strongest] >= phases.average() * 1.8) (strongest * frameMs).toLong() else null
        } else null

        return AcousticProfile(
            bpm = bpm,
            beatOffsetMs = beatOffset,
            endBeatOffsetMs = if (outroMeasured) beatOffset else null,
            endBpm = if (outroMeasured) bpm else null,
            beatConfidence = beatConfidence,
            camelotNumber = camelot,
            camelotMajor = major,
            keyConfidence = keyConf,
            loudnessDb = loudnessDb,
            energy = energy,
            vocalBalance = vocalBalance,
            introMs = introMs,
            outroMs = if (outroMeasured) outroMs else 0L,
            outroMeasured = outroMeasured,
            durationMs = if (fullDurationMs > 0L) fullDurationMs else analyzedDurationMs,
            analyzedAtMs = analyzedAtMs,
        )
    }

    /** Computes transition compatibility ONLY when both tracks carry measured acoustic data. */
    fun transition(a: AcousticProfile, b: AcousticProfile): AcousticTransition {
        var score = 0.0
        var weight = 0.0
        var bpmOk = false
        var keyOk = false

        if (a.hasVerifiedBpm && b.hasVerifiedBpm) {
            val diff = min(
                abs(a.bpm - b.bpm),
                min(abs(a.bpm * 2.0 - b.bpm), abs(a.bpm - b.bpm * 2.0)),
            )
            val s = (1.0 - diff / 24.0).coerceIn(0.0, 1.0)
            bpmOk = diff <= 10.0
            score += s * 0.45
            weight += 0.45
        }
        if (a.hasVerifiedKey && b.hasVerifiedKey) {
            val dist = camelotDistance(a.camelotNumber, a.camelotMajor, b.camelotNumber, b.camelotMajor)
            val s = when (dist) {
                0 -> 1.0
                1 -> 0.85
                2 -> 0.55
                else -> 0.2
            }
            keyOk = dist <= 1
            score += s * 0.35
            weight += 0.35
        }
        val loudDelta = abs(a.loudnessDb - b.loudnessDb)
        val loudScore = (1.0 - loudDelta / 12.0).coerceIn(0.0, 1.0)
        score += loudScore * 0.20
        weight += 0.20

        val normalized = if (weight > 0.0) (score / weight).coerceIn(0.0, 1.0) else 0.0
        val vocalPenalty = if (a.vocalBalance > 0.65 && b.vocalBalance > 0.65) 1_500L else 0L
        val safeOutro = if (a.outroMeasured) a.outroMs.coerceAtLeast(2_000L) else 3_500L
        val naturalWindow = min(safeOutro, b.introMs.coerceAtLeast(2_000L))
        val overlap = (naturalWindow - vocalPenalty).coerceIn(1_500L, 8_000L)
        // Align the incoming onset to a measured outgoing beat. Do not guess a phase from BPM alone.
        val endPhase = a.endBeatOffsetMs
        val startPhase = b.beatOffsetMs
        val tempo = a.endBpm
        val aligned = if (a.outroMeasured && tempo != null && tempo in 60.0..190.0 &&
            abs(tempo - b.bpm) <= 1.5 && endPhase != null && startPhase != null) {
            val period = 60_000.0 / tempo
            val phase = a.durationMs + startPhase - endPhase
            val beats = kotlin.math.round((phase - overlap) / period)
            (phase - beats * period).toLong().takeIf { it in 1_500L..8_000L }
        } else null
        return AcousticTransition(normalized, bpmOk, keyOk, loudDelta, aligned ?: overlap)
    }

    fun camelotDistance(numA: Int, majorA: Boolean, numB: Int, majorB: Boolean): Int {
        if (numA !in 1..12 || numB !in 1..12) return 6
        val wheel = abs(numA - numB).let { min(it, 12 - it) }
        return wheel + if (majorA == majorB) 0 else 1
    }

    private fun goertzelPower(samples: FloatArray, start: Int, len: Int, freq: Double, sampleRate: Int): Double {
        val omega = 2.0 * PI * freq / sampleRate
        val coeff = 2.0 * cos(omega)
        var s1 = 0.0
        var s2 = 0.0
        for (i in 0 until len) {
            val s0 = samples[start + i] + coeff * s1 - s2
            s2 = s1
            s1 = s0
        }
        val re = s1 - s2 * cos(omega)
        val im = s2 * sin(omega)
        return re * re + im * im
    }

    private fun estimateKey(chroma: DoubleArray): Triple<Int, Boolean, Double> {
        val total = chroma.sum()
        if (total <= 1e-9) return Triple(0, true, 0.0)
        var bestScore = Double.NEGATIVE_INFINITY
        var secondBest = Double.NEGATIVE_INFINITY
        var bestCamelot = 0
        var bestMajor = true
        for (shift in 0 until 12) {
            val maj = correlate(chroma, MAJOR_PROFILE, shift)
            if (maj > bestScore) {
                secondBest = bestScore
                bestScore = maj
                bestCamelot = MAJOR_CAMELOT[shift]
                bestMajor = true
            } else if (maj > secondBest) secondBest = maj

            val min = correlate(chroma, MINOR_PROFILE, shift)
            if (min > bestScore) {
                secondBest = bestScore
                bestScore = min
                bestCamelot = MINOR_CAMELOT[shift]
                bestMajor = false
            } else if (min > secondBest) secondBest = min
        }
        val gap = (bestScore - secondBest).coerceAtLeast(0.0)
        val confidence = ((bestScore * 0.6) + (gap * 2.5)).coerceIn(0.0, 1.0)
        return Triple(bestCamelot, bestMajor, confidence)
    }

    private fun correlate(chroma: DoubleArray, profile: DoubleArray, shift: Int): Double {
        val meanC = chroma.average()
        val meanP = profile.average()
        var num = 0.0
        var denC = 0.0
        var denP = 0.0
        for (i in 0 until 12) {
            val c = chroma[(i + shift) % 12] - meanC
            val p = profile[i] - meanP
            num += c * p
            denC += c * c
            denP += p * p
        }
        val den = sqrt(denC * denP)
        return if (den <= 1e-12) 0.0 else num / den
    }
}

/**
 * Reorders upcoming queue tracks greedily by verified Camelot key and BPM proximity.
 * Leaves already-played tracks, the current track, and unmeasured tracks untouched in order.
 */
object HarmonicQueue {
    private fun measuredProfile(track: Track, acoustic: Map<String, AcousticProfile>): AcousticProfile? =
        acoustic[downloadKey(track)]?.takeIf { it.hasVerifiedBpm || it.hasVerifiedKey }

    fun countMeasuredUpcoming(
        tracks: List<Track>,
        acoustic: Map<String, AcousticProfile>,
        startIndex: Int,
    ): Int {
        if (startIndex < -1 || startIndex >= tracks.lastIndex) return 0
        var count = 0
        for (i in (startIndex + 1) until tracks.size) {
            if (measuredProfile(tracks[i], acoustic) != null) count++
        }
        return count
    }

    fun order(
        tracks: List<Track>,
        acoustic: Map<String, AcousticProfile>,
        startIndex: Int,
    ): List<Track> {
        val anchorIdx = startIndex.coerceIn(-1, tracks.lastIndex)
        if (anchorIdx >= tracks.lastIndex - 1) return tracks
        val head = if (anchorIdx >= 0) tracks.subList(0, anchorIdx + 1) else emptyList()
        val tail = tracks.subList(anchorIdx + 1, tracks.size)

        val measured = mutableListOf<Pair<Track, AcousticProfile>>()
        val unmeasured = mutableListOf<Track>()
        for (t in tail) {
            val p = measuredProfile(t, acoustic)
            if (p != null) measured += t to p else unmeasured += t
        }
        if (measured.size < 2) return tracks

        val remaining = measured.toMutableList()
        val ordered = mutableListOf<Track>()
        var currentProfile = if (anchorIdx >= 0) measuredProfile(tracks[anchorIdx], acoustic) else null

        if (currentProfile == null) {
            val first = remaining.removeAt(0)
            ordered += first.first
            currentProfile = first.second
        }

        while (remaining.isNotEmpty()) {
            val prev = currentProfile!!
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            for (i in remaining.indices) {
                val dist = distance(prev, remaining[i].second)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIdx = i
                }
            }
            val next = remaining.removeAt(bestIdx)
            ordered += next.first
            currentProfile = next.second
        }
        return head + ordered + unmeasured
    }

    private fun distance(a: AcousticProfile, b: AcousticProfile): Double {
        var total = 0.0
        var weight = 0.0
        if (a.hasVerifiedKey && b.hasVerifiedKey) {
            val keyDist = AcousticAnalyzer.camelotDistance(a.camelotNumber, a.camelotMajor, b.camelotNumber, b.camelotMajor) / 6.0
            total += keyDist * 0.65
            weight += 0.65
        }
        if (a.hasVerifiedBpm && b.hasVerifiedBpm) {
            val diff = min(
                abs(a.bpm - b.bpm),
                min(abs(a.bpm * 2.0 - b.bpm), abs(a.bpm - b.bpm * 2.0)),
            )
            total += (diff / 40.0).coerceIn(0.0, 1.0) * 0.35
            weight += 0.35
        }
        return if (weight > 0.0) total / weight else 1.0
    }
}
