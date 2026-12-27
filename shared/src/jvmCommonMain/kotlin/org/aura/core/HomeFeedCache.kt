package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

@Serializable
private data class CachedCollection(
    val id: String,
    val provider: String,
    val kind: String,
    val title: String,
    val subtitle: String = "",
    val artwork: String? = null,
    val url: String,
    val trackCount: Long = -1,
)

@Serializable
private data class CachedHomeSnapshot(
    val savedAtMs: Long,
    val version: Int = 1,
    val tracks: List<Track> = emptyList(),
    val collections: List<CachedCollection> = emptyList(),
)

/**
 * Instant cold-start cache for Home discovery metadata.
 * Stores non-secret catalogue items only — never resolved media URLs, cookies, or headers.
 */
class HomeFeedCache(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): Feed? {
        if (!file.exists()) return null
        return try {
            val snap = json.decodeFromString(CachedHomeSnapshot.serializer(), file.readText())
            if (snap.version < CURRENT_VERSION) {
                runCatching { file.delete() }
                return null
            }
            if (snap.tracks.isEmpty() && snap.collections.isEmpty()) return null
            val collections = snap.collections.mapNotNull { c ->
                val kind = runCatching { CollectionKind.valueOf(c.kind) }.getOrNull() ?: return@mapNotNull null
                MusicCollection(c.id, c.provider, kind, c.title, c.subtitle, c.artwork, c.url, c.trackCount)
            }
            Feed(tracks = snap.tracks, collections = collections, loading = false)
        } catch (_: Exception) {
            runCatching { file.delete() }
            null
        }
    }

    fun save(feed: Feed, nowMs: Long = System.currentTimeMillis()) {
        if (feed.tracks.isEmpty() && feed.collections.isEmpty()) return
        val snap = CachedHomeSnapshot(
            savedAtMs = nowMs,
            version = CURRENT_VERSION,
            tracks = feed.tracks.filter { it.availability != Availability.Local }.take(MAX_TRACKS),
            collections = feed.collections.take(MAX_COLLECTIONS).map { c ->
                CachedCollection(c.id, c.provider, c.kind.name, c.title, c.subtitle, c.artwork, c.url, c.trackCount)
            },
        )
        runCatching {
            file.parentFile?.mkdirs()
            val pending = File(file.parentFile, "${file.name}.tmp")
            pending.writeText(json.encodeToString(CachedHomeSnapshot.serializer(), snap))
            try {
                Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: Exception) {
                Files.move(pending.toPath(), file.toPath(), REPLACE_EXISTING)
            }
        }
    }

    fun clear() {
        runCatching { file.delete() }
    }

    private companion object {
        const val CURRENT_VERSION = 2
        const val MAX_TRACKS = 40
        const val MAX_COLLECTIONS = 16
    }
}
