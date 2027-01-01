package org.aura.player

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import org.aura.core.AcousticAnalyzer
import org.aura.core.AcousticProfile
import org.aura.core.Track
import org.aura.core.downloadKey
import java.io.File
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.ConcurrentHashMap

/**
 * Battery-bounded, on-device acoustic analyzer for authorized local/downloaded files only.
 * Caches measured profiles locally and never touches the network.
 */
internal class LocalAcousticAnalyzer(private val cacheFile: File) {
    val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private val cache = ConcurrentHashMap<String, AcousticProfile>()

    init {
        runCatching {
            if (cacheFile.isFile) cache.putAll(AcousticAnalyzer.decodeCache(cacheFile.readText(Charsets.UTF_8)))
        }
    }

    fun getCached(track: Track): AcousticProfile? = cache[downloadKey(track)]

    fun cachedMap(): Map<String, AcousticProfile> = HashMap(cache)

    @Synchronized
    fun analyzeFile(track: Track, file: File): AcousticProfile? {
        if (!file.isFile || file.length() < 4_096L) return null
        val trackKey = downloadKey(track)
        val existing = cache[trackKey]
        if (existing != null && existing.analyzedAtMs >= file.lastModified()) return existing
        val head = runCatching { decodeAndAnalyze(file, track.durationMs) }.getOrNull() ?: return null
        val tail = if (!head.outroMeasured && head.durationMs > 60_000L)
            runCatching { decodeAndAnalyze(file, head.durationMs, tail = true) }.getOrNull() else null
        val measured = if (tail?.outroMeasured == true) head.copy(
            outroMeasured = true, outroMs = tail.outroMs, endBpm = tail.endBpm, endBeatOffsetMs = tail.endBeatOffsetMs,
        ) else head
        cache[trackKey] = measured
        cache["Device:${android.net.Uri.fromFile(file)}"] = measured
        if (cache.size > MAX_CACHE_ENTRIES) cache.entries.sortedBy { it.value.analyzedAtMs }
            .take(cache.size - MAX_CACHE_ENTRIES).forEach { cache.remove(it.key) }
        revision.value++
        persist()
        return measured
    }

    private fun persist() {
        runCatching {
            val trimmed = if (cache.size > MAX_CACHE_ENTRIES) {
                cache.entries.sortedBy { it.value.analyzedAtMs }.takeLast(MAX_CACHE_ENTRIES).associate { it.toPair() }
            } else cache.toMap()
            cacheFile.parentFile?.mkdirs()
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(AcousticAnalyzer.encodeCache(trimmed), Charsets.UTF_8)
            Files.move(tmp.toPath(), cacheFile.toPath(), REPLACE_EXISTING)
        }
    }

    private fun readSample(buf: java.nio.ByteBuffer, offset: Int, encoding: Int): Float = when {
        encoding == AudioFormat.ENCODING_PCM_FLOAT -> buf.getFloat(offset).takeIf { it.isFinite() } ?: 0f
        Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            val b0 = buf.get(offset).toInt() and 0xFF
            val b1 = buf.get(offset + 1).toInt() and 0xFF
            val b2 = buf.get(offset + 2).toInt()
            ((b2 shl 16) or (b1 shl 8) or b0) / 8_388_608f
        }
        Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_32BIT -> buf.getInt(offset) / 2_147_483_648f
        else -> buf.getShort(offset) / 32_768f
    }

    private fun bytesPerSample(encoding: Int): Int = when {
        encoding == AudioFormat.ENCODING_PCM_FLOAT -> 4
        Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_32BIT -> 4
        else -> 2
    }

    private fun decodeAndAnalyze(file: File, fullDurationMs: Long, tail: Boolean = false): AcousticProfile? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            val audioIndex = (0 until extractor.trackCount).firstOrNull { i ->
                extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(audioIndex)
            val format = extractor.getTrackFormat(audioIndex)
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION))
                format.getLong(MediaFormat.KEY_DURATION) / 1000L else fullDurationMs
            if (tail) extractor.seekTo((duration - 14_000L).coerceAtLeast(0L) * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val offset = if (tail) extractor.sampleTime.coerceAtLeast(0L) / 1000L else 0L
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
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val deadline = android.os.SystemClock.elapsedRealtime() + 12_000L
            while (outCount < maxSamples) {
                if (android.os.SystemClock.elapsedRealtime() > deadline) return null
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
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    }
                } else if (outIdx >= 0) {
                    val sampleBytes = bytesPerSample(pcmEncoding)
                    val frameBytes = sampleBytes * channels
                    val buf = codec.getOutputBuffer(outIdx)?.order(ByteOrder.LITTLE_ENDIAN)
                    if (buf != null && info.size >= frameBytes) {
                        val totalFrames = info.size / frameBytes
                        var f = 0
                        while (f < totalFrames && outCount < maxSamples) {
                            if (frameIdx % decimation == 0) {
                                var sum = 0f
                                val base = info.offset + f * frameBytes
                                for (c in 0 until channels) {
                                    sum += readSample(buf, base + c * sampleBytes, pcmEncoding)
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
            val excerpt = AcousticAnalyzer.analyzePcm(
                samples = if (outCount == samples.size) samples else samples.copyOf(outCount),
                sampleRateHz = outRate,
                fullDurationMs = (duration - offset).coerceAtLeast(0L),
                analyzedAtMs = System.currentTimeMillis(),
            ) ?: return null
            excerpt.copy(durationMs = duration, endBeatOffsetMs = excerpt.endBeatOffsetMs?.plus(offset))
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private companion object {
        const val MAX_CACHE_ENTRIES = 400
    }
}
