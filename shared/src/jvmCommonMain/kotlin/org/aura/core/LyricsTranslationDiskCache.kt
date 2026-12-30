package org.aura.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Bounded atomic disk cache for translated lyrics. Keys are hashed with SHA-256
 * so the JSON stays small and filenames/keys can never carry lyric text.
 */
class LyricsTranslationDiskCache(
    private val file: File,
    private val maxEntries: Int = 60,
    private val maxBytes: Long = 2L * 1024L * 1024L,
) : LyricsTranslationCache {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var entries: LinkedHashMap<String, CachedLyricsTranslation>? = null

    private fun loadLocked(): LinkedHashMap<String, CachedLyricsTranslation> {
        entries?.let { return it }
        val loaded = LinkedHashMap<String, CachedLyricsTranslation>()
        if (file.isFile && file.length() <= maxBytes) {
            runCatching {
                json.decodeFromString<Map<String, CachedLyricsTranslation>>(file.readText()).forEach { (key, value) ->
                    if (loaded.size < maxEntries && value.version == LYRICS_TRANSLATION_CACHE_VERSION && key.matches(HASH_PATTERN)) {
                        loaded[key] = value
                    }
                }
            }
        }
        entries = loaded
        return loaded
    }

    private fun hash(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }

    override fun get(key: String): CachedLyricsTranslation? = synchronized(lock) {
        loadLocked()[hash(key)]
    }

    override fun put(key: String, value: CachedLyricsTranslation) = synchronized(lock) {
        val map = loadLocked()
        val hashed = hash(key)
        map.remove(hashed)
        map[hashed] = value
        while (map.size > maxEntries) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
        var encoded = json.encodeToString<Map<String, CachedLyricsTranslation>>(map)
        while (encoded.encodeToByteArray().size > maxBytes && map.isNotEmpty()) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
            encoded = json.encodeToString<Map<String, CachedLyricsTranslation>>(map)
        }
        runCatching { writeAtomicText(file, encoded) }
        Unit
    }

    override fun clear() = synchronized(lock) {
        entries = LinkedHashMap()
        check(!file.exists() || file.delete())
    }

    fun count(): Int = synchronized(lock) { loadLocked().size }

    private companion object {
        val HASH_PATTERN = Regex("[0-9a-f]{64}")
    }
}
