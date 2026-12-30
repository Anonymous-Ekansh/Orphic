package org.aura.player

import android.content.Context
import android.media.AudioRouting
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import org.aura.core.SoundProfile
import org.aura.core.StereoLeveler
import org.aura.core.ToneFilter
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
internal class SoundRenderers(context: Context, private val sound: SoundOutputs, private val level: TrackLevel) : DefaultRenderersFactory(context) {
    private val main = Handler(Looper.getMainLooper())

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(SoundProcessor(level) { sound.state.value.profile }))
            .setAudioTrackProvider { config, attributes, session ->
                DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session).also { audio ->
                    val platformAttrs = attributes.audioAttributesV21.audioAttributes
                    sound.syncBitPerfect(audio.routedDevice, platformAttrs, config.encoding, config.sampleRate)
                    audio.addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener { routing ->
                        val dev = routing.routedDevice ?: return@OnRoutingChangedListener
                        sound.routed(dev)
                        sound.syncBitPerfect(dev, platformAttrs, config.encoding, config.sampleRate)
                    }, main)
                }
            }.build()
}

/** Runs before Sonic. Cross-ramp new filter state over 10 ms to soften live edits. */
@OptIn(UnstableApi::class)
internal class SoundProcessor(private val level: TrackLevel = TrackLevel(), private val current: () -> SoundProfile) : BaseAudioProcessor() {
    private var last: SoundProfile? = null
    private var filter: ToneFilter? = null
    private var previous: ToneFilter? = null
    private var remaining = 0
    private var leveler: StereoLeveler? = null

    override fun onConfigure(input: AudioFormat): AudioFormat =
        if (input.encoding == C.ENCODING_PCM_16BIT && input.channelCount in 1..2)
            AudioFormat(input.sampleRate, 2, input.encoding) else AudioFormat.NOT_SET

    override fun onFlush() {
        last = null
        filter = null
        previous = null
        remaining = 0
        leveler = null
    }

    override fun queueInput(input: java.nio.ByteBuffer) {
        // Media3 can poll a fresh pipeline with AudioProcessor.EMPTY_BUFFER.
        // replaceOutputBuffer(0) may return that same buffer, which cannot copy itself.
        if (!input.hasRemaining()) return
        val profile = current()
        val rate = inputAudioFormat.sampleRate
        val stereo = inputAudioFormat.channelCount == 2
        val ramp = (rate / 100).coerceAtLeast(1)
        if (profile !== last) {
            previous = filter
            remaining = if (previous == null) 0 else ramp
            filter = ToneFilter(profile, rate)
            last = profile
        }
        val out = replaceOutputBuffer(input.remaining() * if (stereo) 1 else 2)
        val measure = level.measure
        if (stereo && !measure && remaining == 0 && !profile.enabled && profile.balance == 0 && !profile.mono) {
            leveler = null
            out.put(input)
        } else {
            val levels = leveler ?: StereoLeveler(rate).also { leveler = it }
            val active = checkNotNull(filter)
            while (input.hasRemaining()) {
                val l = input.short.toDouble()
                val r = if (stereo) input.short.toDouble() else l
                active.process(l, r)
                var left = active.left
                var right = active.right
                previous?.let {
                    it.process(l, r)
                    val weight = remaining.toDouble() / ramp
                    left += (it.left - left) * weight
                    right += (it.right - right) * weight
                    if (--remaining == 0) previous = null
                }
                val gain = levels.scale(left, right, measure)
                out.putShort((left * gain).pcm())
                out.putShort((right * gain).pcm())
            }
        }
        out.flip()
    }

    private fun Double.pcm() = coerceIn(-32768.0, 32767.0).roundToInt().toShort()
}
