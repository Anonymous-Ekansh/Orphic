package org.aura.core

import kotlinx.coroutines.flow.StateFlow
import kotlin.random.Random

@kotlinx.serialization.Serializable
data class Artist(val name: String)
@kotlinx.serialization.Serializable
data class Album(val title: String, val artwork: String? = null, val releaseYear: Int? = null)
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

enum class Capability { Discover, Search, Collections, Playback, DiskCache, Download }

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
data class Playlist(
    val name: String,
    val tracks: List<Track>,
    val description: String? = null,
    val source: String? = null,
    val sourceId: String? = null,
)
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
    (availability != Availability.MetadataOnly || provider == "Spotify") &&
        Capability.Playback in (providers[provider]?.capabilities ?: emptySet())

/** Queue building never resolves streams. Resolution happens on demand for the exact track. */
fun Playlist.resolveQueue(providers: Map<String, MusicProvider>, start: Track, position: Int = tracks.indexOf(start)): PlayQueue? {
    if (tracks.getOrNull(position) != start || !start.isPlayableWith(providers)) return null
    val entries = tracks.filter { it.isPlayableWith(providers) }
    val index = (0 until position).count { tracks[it].isPlayableWith(providers) }
    return PlayQueue(entries, index)
}

/** The first shuffled item must be the random start, or Media3 may end the queue early. */
fun initialShuffle(size: Int, start: Int, random: Random = Random.Default): IntArray {
    require(start in 0 until size)
    val indices = IntArray(size) { it }
    indices.shuffle(random)
    val at = indices.indexOf(start)
    indices[at] = indices[0]
    indices[0] = start
    return indices
}

/** Picks one playable track without changing the playlist order. */
fun Playlist.randomPlayableStart(providers: Map<String, MusicProvider>, random: Random = Random.Default): Track? =
    tracks.filter { it.isPlayableWith(providers) }.randomOrNull(random)

enum class Repeat { Off, All, One }

data class AudioSignal(
    val codec: String? = null,
    val mimeType: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val sourceClient: String? = null,
    val loudnessDb: Float? = null,
    val audioSessionId: Int = 0,
    val normalization: String? = null,
    val replayGainDb: Float? = null,
    val localCopy: Boolean = false,
    val outputDevice: String? = null,
    val bitPerfect: Boolean = false,
    val bitDepth: Int? = null,
    val floatPcm: Boolean = false,
    val eqActive: Boolean = false,
    val outputSampleRateHz: Int? = null,
    val outputBitDepth: Int? = null,
    val outputFloatPcm: Boolean = false,
    val outputChannels: Int? = null,
    val outputMixerVerified: Boolean = false,
) {
    fun outputFormatLabel(): String? {
        val rate = outputSampleRateHz?.takeIf { it > 0 }?.let { "$it Hz" }
        val depth = outputBitDepth?.let { if (outputFloatPcm) "$it-bit float" else "$it-bit" }
        val ch = outputChannels?.let { if (it == 2) "Stereo" else if (it == 1) "Mono" else "${it}ch" }
        return listOfNotNull(depth, rate, ch).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
    private val mime get() = mimeType?.substringBefore(';')?.lowercase()
    val isLossless get() = mime in setOf("audio/flac", "audio/x-flac", "audio/alac", "audio/raw")
    val isHiRes get() = isLossless && (bitDepth ?: 0) >= 24 && (sampleRateHz ?: 0) > 48_000
    val qualityClass: String get() = when (mime) {
        "audio/flac", "audio/x-flac", "audio/alac", "audio/raw" ->
            if (isHiRes) "Hi-Res lossless source" else if (mime == "audio/raw") "PCM" else "Lossless source"
        "audio/opus", "audio/vorbis", "audio/mpeg", "audio/mp4a-latm", "audio/aac" -> "Lossy source"
        null -> "Waiting for decoder"
        else -> "Unknown"
    }

    fun badge(): String? {
        val label = when {
            codec?.contains("opus", true) == true || mimeType?.contains("opus", true) == true -> "OPUS"
            codec?.contains("flac", true) == true || mimeType?.contains("flac", true) == true -> "FLAC"
            mimeType == "audio/raw" -> "PCM"
            mimeType == "audio/alac" -> "ALAC"
            codec?.contains("mp4a", true) == true || mimeType == "audio/mp4a-latm" || mimeType == "audio/aac" -> "AAC"
            mimeType?.contains("mpeg", true) == true -> "MP3"
            mimeType?.contains("vorbis", true) == true -> "OGG"
            else -> return null
        }
        val kbps = bitrateKbps?.takeIf { it > 0 }?.let { "$it kbps" }
        val khz = sampleRateHz?.takeIf { it > 0 }?.let {
            val v = it / 1000.0
            if (v % 1.0 == 0.0) "${v.toInt()} kHz" else "${((v * 10).toInt()) / 10.0} kHz"
        }
        if (isLossless) return listOfNotNull(if (isHiRes) "HI-RES $label" else label,
            bitDepth?.let { "$it-bit" }, khz ?: kbps).joinToString(" · ")
        return listOfNotNull(label, kbps ?: khz).joinToString(" · ")
    }
}

/** Adaptive preload and startup buffer tier derived from validated network capabilities. */
enum class NetworkTier(val preloadMs: Long, val startBufferMs: Long, val aheadBufferUs: Long) {
    Offline(0L, 1_000L, 42_000_000L),
    Constrained(0L, 1_000L, 42_000_000L),
    Standard(4_000L, 600L, 32_000_000L),
    Fast(6_000L, 400L, 25_000_000L);

    companion object {
        fun from(online: Boolean, metered: Boolean, bandwidthKbps: Int): NetworkTier = when {
            !online -> Offline
            bandwidthKbps in 1..1_024 -> Constrained
            metered && bandwidthKbps in 1..4_999 -> Constrained
            !metered && (bandwidthKbps <= 0 || bandwidthKbps >= 5_000) -> Fast
            else -> Standard
        }
    }
}

/** Intent of an explicit queue, independent of global playback preferences. */
@kotlinx.serialization.Serializable
enum class QueueMode { Standard, SideB, Offline }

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
    val signal: AudioSignal = AudioSignal(),
    val videoMode: Boolean = false,
    val videoRendered: Boolean = false,
    val videoError: String? = null,
    val videoAspectRatio: Float = 4f / 3f,
    val order: List<Int> = emptyList(),
    val queueGeneration: Long = 0L,
    val queueMode: QueueMode = QueueMode.Standard,
) {
    val current get() = queue.getOrNull(index)
    val hasNext get() = (order.lastOrNull() ?: queue.lastIndex) != index || repeat == Repeat.All
    val hasPrevious get() = (order.firstOrNull() ?: 0) != index || repeat == Repeat.All
}

interface AudioEngine {
    val state: StateFlow<Playback>
    fun play(playlist: Playlist, start: Track, position: Int = playlist.tracks.indexOf(start))

    /** Starts [playlist] from a random playable track and lets the engine shuffle the rest. */
    fun playShuffled(playlist: Playlist) {
        val playable = playlist.tracks.filter { it.hasPlaybackSource() }
        if (playable.isEmpty()) return
        val shuffled = playable.shuffled()
        play(playlist.copy(tracks = shuffled), shuffled.first())
    }

    fun append(track: Track)
    fun next()
    fun previous()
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
    fun setPitch(pitch: Float) {}
    fun setSkipSilence(enabled: Boolean) {}
    fun setLoudnessNormalization(enabled: Boolean) {}
    fun setVideoMode(enabled: Boolean) {}
}

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Downloading(val progress: Int, val title: String = "", val artist: String = "") : DownloadState
    data object Completed : DownloadState
    data class Failed(val message: String, val title: String = "") : DownloadState
}

data class PlaylistDownloadProgress(
    val total: Int,
    val completed: Int = 0,
    val failed: Int = 0,
    val currentTitle: String? = null,
) {
    val finished: Int get() = completed + failed
}

fun downloadKey(track: Track): String = "${track.provider}:${track.id}"
fun Track.isDownloadedLocal(): Boolean = provider == "Device" && id.startsWith("file://")

/** Technical eligibility only. The user must separately confirm permission before starting a download. */
fun Track.canDownloadOffline(source: MusicProvider): Boolean =
    (availability == Availability.Stream || hasLegacySpotifySource()) &&
        provider == source.name && Capability.Download in source.capabilities

// Allow legacy saved Spotify library entries (previously stamped MetadataOnly) to resolve via YouTube.
private fun Track.hasLegacySpotifySource() = provider == "Spotify" && !id.startsWith("sp-")
fun Track.hasPlaybackSource() = hasLegacySpotifySource() || availability != Availability.MetadataOnly

/** Parses total byte length from an HTTP `Content-Range` header (e.g. `bytes 0-524287/3456789`). */
fun parseContentRangeTotal(header: String?): Long {
    if (header.isNullOrBlank()) return -1L
    val slash = header.lastIndexOf('/')
    if (slash < 0 || slash == header.lastIndex) return -1L
    return header.substring(slash + 1).trim().toLongOrNull()?.takeIf { it > 0L } ?: -1L
}

private val COMPILATION_SPAM_REGEX = Regex(
    """\b(?:top\s*(?:100|50|40|20)|top\s+hits(?:\s+music)?(?:\s+spotify)?\s+20\d\d|best\s+\w+\s+songs(?:\s+20\d\d)?|popular\s+english\s+songs|trending\s+music\s+20\d\d|viral\s+hits(?:\s+playlist)?|non[\s-]?stop\s+(?:hits|songs|mix)|jukebox|billboard\s+20\d\d)\b""",
    RegexOption.IGNORE_CASE,
)

fun Track.dedupKey(): String = DiscoveryRotation.recording(this)

/** True for SEO compilation videos that shouldn't pollute Home shelves. */
fun Track.isCompilationSpam(): Boolean = COMPILATION_SPAM_REGEX.containsMatchIn(title)
