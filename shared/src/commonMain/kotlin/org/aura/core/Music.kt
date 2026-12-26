package org.aura.core

import kotlinx.coroutines.flow.StateFlow

data class Artist(val name: String)
data class Album(val title: String, val artwork: String? = null)
data class Credit(val page: String, val license: String? = null, val licenseUrl: String? = null)

// A provider grants a specific recording, never a title or another provider's ID.
class StreamRef internal constructor(val provider: String, val id: String, internal val url: String)

// A catalogue entry can offer a user-initiated handoff, never a Media3 URI.
data class Recording(val video: Boolean, val version: String? = null)

data class Track(
    val id: String,
    val provider: String,
    val title: String,
    val artist: Artist,
    val album: Album? = null,
    val durationMs: Long = 0,
    val artwork: String? = album?.artwork,
    val availability: Availability = Availability.MetadataOnly,
    val credit: Credit? = null,
    internal val stream: StreamRef? = null,
    val recording: Recording? = null,
)
enum class Availability { Local, Stream, MetadataOnly }
data class Playlist(val name: String, val tracks: List<Track>)
data class Page(val tracks: List<Track>, val next: Int? = null, val notice: String? = null)

enum class Capability { Discover, Search, Playback }

interface MusicProvider {
    val capabilities: Set<Capability>
    val name: String
    suspend fun browse(query: String, offset: Int): Page
    fun resolve(track: Track): String?
}

fun List<Track>.page(query: String, offset: Int, limit: Int = 24): Page {
    val terms = query.trim().split(' ').filter(String::isNotEmpty)
    val matches = asSequence().filter { track ->
        val text = listOfNotNull(track.title, track.artist.name, track.album?.title).joinToString(" ")
        terms.all { text.contains(it, ignoreCase = true) }
    }.drop(offset).take(limit + 1).toList()
    return Page(matches.take(limit), if (matches.size > limit) offset + limit else null)
}

data class QueueEntry(val track: Track, val uri: String)
data class PlayQueue(val items: List<QueueEntry>, val startIndex: Int)

fun Playlist.resolveQueue(providers: Map<String, MusicProvider>, start: Track): PlayQueue? {
    val entries = tracks.mapNotNull { track -> track.resolveWith(providers) }
    val index = entries.indexOfFirst { it.track == start }
    return if (index < 0) null else PlayQueue(entries, index)
}

fun Track.resolveWith(providers: Map<String, MusicProvider>): QueueEntry? {
    val source = providers[provider] ?: return null
    if (availability == Availability.MetadataOnly || Capability.Playback !in source.capabilities) return null
    return source.resolve(this)?.let { QueueEntry(this, it) }
}

data class Playback(
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val elapsed: Long = 0,
    val duration: Long = 0,
    val seekable: Boolean = false,
    val error: String? = null,
) {
    val current get() = queue.getOrNull(index)
}

interface AudioEngine {
    val state: StateFlow<Playback>
    fun play(playlist: Playlist, start: Track)
    fun append(track: Track)
    fun jump(index: Int)
    fun remove(index: Int)
    fun toggle()
    fun seek(positionMs: Long)
}
