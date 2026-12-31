package org.aura.player

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aura.core.*
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * App-private offline downloader storing audio files inside `filesDir/downloads/`.
 *
 * Uses chunked HTTP `Range` requests (`512 KB` per chunk) so CDN throttling never stalls
 * downloads mid-way, retries transient chunk errors, commits atomically into
 * `filesDir/downloads/`, and registers tracks directly in `DeviceLibrary` (`aura.db`).
 */
class OfflineDownloads(
    context: Context,
    baseClient: OkHttpClient,
    private val youtube: YouTubeProvider,
    private val spotify: SpotifyProvider,
    private val local: LocalAudio,
    private val artworkLoader: ArtworkLoader,
    private val diagnostics: (String) -> Unit = {},
    private val onFileSaved: ((Track, File) -> Unit)? = null,
) {
    private val httpClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val dir = File(context.filesDir, "downloads").apply { mkdirs() }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()

    fun isDownloaded(track: Track): Boolean {
        if (track.isDownloadedLocal()) return runCatching {
            val file = File(Uri.parse(track.id).path.orEmpty())
            isOwnedFile(dir, file) && file.isFile && file.canRead() && file.length() > 0L
        }.getOrDefault(false)
        return existingAudio(dir, downloadKey(track)) != null
    }

    fun isIncomplete(track: Track): Boolean {
        val key = downloadKey(track)
        val state = _states.value[key]
        if (state is DownloadState.Downloading || state is DownloadState.Failed) return true
        val stem = fileStem(key)
        return AUDIO_EXTENSIONS.any { ext ->
            val tmp = File(dir, "$stem.$ext.tmp")
            isOwnedFile(dir, tmp) && tmp.isFile
        }
    }

    private fun stemFor(track: Track): String? {
        if (!track.isDownloadedLocal()) return fileStem(downloadKey(track))
        val file = runCatching { File(Uri.parse(track.id).path.orEmpty()) }.getOrNull() ?: return null
        return if (isOwnedFile(dir, file)) file.nameWithoutExtension else null
    }

    fun existingArtworkUri(track: Track): String? {
        val stem = stemFor(track) ?: return null
        val art = File(dir, "$stem.art")
        return if (isOwnedFile(dir, art) && art.isFile && art.canRead() && art.length() > 0L) {
            Uri.fromFile(art).toString()
        } else null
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

    /** Removes stale `.tmp` files and, when [limitMb] > 0, oldest non-protected app-owned files. */
    fun cleanupWithinBudget(protectedTracks: List<Track>, limitMb: Int): Int {
        val protectedStems = protectedTracks.mapNotNullTo(HashSet()) { stemFor(it) }
        val files = dir.listFiles()?.filter { it.isFile && isOwnedFile(dir, it) }.orEmpty()
        val entries = files.map { file ->
            val isTemp = file.name.endsWith(".tmp")
            val stem = file.name.substringBefore('.')
            OfflineFileEntry(key = stem, sizeBytes = file.length(), lastModifiedMs = file.lastModified(), isTemp = isTemp)
        }
        val toRemove = OfflineStoragePlanner.selectEvictable(entries, protectedStems, limitMb)
        var removed = 0
        for (entry in toRemove) {
            files.filter { file ->
                if (entry.isTemp) file.name.endsWith(".tmp") && file.name.substringBefore('.') == entry.key
                else file.name.substringBefore('.') == entry.key && !file.name.endsWith(".tmp")
            }.forEach { file ->
                if (file.delete()) removed++
            }
        }
        return removed
    }

    fun clearFailed(key: String) {
        _states.update { map ->
            if (map[key] is DownloadState.Failed) map - key else map
        }
    }

    suspend fun download(track: Track): Result<Track> {
        if (track.availability != Availability.Stream && track.provider != SpotifyProvider.NAME) {
            return Result.failure(IllegalStateException("Only online streams can be downloaded."))
        }
        if (!track.canDownloadOffline(youtube) && !track.canDownloadOffline(spotify)) {
            return Result.failure(IllegalStateException("Offline download isn’t available for this source."))
        }
        val key = downloadKey(track)
        if (!inFlight.add(key)) {
            return Result.failure(IllegalStateException("Download already in progress."))
        }
        _states.update { it + (key to DownloadState.Downloading(0, track.title, track.artist.name)) }
        diagnostics("stage=dl_start ref=*${track.id.takeLast(4)} provider=${track.provider}")
        return try {
            val saved = withContext(Dispatchers.IO) {
                val stream = when (track.provider) {
                    YouTubeProvider.NAME -> youtube.resolveStream(track.id, force = false)
                        ?: youtube.resolveStream(track.id, force = true)
                    SpotifyProvider.NAME -> spotify.resolveStream(track) ?: run {
                        if (spotify.matchedYouTubeId(track) != null) {
                            spotify.invalidate(track)
                            spotify.resolveStream(track)
                        } else null
                    }
                    else -> null
                } ?: error("Couldn’t resolve an audio stream for this track.")

                val ext = extensionForMime(stream.mimeType)
                val stem = fileStem(key)
                val target = File(dir, "$stem.$ext")
                val temp = File(dir, "$stem.$ext.tmp")
                if (temp.exists()) temp.delete()

                val totalWritten = downloadChunked(stream, temp) { written, total ->
                    val pct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(0, 99) else 0
                    _states.update { map ->
                        val prev = map[key] as? DownloadState.Downloading
                        if (prev != null && prev.progress == pct) map
                        else map + (key to DownloadState.Downloading(pct, track.title, track.artist.name))
                    }
                }
                if (totalWritten < 1024L) {
                    temp.delete()
                    error("Downloaded file was empty. Please retry.")
                }

                currentCoroutineContext().ensureActive()
                dir.mkdirs()
                try {
                    Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_: Exception) {
                    Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
                }

                val artUri = saveCover(stem, track.artwork)
                val uriString = Uri.fromFile(target).toString()
                onFileSaved?.invoke(track, target)
                local.library.save(
                    uri = uriString,
                    title = track.title,
                    artist = track.artist.name,
                    album = track.album?.title,
                    duration = track.durationMs,
                    artwork = artUri,
                )
                diagnostics("stage=dl_done ref=*${track.id.takeLast(4)} bytes=$totalWritten ext=$ext")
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
            val stem = fileStem(key)
            AUDIO_EXTENSIONS.forEach { File(dir, "$stem.$it.tmp").delete() }
            _states.update { it - key }
            throw cancel
        } catch (error: Exception) {
            val stem = fileStem(key)
            AUDIO_EXTENSIONS.forEach { File(dir, "$stem.$it.tmp").delete() }
            val msg = error.message?.takeIf { it.isNotBlank() } ?: "Download failed."
            diagnostics("stage=dl_err ref=*${track.id.takeLast(4)} err=${error::class.simpleName}")
            _states.update { it + (key to DownloadState.Failed(msg, track.title)) }
            Result.failure(error)
        } finally {
            inFlight.remove(key)
        }
    }

    /**
     * Downloads [stream] using `Range: bytes=start-end` chunks to avoid CDN throttling.
     * Falls back cleanly to single-response streaming if the server returns `200 OK` instead of `206`.
     */
    private suspend fun downloadChunked(
        stream: ResolvedStream,
        temp: File,
        onProgress: (written: Long, total: Long) -> Unit,
    ): Long {
        var offset = 0L
        var total = -1L
        var attempts = 0
        RandomAccessFile(temp, "rw").use { raf ->
            raf.setLength(0L)
            while (total <= 0L || offset < total) {
                currentCoroutineContext().ensureActive()
                val end = if (total > 0L) minOf(offset + CHUNK_BYTES - 1L, total - 1L) else (offset + CHUNK_BYTES - 1L)
                val req = Request.Builder()
                    .url(stream.url)
                    .apply { stream.headers.forEach { (k, v) -> header(k, v) } }
                    .header("Range", "bytes=$offset-$end")
                    .build()

                val outcome = try {
                    httpClient.newCall(req).execute().use { res ->
                        when (res.code) {
                            206 -> {
                                val header = res.header("Content-Range").orEmpty()
                                val rangeTotal = parseContentRangeTotal(header)
                                val rangeEnd = header.substringAfter('-').substringBefore('/').toLongOrNull()
                                if (!header.startsWith("bytes $offset-") || rangeEnd == null ||
                                    rangeEnd !in offset..end || rangeTotal <= rangeEnd ||
                                    (total > 0L && total != rangeTotal)) throw IOException("Invalid audio range")
                                total = rangeTotal
                                val body = res.body ?: throw IOException("Empty chunk body")
                                raf.seek(offset)
                                val buf = ByteArray(16 * 1024)
                                var chunkRead = 0L
                                body.byteStream().use { input ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buf)
                                        if (read < 0) break
                                        raf.write(buf, 0, read)
                                        chunkRead += read
                                    }
                                }
                                if (chunkRead != rangeEnd - offset + 1L) throw IOException("Incomplete audio range")
                                offset += chunkRead
                                onProgress(offset, total)
                                attempts = 0
                                false
                            }
                            200 -> {
                                if (offset > 0L) throw IOException("Unexpected 200 during range download")
                                val body = res.body ?: throw IOException("Empty response body")
                                val length = body.contentLength()
                                if (length > 0L) total = length
                                raf.seek(0L)
                                val buf = ByteArray(16 * 1024)
                                var readTotal = 0L
                                body.byteStream().use { input ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buf)
                                        if (read < 0) break
                                        raf.write(buf, 0, read)
                                        readTotal += read
                                        onProgress(readTotal, total)
                                    }
                                }
                                if (total > 0L && readTotal != total) throw IOException("Response ended early")
                                offset = readTotal
                                true
                            }
                            416 -> throw IOException("Incomplete offline transfer")
                            else -> throw IOException("Download failed (HTTP ${res.code}).")
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: IOException) {
                    raf.setLength(offset)
                    attempts++
                    if (attempts >= MAX_CHUNK_RETRIES) throw err
                    delay(400L * attempts)
                    false
                }
                if (outcome) break
            }
        }
        return offset
    }

    /** Removes a downloaded track from disk and `aura.db` (`local_file`). */
    suspend fun remove(track: Track) = withContext(Dispatchers.IO) {
        if (track.isDownloadedLocal()) {
            val path = runCatching { Uri.parse(track.id).path }.getOrNull()
            if (!path.isNullOrBlank()) {
                val file = File(path)
                if (isOwnedFile(dir, file)) {
                    val stem = file.nameWithoutExtension
                    runCatching { file.delete() }
                    val art = File(dir, "$stem.art")
                    if (isOwnedFile(dir, art)) runCatching { art.delete() }
                }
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

    companion object {
        fun existingAudio(root: File, key: String): File? {
            val stem = fileStem(key)
            return AUDIO_EXTENSIONS.asSequence().map { File(root, "$stem.$it") }
                .firstOrNull { it.isFile && it.canRead() && it.length() > 0 && isOwnedFile(root, it) }
        }

        internal fun fileStem(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(24)
        }

        const val CHUNK_BYTES = 512L * 1024L
        const val MAX_CHUNK_RETRIES = 3
        val AUDIO_EXTENSIONS = listOf("m4a", "webm", "ogg", "flac", "mp3", "wav")
    }
}
