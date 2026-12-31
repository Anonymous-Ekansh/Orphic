package org.aura.player

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.aura.core.AcousticAnalyzer
import org.aura.core.AcousticProfile
import org.aura.core.Track
import org.aura.core.downloadKey
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Battery-bounded, on-device acoustic analyzer for authorized local/downloaded files only.
 * Caches measured profiles locally and never touches the network.
 */
internal class LocalAcousticAnalyzer(private val cacheFile: File) {
    private val cache = ConcurrentHashMap<String, AcousticProfile>()

    init {
        runCatching {
            if (cacheFile.isFile) cache.putAll(AcousticAnalyzer.decodeCache(cacheFile.readText(Charsets.UTF_8)))
        }
    }

    fun getCached(track: Track): AcousticProfile? = cache[downloadKey(track)]

    fun cachedMap(): Map<String, AcousticProfile> = HashMap(cache)

    fun analyzeFile(track: Track, file: File): AcousticProfile? {
        if (!file.isFile || file.length() < 4_096L) return null
        val key = "${downloadKey(track)}:${file.length()}:${file.lastModified()}"
        cache[key]?.let { return it }
        val trackKey = downloadKey(track)
        val measured = runCatching { decodeAndAnalyze(file, track.durationMs) }.getOrNull() ?: return null
        cache[key] = measured
        cache[trackKey] = measured
        persist()
        return measured
    }

    private fun persist() {
        runCatching {
            val trimmed = if (cache.size > 400) cache.entries.toList().takeLast(400).associate { it.toPair() } else cache.toMap()
            cacheFile.parentFile?.mkdirs()
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(AcousticAnalyzer.encodeCache(trimmed), Charsets.UTF_8)
            tmp.renameTo(cacheFile)
        }
    }

    private fun decodeAndAnalyze(file: File, fullDurationMs: Long): AcousticProfile? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            val audioIndex = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(audioIndex)
            val format = extractor.getTrackFormat(audioIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8_000)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            val decimation = (sampleRate / 11_025).coerceAtLeast(1)
            val outRate = sampleRate / decimation
            // Cap decoded window to 60s mono (~660k floats) to protect battery and RAM.
            val maxSamples = outRate * 60
            val samples = FloatArray(maxSamples)
            var outCount = 0
            var frameIdx = 0

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (outCount < maxSamples) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(buf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx >= 0) {
                    val buf = codec.getOutputBuffer(outIdx)?.order(ByteOrder.LITTLE_ENDIAN)
                    if (buf != null && info.size >= 2 * channels) {
                        val frameBytes = 2 * channels
                        val totalFrames = info.size / frameBytes
                        var f = 0
                        while (f < totalFrames && outCount < maxSamples) {
                            if (frameIdx % decimation == 0) {
                                var sum = 0f
                                val base = info.offset + f * frameBytes
                                for (c in 0 until channels) {
                                    sum += buf.getShort(base + c * 2) / 32768f
                                }
                                samples[outCount++] = sum / channels
                            }
                            frameIdx++
                            f++
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                    break
                }
            }
            if (outCount < outRate * 2) return null
            AcousticAnalyzer.analyzePcm(
                samples = if (outCount == samples.size) samples else samples.copyOf(outCount),
                sampleRateHz = outRate,
                fullDurationMs = fullDurationMs,
                analyzedAtMs = System.currentTimeMillis(),
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
