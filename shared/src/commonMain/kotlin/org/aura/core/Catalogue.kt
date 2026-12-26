package org.aura.core

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

data class Feed(
    val query: String = "",
    val tracks: List<Track> = emptyList(),
    val next: Map<String, Int> = emptyMap(),
    val notice: String? = null,
    val loading: Boolean = false,
    val source: String? = null,
)

/** Providers own their cursors. The UI receives results as each independent request finishes. */
class Catalogue(
    private val defaults: List<MusicProvider>,
    optional: List<MusicProvider> = emptyList(),
    private val featured: MusicProvider? = null,
) {
    val providers = defaults + optional
    init { require(providers.distinctBy { it.name }.size == providers.size) }

    suspend fun load(
        query: String,
        previous: Feed? = null,
        source: String? = previous?.source,
        partial: suspend (Feed) -> Unit = {},
    ): Feed = coroutineScope {
        val prior = previous?.takeIf { it.query == query && it.source == source }
        val pool = when {
            source != null -> providers.filter { it.name == source }
            query.isBlank() && featured != null -> listOf(featured)
            else -> defaults
        }
        val active = pool.filter { provider ->
            val capabilities = provider.capabilities
            val supported = when {
                query.isNotBlank() -> Capability.Search in capabilities
                source == null -> Capability.Discover in capabilities
                else -> Capability.Discover in capabilities || Capability.Search in capabilities
            }
            supported && (prior == null || provider.name in prior.next)
        }
        val pending = active.associate { provider ->
            val offset = prior?.next?.get(provider.name) ?: 0
            provider.name to async {
                // An optional release search can require multiple manifest requests.
                val budget = if (provider in defaults) 10_000L else 20_000L
                withTimeoutOrNull(budget) { request(provider, query.trim(), offset) }
                    ?: Page(emptyList(), notice = "${provider.name} took too long.")
            }
        }.toMutableMap()

        val pages = mutableMapOf<String, Page>()
        fun snapshot(loading: Boolean): Feed {
            val ordered = active.mapNotNull { pages[it.name] }
            val batch = interleave(ordered.map(Page::tracks), query.trim())
            val tracks = (prior?.tracks.orEmpty() + batch).distinctBy { it.provider to it.id }
            val next = pages.mapNotNull { (name, page) -> page.next?.let { name to it } }.toMap()
            val notice = ordered.mapNotNull { it.notice }.joinToString(" ").ifBlank { null }
            return Feed(query, tracks, next, notice, loading, source)
        }
        while (pending.isNotEmpty()) {
            val (name, page) = select<Pair<String, Page>> {
                pending.forEach { (name, job) -> job.onAwait { name to it } }
            }
            pending.remove(name)
            pages[name] = page
            if (pending.isNotEmpty()) partial(snapshot(true))
        }
        snapshot(false)
    }

    private suspend fun request(provider: MusicProvider, query: String, offset: Int): Page {
        return try {
            val result = provider.browse(query, offset)
            val tracks = result.tracks.filter { it.provider == provider.name }.map {
                if (it.availability == Availability.MetadataOnly) it
                else if (Capability.Playback in provider.capabilities && provider.resolve(it) != null) it
                else it.copy(availability = Availability.MetadataOnly, stream = null)
            }
            result.copy(tracks = tracks, next = result.next?.takeIf { it > offset })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            Page(emptyList(), notice = "${provider.name} is unavailable.")
        }
    }

    // Preserve each source's relevance order within each tier. Never merge recordings by title.
    private fun interleave(lists: List<List<Track>>, query: String): List<Track> {
        val mixed = buildList {
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                for (tracks in lists) tracks.getOrNull(i)?.let { add(it) }
            }
        }
        return mixed.sortedBy { track ->
            when {
                track.availability == Availability.MetadataOnly && track.recording == null -> 3
                query.isBlank() -> 0
                track.title.equals(query, true) || track.artist.name.equals(query, true) -> 0
                track.title.contains(query, true) || track.artist.name.contains(query, true) -> 1
                else -> 2
            }
        }
    }
}
