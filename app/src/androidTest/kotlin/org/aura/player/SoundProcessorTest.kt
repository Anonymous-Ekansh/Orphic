package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.aura.core.SoundProfile
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

@OptIn(UnstableApi::class)
class SoundProcessorTest {
    @Test fun recommendationTitleMatchingWorksOnAndroidIcu() {
        check(org.aura.core.SimilarQueueBuilder.songKey("Daylight {Live} [HD] (Official)") == "daylight")
    }

    @Test fun highPrecisionPcmPreservesFlatFramesAndProcessesMono() {
        val flat = SoundProfile()
        for ((encoding, width) in listOf(C.ENCODING_PCM_24BIT to 3, C.ENCODING_PCM_32BIT to 4, C.ENCODING_PCM_FLOAT to 4)) {
            val dsp = SoundProcessor { flat }
            for (channels in 1..2) {
                dsp.configure(AudioProcessor.AudioFormat(96_000, channels, encoding))
                dsp.flush()
                val sample = ByteBuffer.allocate(width).order(ByteOrder.nativeOrder())
                when (encoding) {
                    C.ENCODING_PCM_24BIT -> sample.put(byteArrayOf(1, 2, -4))
                    C.ENCODING_PCM_32BIT -> sample.putInt(-123456789)
                    else -> sample.putFloat(-0.25f)
                }
                val frames = ByteBuffer.allocateDirect(width * channels).order(ByteOrder.nativeOrder())
                repeat(channels) { frames.put(sample.array()) }
                frames.flip()
                dsp.queueInput(frames)
                val output = dsp.output
                check(output.remaining() == width * 2)
                repeat(2) { check(sample.array().all { output.get() == it }) }
            }
        }
    }

    @Test fun syntheticGaplessSineWaveHasNoBoundaryDiscontinuity() {
        val rate = 48_000
        val freq = 480.0
        val totalFrames = 4_800 // exact integer number of cycles (48)
        val split = 2_400
        val flat = SoundProfile()
        val dsp = SoundProcessor { flat }
        dsp.configure(AudioProcessor.AudioFormat(rate, 2, C.ENCODING_PCM_16BIT))
        dsp.flush()

        fun sineBuffer(startFrame: Int, count: Int): ByteBuffer {
            val buf = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until count) {
                val sample = (kotlin.math.sin(2.0 * kotlin.math.PI * freq * (startFrame + i) / rate) * 16_000.0)
                    .toInt().toShort()
                buf.putShort(sample).putShort(sample)
            }
            return buf.flip() as ByteBuffer
        }

        val expected = ShortArray(totalFrames * 2)
        for (i in 0 until totalFrames) {
            val s = (kotlin.math.sin(2.0 * kotlin.math.PI * freq * i / rate) * 16_000.0).toInt().toShort()
            expected[i * 2] = s
            expected[i * 2 + 1] = s
        }

        val out = mutableListOf<Short>()
        dsp.queueInput(sineBuffer(0, split))
        val part1 = dsp.output
        while (part1.hasRemaining()) out += part1.short
        dsp.queueInput(sineBuffer(split, totalFrames - split))
        val part2 = dsp.output
        while (part2.hasRemaining()) out += part2.short

        check(out.size == expected.size) { "Expected ${expected.size} samples, got ${out.size}" }
        for (i in expected.indices) {
            check(out[i] == expected[i]) { "Mismatch at sample $i: ${out[i]} != ${expected[i]}" }
        }
        // Adjacent samples across the buffer boundary must follow the continuous wave slope.
        val boundaryStep = kotlin.math.abs(out[split * 2].toInt() - out[split * 2 - 2].toInt())
        val expectedStep = kotlin.math.abs(expected[split * 2].toInt() - expected[split * 2 - 2].toInt())
        check(boundaryStep == expectedStep)
    }

    @Test fun emptyStereoPollsPreservePcmAcrossSongs() {
        val flat = SoundProfile()
        val processor = SoundProcessor { flat }
        repeat(2) {
            processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            processor.flush()
            processor.queueInput(AudioProcessor.EMPTY_BUFFER)
            check(!processor.output.hasRemaining())
            val samples = byteArrayOf(0, -128, -1, 127, 3, 0, -4, -1)
            val input = ByteBuffer.allocateDirect(samples.size).order(ByteOrder.nativeOrder())
            input.put(samples)
            input.flip()
            processor.queueInput(input)
            val output = processor.output
            check(output.remaining() == samples.size && samples.all { output.get() == it })
            processor.queueEndOfStream()
            check(processor.isEnded)
        }
    }
}
