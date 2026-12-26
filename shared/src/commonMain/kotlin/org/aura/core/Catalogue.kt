package org.aura.core

import kotlinx.coroutines.CancellationException

data class Feed(
    val query: String = "",
    val tracks: List<Track> = emptyList(),
    val next: Map<String, Int> = emptyMap(),
    val notice: String? = null,
    val loading: Boolean = false,
)

/** Each source owns its cursor and its playback rights, even for identical titles. */
class Catalogue(private val providers: List<MusicProvider>) {
    init { require(providers.distinctBy { it.name }.size == providers.size) }

    suspend fun load(query: String, previous: Feed? = null, partial: (Feed) -> Unit = {}): Feed {
        val capability = if (query.isBlank()) Capability.Discover else Capability.Search
        val tracks = previous?.tracks.orEmpty().toMutableList()
        val next = mutableMapOf<String, Int>()
        val notices = mutableListOf<String>()
        for (source in providers) {
            if (capability !in source.capabilities) continue
            val offset = if (previous == null) 0 else previous.next[source.name] ?: continue
            val page = try {
                source.browse(query, offset)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                notices += "${source.name} is unavailable."
                continue
            }
            page.notice?.let(notices::add)
            page.next?.let { next[source.name] = it }
            tracks += page.tracks.filter { it.provider == source.name }.map {
                if (Capability.Playback in source.capabilities && source.resolve(it) != null) it
                else it.copy(availability = Availability.MetadataOnly)
            }
            if (tracks.isNotEmpty()) partial(Feed(query, tracks.toList(), loading = true))
        }
        return Feed(query, tracks.distinctBy { it.provider to it.id }, next, notices.joinToString(" ").ifBlank { null })
    }
}
