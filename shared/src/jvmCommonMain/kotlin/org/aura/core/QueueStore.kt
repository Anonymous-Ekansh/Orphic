package org.aura.core

import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedQueue(
    val tracks: List<Track>,
    val order: List<Int>,
    val revision: String = UUID.randomUUID().toString(),
)

@Serializable
data class QueueCursor(val revision: String, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int)

/** A checkpoint normally writes only a small cursor. A crash between commits cannot
 * apply an old position to a new queue, even for duplicate recordings. */
class QueueStore(root: File) {
    private val playlist = File(root, "queue.json")
    private val cursor = File(root, "cursor.json")
    private var revision: String? = null

    fun read(): Pair<SavedQueue, QueueCursor>? {
        if (!playlist.exists() || !cursor.exists()) return null
        val queue = Json.decodeFromString<SavedQueue>(playlist.readText())
        val point = Json.decodeFromString<QueueCursor>(cursor.readText())
        if (queue.revision != point.revision || point.index !in queue.tracks.indices ||
            point.positionMs < 0 || point.repeat !in 0..2 ||
            queue.order.sorted() != queue.tracks.indices.toList()) return null
        revision = queue.revision
        return queue to point
    }

    fun save(queue: SavedQueue, point: QueueCursor) {
        require(queue.revision == point.revision)
        if (revision != queue.revision) {
            writeAtomicText(playlist, Json.encodeToString(queue))
            revision = queue.revision
        }
        writeAtomicText(cursor, Json.encodeToString(point))
    }

    fun clear() {
        revision = null
        for (file in listOf(cursor, playlist)) check(!file.exists() || file.delete())
    }
}
