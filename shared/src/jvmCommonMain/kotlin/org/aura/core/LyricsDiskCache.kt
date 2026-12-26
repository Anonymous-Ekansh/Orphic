package org.aura.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Bounded atomic on-disk cache for fetched lyrics so repeat listens work offline and
 * reduce requests to LRCLIB. Stores up to [maxEntries] tracks in insertion/recency order.
 */
class LyricsDiskCache(
    private val file: File,
    private val maxEntries: Int = 80,
) : LyricsCache {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var entries: LinkedHashMap<String, Lyrics>? = null

    private fun loadLocked(): LinkedHashMap<String, Lyrics> {
        entries?.let { return it }
        val loaded = LinkedHashMap<String, Lyrics>()
        if (file.exists()) {
            runCatching {
                val map = json.decodeFromString<Map<String, Lyrics>>(file.readText())
                loaded.putAll(map)
            }
        }
        entries = loaded
        return loaded
    }

    override fun get(key: String): Lyrics? = synchronized(lock) {
        loadLocked()[key]
    }

    override fun put(key: String, lyrics: Lyrics) = synchronized(lock) {
        val map = loadLocked()
        map.remove(key)
        map[key] = lyrics
        while (map.size > maxEntries) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString<Map<String, Lyrics>>(map))
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            runCatching {
                val temp = File(file.parentFile, "${file.name}.tmp")
                if (temp.exists()) Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        Unit
    }

    fun clear() = synchronized(lock) {
        entries = LinkedHashMap()
        runCatching { file.delete() }
        Unit
    }

    fun count(): Int = synchronized(lock) { loadLocked().size }
}
