package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import org.aura.core.normalizedVolume
import org.aura.core.replayGainDb

/** Per-decoder state. A prefetched track must not change the current deck's level. */
@OptIn(UnstableApi::class)
internal class TrackLevel {
    @Volatile var measure = false
        private set
    private var lastFormat: Format? = null
    var replayGain: Float? = null
        private set
    var mode: String? = null
        private set

    fun configure(format: Format?, loudness: Float?, enabled: Boolean): Float {
        if (lastFormat !== format) {
            lastFormat = format
            replayGain = format?.trackGain()
        }
        val offset = loudness?.takeIf { it.isFinite() }
        val trackDb = replayGain
        measure = enabled && offset == null && trackDb == null && format?.channelCount in 1..2
        mode = when {
            !enabled -> "Off"
            offset != null -> "Source metadata"
            trackDb != null -> "ReplayGain"
            measure -> "Adaptive stereo level"
            else -> null
        }
        return if (enabled) normalizedVolume(offset ?: trackDb?.let { -it }) else 1f
    }

    private fun Format.trackGain(): Float? {
        val tags = metadata ?: return null
        for (i in 0 until tags.length()) {
            val (name, value) = when (val tag = tags[i]) {
                is VorbisComment -> tag.key to tag.value
                is TextInformationFrame -> tag.description to tag.values.firstOrNull()
                is InternalFrame -> tag.description to tag.text
                else -> continue
            }
            if (name.equals("REPLAYGAIN_TRACK_GAIN", ignoreCase = true) && value != null) {
                replayGainDb(value)?.let { return it }
            }
        }
        return null
    }
}
