package org.aura.player

import android.content.Context
import android.media.AudioRouting
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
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
        PrecisionSink(SoundProcessor(level) { sound.state.value.profile }, DefaultAudioSink.Builder(context)
            .setAudioTrackProvider { config, attributes, session ->
                DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session).also { audio ->
                    audio.addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener {
                        if (audio.state != android.media.AudioTrack.STATE_UNINITIALIZED) sound.trackRouted(audio)
                    }, main)
                }
            }.build())
}

// Media3's default processing chain converts high-resolution PCM to 16 bits before
// custom processors. Process decoder frames first. Leave trimming, speed, silence
// skipping and final device format conversion to the normal sink.
@OptIn(UnstableApi::class)
private class PrecisionSink(private val dsp: SoundProcessor, sink: AudioSink) : ForwardingAudioSink(sink) {
    private var enabled = false
    private var pending: ByteBuffer? = null

    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        enabled = format.sampleMimeType == MimeTypes.AUDIO_RAW && format.channelCount in 1..2 &&
            outputChannels == null && format.sampleRate > 0 && dsp.supports(format.pcmEncoding)
        if (enabled) {
            dsp.configure(AudioFormat(format.sampleRate, format.channelCount, format.pcmEncoding))
            dsp.flush()
        }
        super.configure(if (enabled && format.channelCount == 1) format.buildUpon().setChannelCount(2).build()
            else format, specifiedBufferSize, outputChannels)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (!enabled || !buffer.hasRemaining()) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        // The renderer retains its input until the sink has drained the corresponding output.
        val processed = pending ?: run {
            dsp.queueInput(buffer.duplicate().order(buffer.order()))
            dsp.output.also { pending = it }
        }
        if (!super.handleBuffer(processed, presentationTimeUs, encodedAccessUnitCount)) return false
        pending = null
        buffer.position(buffer.limit())
        return true
    }

    override fun flush() {
        pending = null
        if (enabled) dsp.flush()
        super.flush()
    }

    override fun reset() {
        pending = null
        enabled = false
        dsp.reset()
        super.reset()
    }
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
        if (supports(input.encoding) && input.channelCount in 1..2)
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
        val encoding = inputAudioFormat.encoding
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
        if (stereo && !measure && remaining == 0 && !profile.enabled && profile.balance == 0 && !profile.mono && !profile.vocalReduction) {
            leveler = null
            out.put(input)
        } else {
            val levels = leveler ?: StereoLeveler(rate).also { leveler = it }
            val active = checkNotNull(filter)
            while (input.hasRemaining()) {
                var l = readSample(input, encoding)
                var r = if (stereo) readSample(input, encoding) else l
                if (stereo && profile.vocalReduction && !profile.mono) {
                    val center = (l + r) * 0.5 * profile.vocalReductionPercent.coerceIn(0, 100) / 100.0
                    l -= center
                    r -= center
                }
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
                writeSample(out, encoding, left * gain)
                writeSample(out, encoding, right * gain)
            }
        }
        out.flip()
    }

    fun supports(encoding: Int) = encoding in SUPPORTED_ENCODINGS

    private fun readSample(buf: java.nio.ByteBuffer, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> buf.short.toDouble()
        C.ENCODING_PCM_24BIT -> {
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt() // sign-extended top byte
            ((b2 shl 16) or (b1 shl 8) or b0) / 256.0
        }
        C.ENCODING_PCM_32BIT -> buf.int / 65536.0
        C.ENCODING_PCM_FLOAT -> buf.float.takeIf { it.isFinite() }?.toDouble()?.times(32768.0) ?: 0.0
        else -> 0.0
    }

    private fun writeSample(buf: java.nio.ByteBuffer, encoding: Int, value: Double) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> buf.putShort(value.coerceIn(-32768.0, 32767.0).roundToInt().toShort())
            C.ENCODING_PCM_24BIT -> {
                val s = (value * 256.0).coerceIn(-8388608.0, 8388607.0).roundToInt()
                buf.put((s and 0xFF).toByte())
                buf.put(((s shr 8) and 0xFF).toByte())
                buf.put(((s shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> {
                val s = (value * 65536.0).coerceIn(-2147483648.0, 2147483647.0).roundToInt()
                buf.putInt(s)
            }
            C.ENCODING_PCM_FLOAT -> buf.putFloat((value / 32768.0).coerceIn(-1.0, 1.0).toFloat())
        }
    }

    private companion object {
        val SUPPORTED_ENCODINGS = setOf(
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT,
        )
    }
}
