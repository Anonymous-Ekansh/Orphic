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
    val mode: QueueMode = QueueMode.Standard,
)

@Serializable
data class QueueCursor(val revision: String, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int)

/** Drop only unusable rows, preserving duplicate occurrences and shuffle order by index.
 * If the current row vanished, leave its successor paused at the beginning. */
fun SavedQueue.restorable(point: QueueCursor, usable: (Int) -> Boolean): Pair<SavedQueue, QueueCursor>? {
    val indices = tracks.indices.filter(usable)
    if (indices.isEmpty()) return null
    if (indices.size == tracks.size) return this to point
    val mapped = IntArray(tracks.size) { -1 }
    indices.forEachIndexed { now, old -> mapped[old] = now }
    val sequence = if (point.shuffle) order else tracks.indices.toList()
    val target = sequence.drop(sequence.indexOf(point.index)).firstOrNull { mapped[it] >= 0 }
        ?: sequence.last { mapped[it] >= 0 }
    val saved = SavedQueue(indices.map(tracks::get), order.map { mapped[it] }.filter { it >= 0 }, mode = mode)
    return saved to point.copy(revision = saved.revision, index = mapped[target],
        positionMs = if (target == point.index) point.positionMs else 0L)
}

/** The cursor commits a revision. Never overwrite the referenced queue until its
 * replacement and matching cursor are both durable. Reads legacy queue.json too. */
class QueueStore(root: File) {
    private val playlist = File(root, "queue.json")
    private val alternate = File(root, "queue-next.json")
    private val cursor = File(root, "cursor.json")
    private var revision: String? = null
    private var active: File? = null

    fun read(): Pair<SavedQueue, QueueCursor>? {
        if (!cursor.exists()) return null
        val point = Json.decodeFromString<QueueCursor>(cursor.readText())
        for (file in listOf(playlist, alternate)) {
            if (!file.isFile) continue
            val queue = runCatching { Json.decodeFromString<SavedQueue>(file.readText()) }.getOrNull() ?: continue
            if (queue.revision != point.revision) continue
            if (point.index !in queue.tracks.indices || point.positionMs < 0 || point.repeat !in 0..2 ||
                queue.order.sorted() != queue.tracks.indices.toList()) return null
            active = file
            revision = queue.revision
            return queue to point
        }
        return null
    }

    fun save(queue: SavedQueue, point: QueueCursor) {
        require(queue.revision == point.revision && point.index in queue.tracks.indices &&
            point.positionMs >= 0 && point.repeat in 0..2)
        if (active == null && cursor.isFile) runCatching { read() }
        if (revision == queue.revision) {
            writeAtomicText(cursor, Json.encodeToString(point))
            return
        }
        require(queue.order.sorted() == queue.tracks.indices.toList())
        val target = if (active == playlist) alternate else playlist
        writeAtomicText(target, Json.encodeToString(queue))
        writeAtomicText(cursor, Json.encodeToString(point))
        active?.delete()
        active = target
        revision = queue.revision
    }

    fun clear() {
        revision = null
        active = null
        for (file in listOf(cursor, playlist, alternate)) check(!file.exists() || file.delete())
    }
}
