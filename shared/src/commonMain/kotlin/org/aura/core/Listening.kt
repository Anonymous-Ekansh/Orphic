package org.aura.core

import kotlin.math.pow

fun Track.sameAs(other: Track?) = provider == other?.provider && id == other.id

@kotlinx.serialization.Serializable
enum class ThemeMode(val label: String) { System("System"), Dark("Dark"), Amoled("AMOLED"), Light("Light") }

@kotlinx.serialization.Serializable
enum class MotionMode(val label: String) { System("System"), Reduced("Reduced"), Off("Off") }

@kotlinx.serialization.Serializable
enum class AccentPreset(val label: String) {
    Lime("Orphic Lime"),
    Cyan("Ice Cyan"),
    Coral("Warm Coral"),
    Violet("Studio Violet"),
}

@kotlinx.serialization.Serializable
enum class LyricsSize(val label: String, val inactiveSp: Int, val activeSp: Int) {
    Small("Compact", 13, 16),
    Medium("Standard", 15, 18),
    Large("Large", 17, 21),
}

enum class SleepTimer(val label: String, val minutes: Int?) {
    Off("Off", null),
    Min15("15 min", 15),
    Min30("30 min", 30),
    Min45("45 min", 45),
    Min60("60 min", 60),
    EndOfTrack("End of track", -1),
}

@kotlinx.serialization.Serializable
enum class AudioQuality(val label: String) {
    High("High"),
    PreferLossless("Prefer lossless"),
    PreferAac("Prefer AAC"),
    Balanced("Balanced"),
    DataSaver("Data saver"),
}

/** 5-band equalizer presets in millibels (-1000..1000) across 60Hz, 230Hz, 910Hz, 3.6kHz, 14kHz. */
@kotlinx.serialization.Serializable
enum class EqPreset(val label: String, val bands: List<Int>) {
    Flat("Flat", listOf(0, 0, 0, 0, 0)),
    Bass("Bass boost", listOf(550, 350, 0, -50, 50)),
    Vocal("Vocal", listOf(-150, 50, 350, 400, 100)),
    Acoustic("Acoustic", listOf(200, 150, 50, 200, 300)),
    LateNight("Late night", listOf(250, 100, 0, 150, -150)),
    Electronic("Electronic", listOf(450, 200, -100, 250, 450)),
    Custom("Custom", listOf(0, 0, 0, 0, 0)),
}

val PlaybackSpeeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
val PlaybackPitches = listOf(0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.5f)

/**
 * Converts YouTube's reported loudness offset (`loudnessDb`, positive = louder than target)
 * into a safe attenuation-only linear player gain in `0.2f..1.0f` (never amplifies/clips).
 */
fun normalizedVolume(loudnessDb: Float?): Float {
    if (loudnessDb == null || !loudnessDb.isFinite() || loudnessDb <= 0f) return 1.0f
    return 10.0.pow((-loudnessDb / 20.0)).toFloat().coerceIn(0.2f, 1.0f)
}

@kotlinx.serialization.Serializable
enum class LibrarySort(val label: String) {
    Default("Order"),
    Title("Title"),
    Artist("Artist"),
    Duration("Duration"),
}

fun List<Track>.sortedByMode(mode: LibrarySort): List<Track> = when (mode) {
    LibrarySort.Default -> this
    LibrarySort.Title -> sortedBy { it.title.lowercase() }
    LibrarySort.Artist -> sortedWith(compareBy({ it.artist.name.lowercase() }, { it.title.lowercase() }))
    LibrarySort.Duration -> sortedByDescending { it.durationMs }
}

@kotlinx.serialization.Serializable
data class Listening(
    val favourites: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val recent: List<Track> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val librarySort: LibrarySort = LibrarySort.Default,
    val themeMode: ThemeMode = ThemeMode.Dark,
    val accent: AccentPreset = AccentPreset.Lime,
    val motionMode: MotionMode = MotionMode.System,
    val marqueeEnabled: Boolean = true,
    val ambientGlow: Boolean = true,
    val glassBlur: Boolean = true,
    val inlineLyrics: Boolean = true,
    val lyricsSize: LyricsSize = LyricsSize.Medium,
    // Null keeps translation off; otherwise a supported target language code.
    val lyricsTranslationLanguage: String? = null,
    val skipSilence: Boolean = false,
    val loudnessNormalization: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val audioQuality: AudioQuality = AudioQuality.High,
    val eqEnabled: Boolean = false,
    val eqPreset: EqPreset = EqPreset.Flat,
    val eqBands: List<Int> = EqPreset.Flat.bands,
    val bassBoost: Int = 0,
    val mediaCacheEnabled: Boolean = true,
    val autoplayEnabled: Boolean = true,
    val listenBrainzEnabled: Boolean = false,
    val pauseHistory: Boolean = false,
    // Missing on legacy profiles. Only a new store explicitly opts into first-run setup.
    val setupComplete: Boolean = true,
    val discoveryStyle: String? = null,
    val hiddenTrackKeys: Set<String> = emptySet(),
    val hiddenArtists: Set<String> = emptySet(),
    // Recommendation controls: adventure level plus explicit language and genre preferences.
    val adventure: AdventureLevel = AdventureLevel.Balanced,
    val preferredLanguages: Set<String> = emptySet(),
    val preferredGenres: Set<String> = emptySet(),
) {
    fun toggleLanguage(language: MusicLanguage): Listening {
        val key = language.name
        return copy(preferredLanguages = if (key in preferredLanguages) preferredLanguages - key else preferredLanguages + key)
    }
    fun toggleGenre(genre: MusicGenre): Listening {
        val key = genre.name
        return copy(preferredGenres = if (key in preferredGenres) preferredGenres - key else preferredGenres + key)
    }
    fun canScrobble() = listenBrainzEnabled && !pauseHistory
    fun favourite(track: Track) = favourites.any(track::sameAs)
    fun toggle(track: Track) = copy(
        favourites = if (favourite(track)) favourites.filterNot(track::sameAs)
        else listOf(track) + favourites
    )
    fun heard(track: Track) = if (pauseHistory) this
        else copy(recent = (listOf(track) + recent.filterNot(track::sameAs)).take(20))
    fun rememberedSearch(raw: String): Listening {
        if (pauseHistory) return this
        val query = raw.trim()
        if (query.length < 2) return this
        return copy(
            searchHistory = (listOf(query) + searchHistory.filterNot { it.equals(query, ignoreCase = true) }).take(12)
        )
    }
    fun removeSearch(query: String) = copy(
        searchHistory = searchHistory.filterNot { it.equals(query, ignoreCase = true) }
    )
    fun renamePlaylist(oldName: String, newName: String): Listening =
        updatePlaylist(oldName, newName, playlists.find { it.name == oldName }?.description)

    fun updatePlaylist(oldName: String, newName: String, description: String?): Listening {
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return this
        if (playlists.any { it.name != oldName && it.name.equals(trimmed, ignoreCase = true) }) return this
        val cleanDesc = description?.trim()?.take(160)?.ifEmpty { null }
        return copy(
            playlists = playlists.map {
                if (it.name == oldName) it.copy(name = trimmed, description = cleanDesc) else it
            },
        )
    }

    fun moveTrackInPlaylist(name: String, from: Int, to: Int): Listening {
        val pl = playlists.find { it.name == name } ?: return this
        if (from == to || from !in pl.tracks.indices || to !in pl.tracks.indices) return this
        val mutable = pl.tracks.toMutableList()
        val moved = mutable.removeAt(from)
        mutable.add(to, moved)
        return copy(playlists = playlists.map { if (it.name == name) it.copy(tracks = mutable) else it })
    }
    fun saveQueueAsPlaylist(name: String, tracks: List<Track>): Listening {
        val trimmed = name.trim()
        if (trimmed.isBlank() || tracks.isEmpty()) return this
        if (playlists.any { it.name.equals(trimmed, ignoreCase = true) }) return this
        return copy(playlists = playlists + Playlist(trimmed, tracks.toList()))
    }
    fun save(name: String, track: Track): Listening {
        val existing = playlists.find { it.name == name } ?: playlists.find { it.name.equals(name.trim(), true) }
        val tracks = existing?.tracks.orEmpty()
        if (name.isBlank() || tracks.any(track::sameAs)) return this
        val updated = existing?.copy(tracks = tracks + track) ?: Playlist(name.trim(), tracks + track)
        return copy(
            playlists = if (existing == null) playlists + updated
            else playlists.map { if (it === existing) updated else it }
        )
    }
    fun removeAt(playlist: Playlist, index: Int): Listening {
        if (index !in playlist.tracks.indices) return this
        val updated = playlist.copy(tracks = playlist.tracks.toMutableList().apply { removeAt(index) })
        return copy(playlists = playlists.map { if (it == playlist) updated else it })
    }

    fun remove(track: Track, list: String? = null): Listening {
        if (list != null) {
            val playlist = playlists.find { it.name == list } ?: return this
            return removeAt(playlist, playlist.tracks.indexOfFirst(track::sameAs))
        }
        return copy(
            favourites = favourites.filterNot(track::sameAs),
            recent = recent.filterNot(track::sameAs),
            playlists = playlists.map { it.copy(tracks = it.tracks.filterNot(track::sameAs)) },
        )
    }
    fun hideTrack(track: Track) = copy(
        hiddenTrackKeys = hiddenTrackKeys + "${track.provider}:${track.id}",
    )
    fun hideArtist(rawArtist: String): Listening {
        val key = RecommendationEngine.primaryArtistKey(rawArtist)
        if (key.isEmpty()) return this
        return copy(hiddenArtists = hiddenArtists + key)
    }
    fun isHidden(track: Track): Boolean {
        if ("${track.provider}:${track.id}" in hiddenTrackKeys) return true
        if (hiddenArtists.isEmpty()) return false
        return RecommendationEngine.splitArtistTokens(track.artist.name).any { it in hiddenArtists }
    }
    fun resetHidden() = copy(hiddenTrackKeys = emptySet(), hiddenArtists = emptySet())
}

val DiscoveryStyles = listOf("Pop", "Hip-hop", "Indie", "Electronic", "Rock",
    "R&B", "K-pop", "Jazz", "Lo-fi", "Classical", "Bollywood", "Punjabi")

/** Never forward arbitrary text from a backup or listening history to providers. */
fun Listening.discoveryQuery(): String? = discoveryStyle?.takeIf { setupComplete && it in DiscoveryStyles }
    ?.let { "$it music" }
