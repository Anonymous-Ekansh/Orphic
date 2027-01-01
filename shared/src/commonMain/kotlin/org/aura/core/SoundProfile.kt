package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class FilterShape(val label: String) { Peak("Peak"), LowShelf("Low shelf"), HighShelf("High shelf") }

@Serializable
enum class TransitionMode(val label: String) {
    Gapless("Gapless"),
    Crossfade("Crossfade"),
    SmartMix("Smart Mix"),
}

/** Picks transition overlap honestly, preserving album/live continuity and respecting power saver. */
object TransitionPlanner {
    fun overlapMs(
        mode: TransitionMode,
        fadeSeconds: Int,
        outgoing: AcousticProfile? = null,
        incoming: AcousticProfile? = null,
        sameAlbum: Boolean = false,
        isLive: Boolean = false,
        lowPower: Boolean = false,
    ): Long {
        if (sameAlbum || isLive || lowPower) return 0L
        return when (mode) {
            TransitionMode.Gapless -> 0L
            TransitionMode.Crossfade -> fadeSeconds.coerceIn(0, 12) * 1_000L
            TransitionMode.SmartMix -> if (outgoing != null && incoming != null) {
                AcousticAnalyzer.transition(outgoing, incoming).recommendedOverlapMs
            } else {
                fadeSeconds.coerceIn(0, 12) * 1_000L
            }
        }
    }
}

@Serializable
data class ToneBand(val hz: Float, val gain: Float = 0f, val q: Float = 1.41f, val shape: FilterShape = FilterShape.Peak) {
    init { require(hz in 10f..24000f && gain in -24f..24f && q in 0.1f..20f) }
}

@Serializable
data class SoundProfile(
    val enabled: Boolean = false,
    val bands: List<ToneBand> = frequencies.map { ToneBand(it) },
    val bass: Int = 0,
    val preamp: Float = 0f,
    val balance: Int = 0,
    val mono: Boolean = false,
    val fadeSeconds: Int = 0,
    val preset: EqPreset = EqPreset.Flat,
    val headphone: String? = null,
    val resumeBluetooth: Boolean = false,
    val transitionMode: TransitionMode = TransitionMode.Gapless,
    val vocalReduction: Boolean = false,
    val vocalReductionPercent: Int = 80,
) {
    val vocalReductionActive: Boolean get() = vocalReduction && !mono && vocalReductionPercent > 0

    val effectiveTransitionMode: TransitionMode
        get() = if (transitionMode == TransitionMode.Gapless && fadeSeconds > 0) TransitionMode.Crossfade else transitionMode

    val isGaplessActive: Boolean
        get() = effectiveTransitionMode == TransitionMode.Gapless ||
            (effectiveTransitionMode == TransitionMode.Crossfade && fadeSeconds == 0)

    init {
        require(bands.size == 10 && bass in 0..1000 && preamp in -30f..6f)
        require(balance in -100..100 && fadeSeconds in 0..12)
    }

    fun withPreset(preset: EqPreset, values: List<Int> = preset.bands): SoundProfile {
        val curve = frequencies.mapIndexed { index, hz ->
            val hi = values.getOrElse(index / 2) { 0 }.coerceIn(-1000, 1000)
            val lo = values.getOrElse(index / 2 - 1) { hi }.coerceIn(-1000, 1000)
            ToneBand(hz, if (index % 2 == 1) hi / 100f else (lo + hi) / 200f)
        }
        return copy(bands = curve, preset = preset, enabled = true, preamp = 0f, headphone = null)
    }

    /** Apply a saved headphone correction without changing this route's playback controls. */
    fun withHeadphone(curve: SoundProfile) = copy(
        enabled = true, bands = curve.bands, preamp = curve.preamp, bass = curve.bass,
        preset = EqPreset.Custom, headphone = curve.headphone,
    )

    fun encode(): String = Json.encodeToString(this)

    companion object {
        val frequencies = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        fun decode(text: String) = Json.decodeFromString<SoundProfile>(text)
        fun legacy(saved: Listening) = SoundProfile().withPreset(saved.eqPreset, saved.eqBands)
            .copy(enabled = saved.eqEnabled, bass = saved.bassBoost.coerceIn(0, 1000))

        /** Mid/side center-channel reduction for stereo karaoke playback (cancels panned-center vocals). */
        fun reduceVocals(left: Double, right: Double): Pair<Double, Double> {
            val side = (left - right) * 0.5
            return side to -side
        }
    }
}

data class OutputSound(
    val output: String,
    val profile: SoundProfile,
    val headphones: List<SoundProfile> = emptyList(),
)

/** Import a single headphone's AutoEq ParametricEQ text. Never partially apply a curve. */
object AutoEq {
    private const val number = """([+-]?\d+(?:\.\d+)?)"""
    private val preamp = Regex("""Preamp:\s*$number\s*dB""", RegexOption.IGNORE_CASE)
    private val filter = Regex(
        """Filter\s+\d+:\s*ON\s+(PK|LSC?|HSC?)\s+Fc\s+$number\s*Hz\s+Gain\s+$number\s*dB\s+Q\s+$number""",
        RegexOption.IGNORE_CASE,
    )

    fun import(text: String, name: String, base: SoundProfile): SoundProfile {
        require(text.length <= 65536)
        var gain: Float? = null
        val bands = mutableListOf<ToneBand>()
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty() || Regex("""Filter\s+\d+:\s*OFF\b.*""", RegexOption.IGNORE_CASE).matches(line)) continue
            val level = preamp.matchEntire(line)
            if (level != null) {
                require(gain == null)
                gain = level.groupValues[1].toFloat()
            } else {
                val (shape, frequency, db, q) = requireNotNull(filter.matchEntire(line)).destructured
                val type = when (shape.uppercase().first()) {
                    'L' -> FilterShape.LowShelf
                    'H' -> FilterShape.HighShelf
                    else -> FilterShape.Peak
                }
                bands += ToneBand(frequency.toFloat(), db.toFloat(), q.toFloat(), type)
                require(bands.size <= 10)
            }
        }
        require(bands.isNotEmpty())
        return base.copy(enabled = true, bands = bands + SoundProfile().bands.drop(bands.size),
            bass = 0, preamp = requireNotNull(gain), preset = EqPreset.Custom, headphone = name.take(96))
    }
}
