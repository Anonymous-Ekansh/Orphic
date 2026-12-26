package org.aura.core

import kotlinx.coroutines.flow.StateFlow

data class Artist(val name: String)
data class Album(val title: String, val artwork: String? = null)
data class Track(
    val id: String,
    val provider: String,
    val title: String,
    val artist: Artist,
    val album: Album? = null,
    val durationMs: Long = 0,
    val artwork: String? = album?.artwork,
    val availability: Availability = Availability.MetadataOnly,
)
enum class Availability { Local, Stream, MetadataOnly }
data class Playlist(val name: String, val tracks: List<Track>)
data class Page(val tracks: List<Track>, val next: Int? = null)

interface MusicProvider {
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
