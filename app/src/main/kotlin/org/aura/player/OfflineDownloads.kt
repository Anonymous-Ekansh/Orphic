package org.aura.player

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aura.core.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * App-private offline downloader storing audio files inside `filesDir/downloads/`.
 * Downloaded tracks are registered directly in `DeviceLibrary` (`aura.db` `local_file`)
 * so they appear under Library -> On device and play offline with zero extra storage permissions.
 */
class OfflineDownloads(
    context: Context,
    private val httpClient: OkHttpClient,
    private val youtube: YouTubeProvider,
    private val spotify: SpotifyProvider,
    private val local: LocalAudio,
    private val artworkLoader: ArtworkLoader,
) {
    private val dir = File(context.filesDir, "downloads").apply { mkdirs() }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()

    init {
        refreshCompletedIndex()
    }

    /** Rebuilds the completed state map from existing files on disk after cold start. */
    fun refreshCompletedIndex() {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".art") }
            .orEmpty()
        if (files.isEmpty()) return
        // Files are named by `<sha256(provider:id)>.<ext>`; track UI checks both `states` and file existence.
    }

    fun isDownloaded(track: Track): Boolean {
        if (track.isDownloadedLocal()) return runCatching { File(Uri.parse(track.id).path.orEmpty()).isFile }.getOrDefault(false)
        val stem = fileStem(downloadKey(track))
        return AUDIO_EXTENSIONS.any { ext -> File(dir, "$stem.$ext").isFile }
    }

    fun stateFor(track: Track): DownloadState {
        val key = downloadKey(track)
        _states.value[key]?.let { return it }
        return if (isDownloaded(track)) DownloadState.Completed else DownloadState.Idle
    }

    fun count(): Int = dir.listFiles()
        ?.count { it.isFile && AUDIO_EXTENSIONS.any { ext -> it.name.endsWith(".$ext") } }
        ?: 0

    fun storageBytes(): Long = dir.listFiles()
        ?.filter { it.isFile }
        ?.sumOf { it.length() }
        ?: 0L

    fun storageSummary(): String {
        val files = count()
        val mb = storageBytes() / (1024.0 * 1024.0)
        val size = if (mb < 0.1) "0 MB" else String.format(Locale.US, "%.1f MB", mb)
        return if (files == 0) "No offline downloads" else "$files song${if (files == 1) "" else "s"} · $size"
    }

    suspend fun download(track: Track): Result<Track> {
        if (track.availability != Availability.Stream) {
            return Result.failure(IllegalStateException("Only online streams can be downloaded."))
        }
        val key = downloadKey(track)
        if (!inFlight.add(key)) {
            return Result.failure(IllegalStateException("Download already in progress."))
        }
        _states.update { it + (key to DownloadState.Downloading(0)) }
        return try {
            val saved = withContext(Dispatchers.IO) {
                val stream = when (track.provider) {
                    YouTubeProvider.NAME -> youtube.resolveStream(track.id)
                    SpotifyProvider.NAME -> spotify.resolveStream(track)
                    else -> null
                } ?: error("Couldn’t resolve an audio stream for this track.")

                val ext = extensionForMime(stream.mimeType)
                val stem = fileStem(key)
                val target = File(dir, "$stem.$ext")
                val temp = File(dir, "$stem.$ext.tmp")

                val req = Request.Builder().url(stream.url).apply {
                    stream.headers.forEach { (k, v) -> header(k, v) }
                }.build()

                httpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) error("Download failed (HTTP ${res.code}).")
                    val body = res.body ?: error("Empty response while downloading.")
                    val total = body.contentLength()
                    var written = 0L
                    var lastPct = -1
                    body.byteStream().use { input ->
                        temp.outputStream().use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                out.write(buf, 0, read)
                                written += read
                                if (total > 0L) {
                                    val pct = ((written * 100L) / total).toInt().coerceIn(0, 99)
                                    if (pct != lastPct && (pct == 0 || pct == 99 || pct - lastPct >= 4)) {
                                        lastPct = pct
                                        _states.update { it + (key to DownloadState.Downloading(pct)) }
                                    }
                                }
                            }
                        }
                    }
                    if (written < 1024L || (total > 0L && written < total)) {
                        temp.delete()
                        error("Download ended early. Please retry.")
                    }
                }

                // Remove any previous format file for the same track before committing.
                AUDIO_EXTENSIONS.forEach { oldExt ->
                    val old = File(dir, "$stem.$oldExt")
                    if (old != target && old.exists()) old.delete()
                }
                dir.mkdirs()
                try {
                    Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_: Exception) {
                    Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
                }

                val artUri = saveCover(stem, track.artwork)
                val uriString = Uri.fromFile(target).toString()
                local.library.save(
                    uri = uriString,
                    title = track.title,
                    artist = track.artist.name,
                    album = track.album?.title,
                    duration = track.durationMs,
                    artwork = artUri,
                )
                Track(
                    id = uriString,
                    provider = local.library.name,
                    title = track.title,
                    artist = track.artist,
                    album = track.album,
                    durationMs = track.durationMs,
                    artwork = artUri ?: track.artwork,
                    availability = Availability.Local,
                    credit = track.credit,
                )
            }
            _states.update { it + (key to DownloadState.Completed) }
            Result.success(saved)
        } catch (cancel: CancellationException) {
            _states.update { it - key }
            throw cancel
        } catch (error: Exception) {
            val stem = fileStem(key)
            AUDIO_EXTENSIONS.forEach { File(dir, "$stem.$it.tmp").delete() }
            val msg = error.message ?: "Download failed."
            _states.update { it + (key to DownloadState.Failed(msg)) }
            Result.failure(error)
        } finally {
            inFlight.remove(key)
        }
    }

    /** Removes a downloaded track from disk and `aura.db` (`local_file`). */
    suspend fun remove(track: Track) = withContext(Dispatchers.IO) {
        if (track.isDownloadedLocal()) {
            val path = runCatching { Uri.parse(track.id).path }.getOrNull()
            if (!path.isNullOrBlank()) {
                val file = File(path)
                val stem = file.nameWithoutExtension
                runCatching { file.delete() }
                runCatching { File(dir, "$stem.art").delete() }
            }
            local.library.forget(track.id)
        } else {
            val stem = fileStem(downloadKey(track))
            AUDIO_EXTENSIONS.forEach { ext ->
                val f = File(dir, "$stem.$ext")
                if (f.exists()) {
                    local.library.forget(Uri.fromFile(f).toString())
                    f.delete()
                }
            }
            File(dir, "$stem.art").delete()
            _states.update { it - downloadKey(track) }
        }
    }

    suspend fun clearAll(): Int = withContext(Dispatchers.IO) {
        var removed = 0
        dir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val uri = Uri.fromFile(file).toString()
                if (AUDIO_EXTENSIONS.any { file.name.endsWith(".$it") }) {
                    local.library.forget(uri)
                    removed++
                }
                file.delete()
            }
        }
        _states.value = emptyMap()
        removed
    }

    private fun saveCover(stem: String, url: String?): String? {
        if (url.isNullOrBlank()) return null
        val bmp = artworkLoader.loadBlocking(url, 512) ?: return null
        return runCatching {
            val artFile = File(dir, "$stem.art")
            val temp = File(dir, "$stem.art.tmp")
            temp.outputStream().use { out ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
            }
            try {
                Files.move(temp.toPath(), artFile.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(temp.toPath(), artFile.toPath(), REPLACE_EXISTING)
            }
            Uri.fromFile(artFile).toString()
        }.getOrNull()
    }

    private fun extensionForMime(mime: String?): String {
        val clean = mime?.substringBefore(';')?.lowercase(Locale.US).orEmpty()
        return when {
            clean.contains("webm") || clean.contains("opus") -> "webm"
            clean.contains("ogg") -> "ogg"
            clean.contains("flac") -> "flac"
            clean.contains("mpeg") || clean.contains("mp3") -> "mp3"
            clean.contains("wav") -> "wav"
            else -> "m4a"
        }
    }

    private fun fileStem(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        val AUDIO_EXTENSIONS = listOf("m4a", "webm", "ogg", "flac", "mp3", "wav")
    }
}
