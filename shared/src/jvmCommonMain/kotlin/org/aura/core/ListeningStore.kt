package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.encodeToJsonElement
import java.net.URI
import java.io.File

@Serializable
data class BackupEnvelope(
    val format: String = ListeningStore.BACKUP_FORMAT,
    val version: Int = ListeningStore.BACKUP_VERSION,
    val exportedAtMs: Long = 0L,
    val library: Listening,
)

data class BackupPreview(
    val library: Listening,
    val version: Int,
    val legacy: Boolean,
    val exportedAtMs: Long = 0L,
) {
    val isEmpty: Boolean
        get() = library.favourites.isEmpty() && library.playlists.isEmpty() && library.recent.isEmpty()
}

/** Private UI metadata only. Never persist resolved media URLs or request headers. */
class ListeningStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun read(): Listening = if (file.exists()) decode(file.readText()) else Listening(setupComplete = false)
    fun encode(value: Listening): String = json.encodeToString(Listening.serializer(), value)
    fun decode(text: String): Listening = json.decodeFromString(Listening.serializer(), text)
    fun write(value: Listening) = synchronized(writeLock) {
        writeAtomicText(file, encode(value))
    }

    // A previous Activity may finish its disk commit after a new model read the file.
    fun compareAndWrite(expected: Listening, value: Listening): Boolean = synchronized(writeLock) {
        if (read() != expected) return@synchronized false
        write(value)
        true
    }

    fun encodeBackup(value: Listening, exportedAtMs: Long = System.currentTimeMillis()): String =
        backupJson.encodeToString(
            BackupEnvelope.serializer(),
            BackupEnvelope(format = BACKUP_FORMAT, version = BACKUP_VERSION, exportedAtMs = exportedAtMs, library = value),
        ).also {
            require(it.encodeToByteArray().size <= MAX_BACKUP_BYTES) { "Library exceeds the backup size limit." }
        }

    /**
     * Validates a user-selected backup file without modifying existing data.
     * Supports versioned `orphic-backup` envelopes (including deliberately empty exports)
     * and legitimate legacy raw `Listening` JSON files containing recognized schema keys.
     */
    fun decodeBackup(text: String): Result<BackupPreview> {
        if (text.isBlank()) {
            return Result.failure(IllegalArgumentException("That backup file is empty."))
        }
        val bytes = text.encodeToByteArray()
        if (bytes.size > MAX_BACKUP_BYTES) {
            return Result.failure(IllegalArgumentException("That backup file is too large (limit 10 MB)."))
        }
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
                ?: return Result.failure(IllegalArgumentException("That file is not a valid Orphic backup."))
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("That file is not valid JSON."))
        }

        val preview = try {
            if ("format" in root) {
                require(root["format"] == JsonPrimitive(BACKUP_FORMAT))
                val version = (root["version"] as? JsonPrimitive)?.intOrNull
                if (version != BACKUP_VERSION) {
                    return Result.failure(IllegalArgumentException("Missing or unsupported Orphic backup version."))
                }
                val backup = backupJson.decodeFromJsonElement(BackupEnvelope.serializer(), root)
                require(backup.exportedAtMs > 0)
                // V1 always writes every field. Missing defaults, wrong types and unknown keys
                // must not silently turn a damaged document into an empty library.
                // Newer releases added recommendation and lyrics translation fields;
                // older exports may omit only those.
                val rootLibrary = root["library"] as? JsonObject
                require(rootLibrary != null)
                val encodedRoot = backupJson.encodeToJsonElement(BackupEnvelope.serializer(), backup) as JsonObject
                val encodedLibrary = encodedRoot["library"] as JsonObject
                val compatibleLibrary = JsonObject(
                    encodedLibrary.filterKeys { key -> key !in OPTIONAL_FIELDS || key in rootLibrary.keys }
                )
                require(compatibleLibrary == rootLibrary)
                BackupPreview(backup.library, version, false, backup.exportedAtMs)
            } else {
                // Old exports omitted defaults and had no marker. Require actual library data.
                require(root.keys.all { it in legacyKeys })
                val legacy = json.decodeFromJsonElement(Listening.serializer(), root)
                require(legacy.playlists.isNotEmpty() || legacy.favourites.isNotEmpty() || legacy.recent.isNotEmpty())
                BackupPreview(legacy, 0, true)
            }
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("Incomplete or unrecognized Orphic backup."))
        }

        validateLibrary(preview.library)?.let { reason ->
            return Result.failure(IllegalArgumentException(reason))
        }
        return Result.success(preview)
    }

    private fun validateLibrary(lib: Listening): String? {
        if (lib.playbackSpeed !in 0.5f..2.5f) return "Backup contains an invalid playback speed."
        if (lib.playbackPitch !in 0.5f..2.0f) return "Backup contains an invalid playback pitch."
        if (lib.bassBoost !in 0..1000) return "Backup contains an invalid bass boost value."
        if (lib.eqBands.size != 5 || lib.eqBands.any { it !in -1000..1000 }) {
            return "Backup contains invalid equalizer settings."
        }
        if (lib.preferredLanguages.any { MusicLanguage.fromKey(it) == null }) {
            return "Backup contains invalid language preferences."
        }
        if (lib.preferredGenres.any { MusicGenre.fromKey(it) == null }) {
            return "Backup contains invalid genre preferences."
        }
        if (lib.lyricsTranslationLanguage != null &&
            LyricsTranslationLanguages.find(lib.lyricsTranslationLanguage) == null
        ) {
            return "Backup contains an invalid lyrics translation language."
        }
        fun validateTrack(track: Track): String? {
            if (track.id.isBlank() || track.provider.isBlank() || track.title.isBlank()) {
                return "Backup contains a track with missing metadata."
            }
            if (track.durationMs < 0 || track.artist.name.isBlank()) return "Invalid track details."
            if (track.provider == "Device") {
                val uri = runCatching { URI(track.id) }.getOrNull()
                val local = when (uri?.scheme) {
                    "content" -> !uri.authority.isNullOrBlank()
                    "file" -> uri.authority == null && uri.path?.let { path ->
                        isOwnedFile(file.absoluteFile.parentFile!!.resolve("downloads"), File(path))
                    } == true
                    else -> false
                }
                if (!local || track.availability == Availability.Stream) return "Invalid local audio reference."
            } else if (track.availability == Availability.Local || ':' in track.id) {
                return "Invalid provider reference."
            }
            if (listOfNotNull(track.credit?.page, track.credit?.licenseUrl).any { !it.startsWith("https://") }) {
                return "Invalid track source link."
            }
            return null
        }
        lib.favourites.forEach { validateTrack(it)?.let { err -> return err } }
        lib.recent.forEach { validateTrack(it)?.let { err -> return err } }
        val names = mutableSetOf<String>()
        for (pl in lib.playlists) {
            if (!names.add(pl.name)) return "Backup has duplicate playlist names."
            if ((pl.source == null) != (pl.sourceId == null)) return "Incomplete playlist source."
            if (pl.name.isBlank()) return "Backup contains a playlist with an empty name."
            pl.tracks.forEach { validateTrack(it)?.let { err -> return err } }
        }
        return null
    }

    companion object {
        const val BACKUP_FORMAT = "orphic-backup"
        const val BACKUP_VERSION = 1
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024
        private val writeLock = Any()
        private val backupJson = Json { encodeDefaults = true }
        private val OPTIONAL_FIELDS = setOf(
            "customAccentHex", "dynamicColors", "hapticsEnabled", "hiddenNavTabs",
            "lyricsTranslationLanguage", "mobileAudioQuality", "cachePermissionConfirmed",
            "sponsorBlockEnabled", "autoplayEnabled", "lastFmEnabled",
            "strictDiscoveryMode", "offlineMode", "wifiOnlyDownloads",
            "downloadStorageLimitMb", "smartOfflineCleanup", "predictiveOfflineMixes",
            "lockScreenLyrics", "animatedArtwork",
            "adventure", "preferredLanguages", "preferredGenres",
        )
        private val legacyKeys by lazy {
            backupJson.encodeToJsonElement(Listening.serializer(), Listening()).let {
                (it as JsonObject).keys + setOf("snow", "playerStyle")
            }
        }
    }
}
