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
