package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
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
    private val backupJson = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun read(): Listening = if (file.exists()) decode(file.readText()) else Listening(setupComplete = false)
    fun encode(value: Listening): String = json.encodeToString(Listening.serializer(), value)
    fun decode(text: String): Listening = json.decodeFromString(Listening.serializer(), text)
    fun write(value: Listening) = writeAtomicText(file, encode(value))

    fun encodeBackup(value: Listening, exportedAtMs: Long = System.currentTimeMillis()): String =
        backupJson.encodeToString(
            BackupEnvelope.serializer(),
            BackupEnvelope(format = BACKUP_FORMAT, version = BACKUP_VERSION, exportedAtMs = exportedAtMs, library = value),
        )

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

        val formatEl = root["format"]
        val preview = if (formatEl != null) {
            val format = (formatEl as? JsonPrimitive)?.contentOrNull
            if (format != BACKUP_FORMAT) {
                return Result.failure(IllegalArgumentException("That file is not an Orphic backup."))
            }
            val version = (root["version"] as? JsonPrimitive)?.intOrNull
                ?: return Result.failure(IllegalArgumentException("Backup version is missing or invalid."))
            if (version !in 1..BACKUP_VERSION) {
                return Result.failure(IllegalArgumentException("Backup version $version isn’t supported by this app."))
            }
            val libraryObj = root["library"] as? JsonObject
                ?: return Result.failure(IllegalArgumentException("Backup library data is missing or corrupted."))
            val decoded = try {
                json.decodeFromJsonElement(Listening.serializer(), libraryObj)
            } catch (_: Exception) {
                return Result.failure(IllegalArgumentException("Backup contents are corrupted or invalid."))
            }
            val exportedAt = (root["exportedAtMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
            BackupPreview(library = decoded, version = version, legacy = false, exportedAtMs = exportedAt)
        } else {
            val hasRecognizedKey = root.keys.any { it in LEGACY_KEYS }
            if (!hasRecognizedKey) {
                return Result.failure(IllegalArgumentException("That file is not an Orphic backup."))
            }
            val decoded = try {
                json.decodeFromJsonElement(Listening.serializer(), root.jsonObject)
            } catch (_: Exception) {
                return Result.failure(IllegalArgumentException("Backup contents are corrupted or invalid."))
            }
            BackupPreview(library = decoded, version = 0, legacy = true)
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
        fun validateTrack(track: Track): String? {
            if (track.id.isBlank() || track.provider.isBlank() || track.title.isBlank()) {
                return "Backup contains a track with missing metadata."
            }
            if (track.id.startsWith("file:", ignoreCase = true) && track.id.contains("..")) {
                return "Backup contains an unsafe local file reference."
            }
            return null
        }
        lib.favourites.forEach { validateTrack(it)?.let { err -> return err } }
        lib.recent.forEach { validateTrack(it)?.let { err -> return err } }
        for (pl in lib.playlists) {
            if (pl.name.isBlank()) return "Backup contains a playlist with an empty name."
            pl.tracks.forEach { validateTrack(it)?.let { err -> return err } }
        }
        return null
    }

    companion object {
        const val BACKUP_FORMAT = "orphic-backup"
        const val BACKUP_VERSION = 1
        const val MAX_BACKUP_BYTES = 10 * 1024 * 1024
        private val LEGACY_KEYS = setOf(
            "favourites", "playlists", "recent", "searchHistory", "librarySort",
            "themeMode", "accent", "motionMode", "eqPreset", "eqBands",
            "audioQuality", "playbackSpeed", "playbackPitch", "setupComplete",
            "hiddenTrackKeys", "hiddenArtists", "autoplayEnabled",
        )
    }
}
