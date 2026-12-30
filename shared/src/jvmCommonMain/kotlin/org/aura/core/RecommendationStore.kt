package org.aura.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * On-device store for recommendation learning state (ranker weights, quality counters and bounded rotation fingerprints).
 * Never contains titles, audio, credentials or network identifiers.
 */
class RecommendationTasteStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    private fun read(): RecommendationTasteState {
        if (!file.exists()) return RecommendationTasteState()
        return try {
            val state = json.decodeFromString(RecommendationTasteState.serializer(), file.readText())
            state.copy(quality = RecommendationFeedback.clampQuality(state.quality))
        } catch (_: Exception) {
            runCatching { file.delete() }
            RecommendationTasteState()
        }
    }

    fun load(): RecommendationTasteState = synchronized(lock) { read() }

    fun update(transform: (RecommendationTasteState) -> RecommendationTasteState): RecommendationTasteState =
        synchronized(lock) {
            val current = read()
            val next = transform(current)
            val clean = next.copy(
                quality = RecommendationFeedback.clampQuality(next.quality),
                ranker = next.ranker.copy(samples = next.ranker.samples.coerceIn(0, 100_000)),
            )
            if (clean != current) {
                runCatching { writeAtomicText(file, json.encodeToString(RecommendationTasteState.serializer(), clean)) }
            }
            clean
        }

    fun clear(): RecommendationTasteState = synchronized(lock) {
        runCatching { file.delete() }
        RecommendationTasteState()
    }
}

@Serializable
data class CachedForYou(
    val savedAtMs: Long = 0L,
    val dayKey: Long = 0L,
    val adventure: String? = null,
    val sections: List<RecommendationSection> = emptyList(),
)

/** Instant cache of the last For You sections so the screen opens without waiting on the network. */
class ForYouCache(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized
    fun load(): CachedForYou? {
        if (!file.exists()) return null
        return try {
            val cached = json.decodeFromString(CachedForYou.serializer(), file.readText())
            if (cached.sections.isEmpty()) null else cached
        } catch (_: Exception) {
            runCatching { file.delete() }
            null
        }
    }

    @Synchronized
    fun save(sections: List<RecommendationSection>, nowMs: Long, adventure: String? = null) {
        val clean = sections.filter { it.cards.isNotEmpty() }.take(MAX_SECTIONS).map { section ->
            section.copy(loading = false, notice = null, cards = section.cards.take(MAX_CARDS))
        }
        if (clean.isEmpty()) return
        runCatching {
            writeAtomicText(
                file,
                json.encodeToString(
                    CachedForYou.serializer(),
                    CachedForYou(
                        savedAtMs = nowMs,
                        dayKey = TasteEngine.dayKey(nowMs),
                        adventure = adventure,
                        sections = clean,
                    ),
                ),
            )
        }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
    }

    private companion object {
        const val MAX_SECTIONS = 14
        const val MAX_CARDS = 16
    }
}
