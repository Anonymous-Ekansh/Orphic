package org.aura.core

fun Track.sameAs(other: Track?) = provider == other?.provider && id == other.id

@kotlinx.serialization.Serializable
data class Listening(
    val favourites: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val recent: List<Track> = emptyList(),
    val snow: Boolean = true,
) {
    fun favourite(track: Track) = favourites.any(track::sameAs)
    fun toggle(track: Track) = copy(favourites = if (favourite(track)) favourites.filterNot(track::sameAs)
        else listOf(track) + favourites)
    fun heard(track: Track) = copy(recent = (listOf(track) + recent.filterNot(track::sameAs)).take(20))
    fun save(name: String, track: Track): Listening {
        val existing = playlists.find { it.name == name }
        val tracks = existing?.tracks.orEmpty()
        if (name.isBlank() || tracks.any(track::sameAs)) return this
        val updated = Playlist(name, tracks + track)
        return copy(playlists = if (existing == null) playlists + updated
            else playlists.map { if (it.name == name) updated else it })
    }
    fun remove(track: Track, list: String? = null) = copy(
        favourites = if (list == null) favourites.filterNot(track::sameAs) else favourites,
        recent = if (list == null) recent.filterNot(track::sameAs) else recent,
        playlists = playlists.map {
            if (list == null || list == it.name) it.copy(tracks = it.tracks.filterNot(track::sameAs)) else it
        }
    )
}
