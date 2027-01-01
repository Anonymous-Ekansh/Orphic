package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only public catalogue identities and display metadata can leave this device. */
@Serializable
class QueueHandoff private constructor(
    val format: String,
    val tracks: List<Track>,
    val index: Int,
    val elapsed: Long,
) {
    fun encode(): String = Json.encodeToString(serializer(), this).also {
        require(it.encodeToByteArray().size <= MAX_BYTES) { "Queue exceeds the transfer size limit." }
    }

    companion object {
        const val MAX_BYTES = 4 * 1024 * 1024
        private const val FORMAT = "orphic.queue.1"
        private val video = Regex("[a-zA-Z0-9_-]{11}")
        private val spotify = Regex("[a-zA-Z0-9]{22}")

        private fun positionLimit(track: Track): Long =
            if (track.durationMs > 0) track.durationMs - 1 else 86_400_000L

        private fun clean(t: Track): Track? {
            if (!t.hasPlaybackSource() || t.availability == Availability.Local) return null
            if (!when (t.provider) {
                    "YouTube" -> video.matches(t.id)
                    "Spotify" -> spotify.matches(t.id) && t.durationMs > 0
                    else -> false
                }) return null
            if (t.title.isBlank() || t.artist.name.isBlank() || t.durationMs !in 0..86_400_000L) return null
            return Track(t.id, t.provider, t.title.take(512), Artist(t.artist.name.take(512)),
                t.album?.title?.let { Album(it.take(512)) }, t.durationMs, availability = Availability.Stream)
        }

        fun snapshot(state: Playback): QueueHandoff {
            require(state.index in state.queue.indices && clean(state.queue[state.index]) != null) {
                "Select a public catalogue song first. Local files stay on this device."
            }
            val entries = state.queue.mapNotNull(::clean)
            require(entries.size <= 10_000) { "Transfer up to 10,000 songs at once." }
            return QueueHandoff(FORMAT, entries, state.queue.take(state.index).count { clean(it) != null },
                state.elapsed.coerceIn(0L, positionLimit(state.queue[state.index])))
        }

        fun decode(raw: String): QueueHandoff {
            require(raw.encodeToByteArray().size <= MAX_BYTES)
            val value = Json.decodeFromString(serializer(), raw)
            require(value.format == FORMAT && value.tracks.size in 1..10_000 && value.index in value.tracks.indices)
            require(value.elapsed in 0L..positionLimit(value.tracks[value.index]) && value.tracks.all { clean(it) == it })
            return value
        }
    }
}
