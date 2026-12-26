package org.aura.core

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

data class Feed(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.Songs,
    val heading: String? = null,
    val tracks: List<Track> = emptyList(),
    val collections: List<MusicCollection> = emptyList(),
    val next: Map<String, Int> = emptyMap(),
    val notice: String? = null,
    val loading: Boolean = false,
    val source: String? = null,
    val collection: MusicCollection? = null,
)

/** Providers own their cursors. The UI receives results as each independent request finishes. */
class Catalogue(
    private val defaults: List<MusicProvider>,
    private val featured: MusicProvider? = null,
    private val discoverPartners: List<MusicProvider> = emptyList(),
) {
    val providers = defaults
    init { require(providers.distinctBy { it.name }.size == providers.size) }

    private fun discoverPool(): List<MusicProvider> =
        (listOfNotNull(featured) + discoverPartners)
            .filter { Capability.Discover in it.capabilities && it in providers }
            .distinctBy { it.name }
            .ifEmpty { providers.filter { Capability.Discover in it.capabilities } }

    suspend fun load(
        query: String,
        previous: Feed? = null,
        source: String? = previous?.source,
        filter: SearchFilter = previous?.filter ?: SearchFilter.Songs,
        partial: suspend (Feed) -> Unit = {},
    ): Feed = coroutineScope {
        val prior = previous?.takeIf {
            it.query == query && it.source == source && it.filter == filter && it.heading == null
        }
        val pool = when {
            source != null -> providers.filter { it.name == source }
            filter != SearchFilter.Songs -> providers.filter { Capability.Collections in it.capabilities }
            query.isBlank() -> discoverPool()
            else -> defaults
        }
        val active = pool.filter { provider ->
            val capabilities = provider.capabilities
            val supported = when {
                filter != SearchFilter.Songs -> Capability.Collections in capabilities && (query.isNotBlank() || source != null)
                query.isNotBlank() -> Capability.Search in capabilities
                source == null -> Capability.Discover in capabilities
                else -> Capability.Discover in capabilities || Capability.Search in capabilities
            }
            supported && (prior == null || provider.name in prior.next)
        }
        val pending = active.associate { provider ->
            val offset = prior?.next?.get(provider.name) ?: 0
            provider.name to async {
                withTimeoutOrNull(25_000L) { request(provider, query.trim(), offset, filter) }
                    ?: Page(notice = "${provider.name} took too long. Check your connection and retry.")
            }
        }.toMutableMap()

        val pages = mutableMapOf<String, Page>()
        fun snapshot(loading: Boolean): Feed {
            val ordered = active.mapNotNull { pages[it.name] }
            val batch = interleave(ordered.map { it.tracks }, query.trim())
            val collections = mixCollections(ordered.map { it.collections })
            val tracks = (prior?.tracks.orEmpty() + batch).distinctBy { it.provider to it.id }
            val allCollections = (prior?.collections.orEmpty() + collections).distinctBy { it.provider to it.url }
            val next = pages.mapNotNull { (name, page) -> page.next?.let { name to it } }.toMap()
            val notice = ordered.mapNotNull { it.notice }.distinct().joinToString(" ").ifBlank { null }
            return Feed(query, filter, null, tracks, allCollections, next, notice, loading, source)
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

    suspend fun open(item: MusicCollection, previous: Feed? = null): Feed = coroutineScope {
        val provider = providers.firstOrNull {
            it.name == item.provider && Capability.Collections in it.capabilities
        }
        val prior = previous?.takeIf { it.heading == item.title && it.source == item.provider }
        if (provider == null) return@coroutineScope Feed(heading = item.title, collection = item, notice = "${item.provider} is unavailable.")
        val offset = prior?.next?.get(provider.name) ?: 0
        val page = try {
            withTimeoutOrNull(25_000L) { provider.collection(item, offset) }
                ?: Page(notice = "${provider.name} took too long. Check your connection and retry.")
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Page(notice = provider.notice(error))
        }
        val tracks = (prior?.tracks.orEmpty() + page.tracks).distinctBy { it.provider to it.id }
        val collections = (prior?.collections.orEmpty() + page.collections).distinctBy { it.provider to it.url }
        val next = page.next?.takeIf { it > offset }?.let { mapOf(provider.name to it) } ?: emptyMap()
        Feed(
            query = previous?.query.orEmpty(),
            filter = previous?.filter ?: SearchFilter.Songs,
            heading = item.title, collection = item,
            tracks = tracks,
            collections = collections,
            next = next,
            notice = page.notice,
            source = item.provider,
        )
    }

    private suspend fun request(provider: MusicProvider, query: String, offset: Int, filter: SearchFilter): Page {
        return try {
            val result = provider.browse(query, offset, filter)
            val tracks = result.tracks.filter { it.provider == provider.name }
            val collections = result.collections.filter { it.provider == provider.name }
            result.copy(tracks = tracks, collections = collections, next = result.next?.takeIf { it > offset })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Page(notice = provider.notice(error))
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
                track.availability == Availability.MetadataOnly -> 3
                query.isBlank() -> 0
                track.title.equals(query, true) || track.artist.name.equals(query, true) -> 0
                track.title.contains(query, true) || track.artist.name.contains(query, true) -> 1
                else -> 2
            }
        }
    }

    private fun mixCollections(lists: List<List<MusicCollection>>): List<MusicCollection> = buildList {
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
            for (items in lists) items.getOrNull(i)?.let { add(it) }
        }
    }
}
