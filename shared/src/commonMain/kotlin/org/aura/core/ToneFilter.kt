package org.aura.core

import kotlin.math.*

/** One RBJ biquad in transposed direct form II. Each channel owns its delay state. */
private class Biquad(band: ToneBand, rate: Int) {
    private val b0: Double
    private val b1: Double
    private val b2: Double
    private val a1: Double
    private val a2: Double
    private var z1 = 0.0
    private var z2 = 0.0

    init {
        val w = 2 * PI * band.hz / rate
        val c = cos(w)
        val a = 10.0.pow(band.gain / 40.0)
        val alpha = sin(w) / (2 * band.q)
        if (band.shape == FilterShape.Peak) {
            val norm = 1 + alpha / a
            b0 = (1 + alpha * a) / norm
            b1 = -2 * c / norm
            b2 = (1 - alpha * a) / norm
            a1 = b1
            a2 = (1 - alpha / a) / norm
        } else {
            val sign = if (band.shape == FilterShape.LowShelf) 1.0 else -1.0
            val plus = a + 1
            val minus = a - 1
            val k = 2 * sqrt(a) * alpha
            val norm = plus + sign * minus * c + k
            b0 = a * (plus - sign * minus * c + k) / norm
            b1 = 2 * a * (sign * minus - plus * c) / norm
            b2 = a * (plus - sign * minus * c - k) / norm
            a1 = -2 * (sign * minus + plus * c) / norm
            a2 = (plus + sign * minus * c - k) / norm
        }
    }

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }
}

class ToneFilter(profile: SoundProfile, sampleRate: Int) {
    private val mono = profile.mono
    private val gain = if (profile.enabled) 10.0.pow(profile.preamp / 20.0) else 1.0
    private val leftGain = gain * (1 - max(profile.balance, 0) / 100.0)
    private val rightGain = gain * (1 + min(profile.balance, 0) / 100.0)
    private val filters = if (!profile.enabled) emptyList() else
        (profile.bands + ToneBand(110f, profile.bass / 100f, .707f, FilterShape.LowShelf))
            .filter { it.gain != 0f && it.hz < sampleRate * .5f }
    private val leftChain = Array(filters.size) { Biquad(filters[it], sampleRate) }
    private val rightChain = Array(filters.size) { Biquad(filters[it], sampleRate) }
    var left = 0.0
        private set
    var right = 0.0
        private set

    fun process(l: Double, r: Double) {
        var x = if (mono) (l + r) * .5 else l
        var y = if (mono) x else r
        for (i in leftChain.indices) {
            x = leftChain[i].process(x)
            y = rightChain[i].process(y)
        }
        left = x * leftGain
        right = y * rightGain
    }
}
