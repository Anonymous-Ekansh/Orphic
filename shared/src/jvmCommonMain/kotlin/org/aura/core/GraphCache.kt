package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedMbid(
    val mbid: String? = null,
    val genres: List<String> = emptyList(),
    val fetchedAtMs: Long,
)

@Serializable
data class CachedEdges(
    val edges: List<ArtistEdge> = emptyList(),
    val fetchedAtMs: Long,
)

@Serializable
data class CachedNeighborhood(
    val neighborhood: ArtistNeighborhood,
    val fetchedAtMs: Long,
)

@Serializable
private data class GraphCacheSnapshot(
    val version: Int = 2,
    val mbids: Map<String, CachedMbid> = emptyMap(),
    val similarEdges: Map<String, CachedEdges> = emptyMap(),
    val neighborhoods: Map<String, CachedNeighborhood> = emptyMap(),
)

/**
 * Atomic, bounded disk cache (`graph_cache.json`) for rebuildable recommendation graph metadata:
 * - Wikidata artist -> MusicBrainz MBID + P136 genres (30d hit / 7d negative miss)
 * - ListenBrainz Labs similar-artist edges (14d TTL)
 * - Spotify artist neighborhoods (24h TTL, metadata only — never stream URLs or tokens)
 */
class GraphCache(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var loaded = false
    private val mbids = LinkedHashMap<String, CachedMbid>()
    private val similarEdges = LinkedHashMap<String, CachedEdges>()
    private val neighborhoods = LinkedHashMap<String, CachedNeighborhood>()

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        try {
            val snap = json.decodeFromString(GraphCacheSnapshot.serializer(), file.readText())
            if (snap.version < CURRENT_VERSION) {
                runCatching { file.delete() }
                return
            }
            mbids.putAll(snap.mbids)
            similarEdges.putAll(snap.similarEdges)
            neighborhoods.putAll(snap.neighborhoods)
        } catch (_: Exception) {
            runCatching { file.delete() }
        }
    }

    private fun persistLocked() {
        trimLocked(mbids, MAX_MBIDS) { it.fetchedAtMs }
        trimLocked(similarEdges, MAX_EDGE_LISTS) { it.fetchedAtMs }
        trimLocked(neighborhoods, MAX_NEIGHBORHOODS) { it.fetchedAtMs }
        val snap = GraphCacheSnapshot(
            version = CURRENT_VERSION,
            mbids = LinkedHashMap(mbids),
            similarEdges = LinkedHashMap(similarEdges),
            neighborhoods = LinkedHashMap(neighborhoods),
        )
        runCatching {
            writeAtomicText(file, json.encodeToString(GraphCacheSnapshot.serializer(), snap))
        }
    }

    private fun <T> trimLocked(map: MutableMap<String, T>, maxSize: Int, timestamp: (T) -> Long) {
        while (map.size > maxSize) {
            val oldestKey = map.entries.minByOrNull { timestamp(it.value) }?.key ?: break
            map.remove(oldestKey)
        }
    }

    /** Returns `CachedMbid` (including cached genres) if fresh (hit 30d / miss 7d). */
    fun getMbid(artistKey: String): CachedMbid? = synchronized(lock) {
        ensureLoadedLocked()
        val entry = mbids[artistKey] ?: return null
        val ttl = if (entry.mbid != null || entry.genres.isNotEmpty()) MBID_HIT_TTL_MS else MBID_MISS_TTL_MS
        if (now() - entry.fetchedAtMs >= ttl) {
            mbids.remove(artistKey)
            return null
        }
        entry
    }

    fun putMbid(artistKey: String, mbid: String?, genres: List<String> = emptyList()) = synchronized(lock) {
        ensureLoadedLocked()
        mbids[artistKey] = CachedMbid(
            mbid = mbid,
            genres = genres.map(TasteProfileV3::normalizeGenre).filter { it.length >= 2 }.distinct().take(6),
            fetchedAtMs = now(),
        )
        persistLocked()
    }

    /** Snapshot of all fresh cached normalized genres keyed by primary artist key. */
    fun allFreshGenres(): Map<String, Set<String>> = synchronized(lock) {
        ensureLoadedLocked()
        val current = now()
        val result = LinkedHashMap<String, Set<String>>()
        for ((key, entry) in mbids) {
            if (entry.genres.isEmpty()) continue
            if (current - entry.fetchedAtMs < MBID_HIT_TTL_MS) {
                result[key] = entry.genres.toSet()
            }
        }
        result
    }

    fun getSimilarEdges(artistKey: String): List<ArtistEdge>? = synchronized(lock) {
        ensureLoadedLocked()
        val entry = similarEdges[artistKey] ?: return null
        if (now() - entry.fetchedAtMs >= EDGES_TTL_MS) {
            similarEdges.remove(artistKey)
            return null
        }
        entry.edges
    }

    fun putSimilarEdges(artistKey: String, edges: List<ArtistEdge>) = synchronized(lock) {
        ensureLoadedLocked()
        similarEdges[artistKey] = CachedEdges(edges = edges.take(MAX_EDGES_PER_ARTIST), fetchedAtMs = now())
        persistLocked()
    }

    fun getNeighborhood(artistKey: String): ArtistNeighborhood? = synchronized(lock) {
        ensureLoadedLocked()
        val entry = neighborhoods[artistKey] ?: return null
        if (now() - entry.fetchedAtMs >= NEIGHBORHOOD_TTL_MS) {
            neighborhoods.remove(artistKey)
            return null
        }
        entry.neighborhood
    }

    fun putNeighborhood(artistKey: String, neighborhood: ArtistNeighborhood) = synchronized(lock) {
        ensureLoadedLocked()
        neighborhoods[artistKey] = CachedNeighborhood(
            neighborhood = neighborhood.copy(
                topTracks = neighborhood.topTracks.filter { it.availability != Availability.Local }.take(10),
                relatedArtists = neighborhood.relatedArtists.take(10),
            ),
            fetchedAtMs = now(),
        )
        persistLocked()
    }

    fun clear() = synchronized(lock) {
        mbids.clear()
        similarEdges.clear()
        neighborhoods.clear()
        loaded = true
        runCatching { file.delete() }
    }

    companion object {
        private const val CURRENT_VERSION = 2
        private const val MAX_MBIDS = 200
        private const val MAX_EDGE_LISTS = 150
        private const val MAX_NEIGHBORHOODS = 60
        private const val MAX_EDGES_PER_ARTIST = 25
        const val MBID_HIT_TTL_MS = 30L * 24L * 60L * 60L * 1000L
        const val MBID_MISS_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val EDGES_TTL_MS = 14L * 24L * 60L * 60L * 1000L
        const val NEIGHBORHOOD_TTL_MS = 24L * 60L * 60L * 1000L
    }
}
