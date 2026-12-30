package org.aura.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Signed track adjustment in dB. Reject malformed tags instead of applying partial values. */
fun replayGainDb(tag: String): Float? = tag.trim().removeSuffix("dB").removeSuffix("DB")
    .removeSuffix("db").trim().toFloatOrNull()?.takeIf { it.isFinite() && it in -60f..60f }

/**
 * Fallback for untagged PCM16. A rolling, gated stereo RMS estimate only attenuates,
 * without delaying or adding samples. This is a playback leveler, not a LUFS measurement.
 * The separate linked sample limiter protects boosted EQ without moving the stereo image.
 */
class StereoLeveler(rate: Int) {
    private val block = (rate * 0.4).toInt().coerceAtLeast(1)
    private val slew = 1.0 - exp(-1.0 / (rate * 0.120))
    private val release = 1.0 - exp(-1.0 / (rate * 0.090))
    private var frames = 0
    private var energy = 0.0
    private var mean = 0.0
    private var blocks = 0
    private var target = 1.0
    private var gain = 1.0
    private var limit = 1.0

    fun scale(left: Double, right: Double, normalize: Boolean): Double {
        if (normalize) {
            energy += left * left + right * right
            if (++frames == block) {
                val power = energy / (2.0 * block)
                // Ignore silence and quiet passages. Adapt more slowly after the first few blocks.
                if (power > max(32768.0 * 32768.0 * 1e-5, mean * 0.1)) {
                    blocks = min(32, blocks + 1)
                    mean += (power - mean) / blocks
                    target = (4125.0 / sqrt(mean)).coerceIn(0.2, 1.0) // -18 dBFS RMS
                }
                frames = 0
                energy = 0.0
            }
        } else if (frames != 0 || blocks != 0) {
            frames = 0
            blocks = 0
            energy = 0.0
            mean = 0.0
            target = 1.0
        }
        gain += slew * (target - gain)
        val peak = max(abs(left), abs(right)) * gain
        val ceiling = if (peak > 32767.0) 32767.0 / peak else 1.0
        limit = min(ceiling, limit + release * (1.0 - limit))
        return gain * limit
    }
}
