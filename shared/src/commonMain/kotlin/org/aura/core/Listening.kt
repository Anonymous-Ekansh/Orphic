package org.aura.core

fun Track.sameAs(other: Track?) = provider == other?.provider && id == other.id

@kotlinx.serialization.Serializable
enum class ThemeMode(val label: String) { System("System"), Dark("Dark"), Light("Light") }

@kotlinx.serialization.Serializable
enum class PlayerStyle(val label: String) { Card("Card"), FullBleed("Full bleed") }

enum class SleepTimer(val label: String, val minutes: Int?) {
    Off("Off", null),
    Min15("15 min", 15),
    Min30("30 min", 30),
    Min45("45 min", 45),
    Min60("60 min", 60),
    EndOfTrack("End of track", -1),
}

val PlaybackSpeeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

@kotlinx.serialization.Serializable
data class Listening(
    val favourites: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val recent: List<Track> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.Dark,
    val playerStyle: PlayerStyle = PlayerStyle.Card,
    val ambientGlow: Boolean = true,
    val glassBlur: Boolean = true,
    val inlineLyrics: Boolean = true,
    val skipSilence: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val pauseHistory: Boolean = false,
) {
    fun favourite(track: Track) = favourites.any(track::sameAs)
    fun toggle(track: Track) = copy(
        favourites = if (favourite(track)) favourites.filterNot(track::sameAs)
        else listOf(track) + favourites
    )
    fun heard(track: Track) = if (pauseHistory) this
        else copy(recent = (listOf(track) + recent.filterNot(track::sameAs)).take(20))
    fun save(name: String, track: Track): Listening {
        val existing = playlists.find { it.name == name }
        val tracks = existing?.tracks.orEmpty()
        if (name.isBlank() || tracks.any(track::sameAs)) return this
        val updated = Playlist(name, tracks + track)
        return copy(
            playlists = if (existing == null) playlists + updated
            else playlists.map { if (it.name == name) updated else it }
        )
    }
    fun remove(track: Track, list: String? = null) = copy(
        favourites = if (list == null) favourites.filterNot(track::sameAs) else favourites,
        recent = if (list == null) recent.filterNot(track::sameAs) else recent,
        playlists = playlists.map {
            if (list == null || list == it.name) it.copy(tracks = it.tracks.filterNot(track::sameAs)) else it
        }
    )
}
