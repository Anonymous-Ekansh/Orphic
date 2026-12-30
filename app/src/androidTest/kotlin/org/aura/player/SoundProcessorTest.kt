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
