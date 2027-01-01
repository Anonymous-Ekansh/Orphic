package org.aura.player

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

    // Only one writer or eviction can change the byte ledger at a time.
    private val filesLock = Mutex()
    private val app = context.applicationContext as AuraApp
    private val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)

    fun blockedReason(): String? {
        val s = app.preferences
        if (!s.offlineMode && connectivity?.activeNetwork == null) return "Waiting for a network connection."
        return OfflineStoragePlanner.canStartDownload(s.offlineMode, s.wifiOnlyDownloads,
            s.wifiOnlyDownloads && connectivity?.isActiveNetworkMetered != false, 0L, 0).reason
    }

    private fun ensureNetwork() {
        blockedReason()?.let { throw IllegalStateException(it) }
    }

    private fun remainingBytes(): Long {
        val mb = app.preferences.downloadStorageLimitMb
        return if (mb <= 0) Long.MAX_VALUE else mb * 1_048_576L - storageBytes()
    }

    private fun makeRoom(bytes: Long, incoming: String, reserved: Set<String>) {
        val s = app.preferences
        if (s.downloadStorageLimitMb <= 0) return
        val limit = s.downloadStorageLimitMb * 1_048_576L
        check(bytes <= limit) { "This song exceeds your download budget." }
        var needed = bytes - remainingBytes()
        if (needed <= 0L) return
        if (s.smartOfflineCleanup) {
            val protected = (s.favourites + s.playlists.flatMap { it.tracks } + listOfNotNull(app.playingTrack))
                .mapNotNullTo(hashSetOf(incoming)) { stemFor(it) }
            val groups = dir.listFiles().orEmpty().filter {
                it.isFile && isOwnedFile(dir, it) && it.extension in AUDIO_EXTENSIONS + listOf("art", "source") &&
                    it.nameWithoutExtension !in protected && it.nameWithoutExtension !in reserved
            }.groupBy { it.nameWithoutExtension }.values.sortedBy { group -> group.maxOf { it.lastModified() } }
            if (groups.sumOf { group -> group.sumOf { it.length() } } >= needed) {
                for (group in groups) {
                    if (needed <= 0L || app.preferences !== s) break
                    if (app.playingTrack?.let(::stemFor) == group.first().nameWithoutExtension) continue
                    for (file in group) {
                        val length = file.length()
                        if (!file.delete()) continue
                        needed -= length
                        if (file.extension in AUDIO_EXTENSIONS) local.library.forget(Uri.fromFile(file).toString())
                    }
                    _states.update { states -> states.filterKeys { fileStem(it) != group.first().nameWithoutExtension } }
                    app.libraryRevision.value++
                }
            }
        }
        check(needed <= 0L) { "Download budget reached. Free space or raise the limit." }
    }

    suspend fun reconcile() = withContext(Dispatchers.IO) {
        filesLock.withLock {
            val cutoff = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(24)
            dir.listFiles().orEmpty().filter {
                it.isFile && isOwnedFile(dir, it) && it.extension == "tmp" && it.lastModified() < cutoff
            }.forEach { it.delete() }
            for (track in local.library.indexedTracks()) {
                if (track.isDownloadedLocal() && stemFor(track) != null && !isDownloaded(track)) local.library.forget(track.id)
            }
        }
    }

    fun clearFailed(key: String) {
        _states.update { map ->
            if (map[key] is DownloadState.Failed) map - key else map
        }
    }

    fun reservedFiles(playlist: Playlist): Set<String> = playlist.tracks.mapNotNullTo(hashSetOf(), ::stemFor)

    suspend fun download(track: Track, reserved: Set<String> = emptySet()): Result<Track> = withContext(Dispatchers.IO) {
        filesLock.withLock {
            if (isDownloaded(track)) Result.success(track) else downloadLocked(track, reserved)
        }
    }

    private suspend fun downloadLocked(track: Track, reserved: Set<String>): Result<Track> {
        if (track.availability != Availability.Stream && track.provider != SpotifyProvider.NAME) {
            return Result.failure(IllegalStateException("Only online streams can be downloaded."))
        }
        if (!track.canDownloadOffline(youtube) && !track.canDownloadOffline(spotify)) {
            return Result.failure(IllegalStateException("Offline download isn’t available for this source."))
        }
        val key = downloadKey(track)
        _states.update { it + (key to DownloadState.Downloading(0, track.title, track.artist.name)) }
        diagnostics("stage=dl_start ref=*${track.id.takeLast(4)} provider=${track.provider}")
        return try {
            val saved = withContext(Dispatchers.IO) {
                ensureNetwork()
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

                val recording = if (track.provider == SpotifyProvider.NAME)
                    spotify.matchedYouTubeId(track) ?: error("No confirmed recording for this download.")
                else track.id
                check(Capability.Download in youtube.capabilities && recording.isNotBlank()) {
                    "The audio source does not support downloads."
                }
                val ext = extensionForMime(stream.mimeType)
                val stem = fileStem(key)
                val target = File(dir, "$stem.$ext")
                val temp = File(dir, "$stem.$ext.tmp")
                if (temp.exists()) temp.delete()

                val totalWritten = downloadChunked(stream, temp, stem, reserved) { written, total ->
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

                val sourceKey = "${youtube.name}:$recording"
                if (remainingBytes() >= sourceKey.length) runCatching { writeAtomicText(File(dir, "$stem.source"), sourceKey) }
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
                runCatching { onFileSaved?.invoke(track, target) }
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
        }
    }

    /**
     * Downloads [stream] using `Range: bytes=start-end` chunks to avoid CDN throttling.
     * Falls back cleanly to single-response streaming if the server returns `200 OK` instead of `206`.
     */
    private suspend fun downloadChunked(
        stream: ResolvedStream,
        temp: File,
        stem: String,
        reserved: Set<String>,
        onProgress: (written: Long, total: Long) -> Unit,
    ): Long {
        var offset = 0L
        var total = -1L
        var attempts = 0
        var available = Long.MAX_VALUE
        var policy = app.preferences
        fun admit(expected: Long) {
            ensureNetwork()
            makeRoom(expected.coerceAtLeast(1L), stem, reserved)
            available = remainingBytes()
            policy = app.preferences
        }
        fun checkBytes(end: Long) {
            if (app.preferences !== policy) {
                policy = app.preferences
                available = remainingBytes().let { if (it == Long.MAX_VALUE) it else it + temp.length() }
            }
            check(end <= available) { "Download storage budget reached." }
        }
        RandomAccessFile(temp, "rw").use { raf ->
            raf.setLength(0L)
            while (total <= 0L || offset < total) {
                currentCoroutineContext().ensureActive()
                ensureNetwork()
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
                                if (total < 0) admit(rangeTotal)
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
                                        if (chunkRead + read > rangeEnd - offset + 1L) throw IOException("Oversized audio range")
                                        checkBytes(raf.filePointer + read)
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
                                admit(length)
                                if (length > 0L) total = length
                                raf.seek(0L)
                                val buf = ByteArray(16 * 1024)
                                var readTotal = 0L
                                body.byteStream().use { input ->
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buf)
                                        if (read < 0) break
                                        checkBytes(raf.filePointer + read)
                                        raf.write(buf, 0, read)
                                        if (readTotal / CHUNK_BYTES != (readTotal + read) / CHUNK_BYTES) ensureNetwork()
                                        readTotal += read
                                        onProgress(readTotal, total)
                                    }
                                }
                                if (total > 0L && readTotal != total) throw IOException("Response ended early")
                                offset = readTotal
                                true
                            }
                            401, 403, 404, 410, 451 -> error("This recording is unavailable for download.")
                            416 -> error("Incomplete offline transfer")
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
    suspend fun remove(track: Track) = withContext(Dispatchers.IO) { filesLock.withLock {
        stemFor(track)?.let { File(dir, "$it.source").delete() }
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

    }

    suspend fun clearAll(): Int = withContext(Dispatchers.IO) { filesLock.withLock {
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
    } }

    private fun saveCover(stem: String, url: String?): String? {
        if (url.isNullOrBlank()) return null
        val bmp = artworkLoader.loadBlocking(url, 512) ?: return null
        return runCatching {
            val artFile = File(dir, "$stem.art")
            val temp = File(dir, "$stem.art.tmp")
            temp.outputStream().use { out ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
            }
            if (remainingBytes() < 0) {
                temp.delete()
                return null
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
