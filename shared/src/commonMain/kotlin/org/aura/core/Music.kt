package org.aura.core

import kotlinx.coroutines.flow.StateFlow

@kotlinx.serialization.Serializable
data class Artist(val name: String)
@kotlinx.serialization.Serializable
data class Album(val title: String, val artwork: String? = null)
@kotlinx.serialization.Serializable
data class Credit(val page: String, val license: String? = null, val licenseUrl: String? = null)

@kotlinx.serialization.Serializable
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
)
enum class Availability { Local, Stream, MetadataOnly }

enum class SearchFilter(val label: String) { Songs("Songs"), Albums("Albums"), Playlists("Playlists"), Artists("Artists") }

enum class CollectionKind(val label: String) { Album("Album"), Playlist("Playlist"), Artist("Artist") }

data class MusicCollection(
    val id: String,
    val provider: String,
    val kind: CollectionKind,
    val title: String,
    val subtitle: String = "",
    val artwork: String? = null,
    val url: String,
    val trackCount: Long = -1,
)

enum class Capability { Discover, Search, Collections, Playback }

interface MusicProvider {
    val capabilities: Set<Capability>
    val name: String
    suspend fun browse(query: String, offset: Int, filter: SearchFilter = SearchFilter.Songs): Page
    /** Resolve the exact selected track to a playable URL. Never match another recording by title. */
    suspend fun resolve(track: Track): String?
    suspend fun collection(item: MusicCollection, offset: Int): Page = Page()
    /** Drop a cached stream link so the next resolve fetches a fresh one. */
    fun invalidate(track: Track) {}
    /** Turn a failure into a specific notice for the user. */
    fun notice(error: Throwable): String = when (error) {
        is ProviderFailureException -> "$name: ${error.failure.message}"
        else -> "$name is unavailable. Check your connection and retry."
    }
}

/** Optional provider of related tracks for the current selection. */
interface RecommendationProvider { suspend fun related(track: Track): List<Track> }

@kotlinx.serialization.Serializable
data class Playlist(val name: String, val tracks: List<Track>)
data class Page(val tracks: List<Track> = emptyList(), val collections: List<MusicCollection> = emptyList(), val next: Int? = null, val notice: String? = null)

fun List<Track>.page(query: String, offset: Int, limit: Int = 24): Page {
    val terms = query.trim().split(' ').filter(String::isNotEmpty)
    val matches = asSequence().filter { track ->
        val text = listOfNotNull(track.title, track.artist.name, track.album?.title).joinToString(" ")
        terms.all { text.contains(it, ignoreCase = true) }
    }.drop(offset).take(limit + 1).toList()
    return Page(matches.take(limit), next = if (matches.size > limit) offset + limit else null)
}

data class PlayQueue(val items: List<Track>, val startIndex: Int)

fun Track.isPlayableWith(providers: Map<String, MusicProvider>): Boolean =
    availability != Availability.MetadataOnly &&
        Capability.Playback in (providers[provider]?.capabilities ?: emptySet())

/** Queue building never resolves streams. Resolution happens on demand for the exact track. */
fun Playlist.resolveQueue(providers: Map<String, MusicProvider>, start: Track): PlayQueue? {
    val entries = tracks.filter { it.isPlayableWith(providers) }
    val index = entries.indexOf(start)
    return if (index < 0) null else PlayQueue(entries, index)
}

enum class Repeat { Off, All, One }

data class Playback(
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val elapsed: Long = 0,
    val duration: Long = 0,
    val seekable: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.Off,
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
    fun move(from: Int, to: Int) {}
    fun clear() {}
    fun toggle()
    fun seek(positionMs: Long)
    fun shuffle()
    fun repeat()
    fun pause() {}
    fun setSpeed(rate: Float) {}
    fun setSkipSilence(enabled: Boolean) {}
}
