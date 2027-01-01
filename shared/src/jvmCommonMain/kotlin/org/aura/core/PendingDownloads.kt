package org.aura.core

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json

/** Ordered, user-confirmed batch snapshots. Completed files are the progress ledger. */
class PendingDownloads(private val directory: File) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun path(playlist: Playlist): File {
        val digest = MessageDigest.getInstance("SHA-256")
        fun field(value: String?) {
            digest.update(value.orEmpty().encodeToByteArray())
            digest.update(0.toByte())
        }
        field(playlist.source)
        field(playlist.sourceId)
        field(playlist.name)
        playlist.tracks.forEach { field(downloadKey(it)) }
        return File(directory, digest.digest().joinToString("") { "%02x".format(it) } + ".json")
    }

    fun remember(playlist: Playlist) =
        writeAtomicText(path(playlist), json.encodeToString(Playlist.serializer(), playlist))

    fun finish(playlist: Playlist) { path(playlist).delete() }

    fun pending(): List<Playlist> = directory.listFiles().orEmpty().filter { it.extension == "json" }
        .sortedBy { it.lastModified() }.mapNotNull { file ->
            runCatching { json.decodeFromString(Playlist.serializer(), file.readText()) }
                .getOrNull()?.takeIf { path(it) == file }
        }

    fun clear() { directory.listFiles()?.filter { it.extension == "json" }?.forEach { it.delete() } }
}
