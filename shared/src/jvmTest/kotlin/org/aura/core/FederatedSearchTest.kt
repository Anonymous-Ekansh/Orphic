package org.aura.core

import kotlinx.coroutines.*
import kotlin.test.*

class FederatedSearchTest {
    private class Provider(override val name: String, val gate: CompletableDeferred<Unit>? = null) : MusicProvider {
        val requests = mutableListOf<Int>()
        override val capabilities = Capability.entries.toSet()
        override suspend fun browse(query: String, offset: Int): Page {
            gate?.await()
            requests += offset
            fun track(i: Int) = Track(i.toString(), name, "Title $i", Artist(name), availability = Availability.Stream)
            return Page(listOf(track(offset), track(offset + 1)), if (offset == 0) 1 else null)
        }
        override fun resolve(track: Track) = "https://example.org/$name/${track.id}"
    }

    @Test fun slowProviderDoesNotBlockFirstResultsOrChangeFinalOrder() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val a = Provider("A", gate)
        val b = Provider("B")
        val catalogue = Catalogue(listOf(a, b))
        val feed = withTimeout(3000) {
            catalogue.load("") { partial ->
                assertTrue(partial.loading)
                assertEquals(listOf("B","B"), partial.tracks.map { it.provider })
                gate.complete(Unit)
            }
        }
        assertEquals(listOf("A","B","A","B"), feed.tracks.map { it.provider })
        val second = catalogue.load("", feed)
        assertEquals(6, second.tracks.size)
        assertEquals(feed.tracks, second.tracks.take(4))
        assertEquals(listOf(0,1), a.requests)
        assertEquals(listOf(0,1), b.requests)
        assertTrue(second.next.isEmpty())
    }

    @Test fun selectingASourceDoesNotLeakQueriesToOtherProviders() = runBlocking {
        val a = Provider("A")
        val b = Provider("B")
        val feed = Catalogue(listOf(a,b)).load("Title 1", source = "B")
        assertTrue(a.requests.isEmpty())
        assertEquals("Title 1", feed.tracks.first().title)
        assertEquals("B", feed.source)
    }

    @Test fun defaultDiscoveryAndSearchDoNotContactOptionalCatalogues() = runBlocking {
        val feature = Provider("Featured")
        val other = Provider("Local")
        val optional = Provider("Optional")
        val catalogue = Catalogue(listOf(feature, other), listOf(optional), feature)
        assertTrue(catalogue.load("").tracks.all { it.provider == "Featured" })
        assertTrue(other.requests.isEmpty())
        assertEquals(4, catalogue.load("Title").tracks.size)
        assertTrue(optional.requests.isEmpty())
        assertEquals(2, catalogue.load("Title", source = "Optional").tracks.size)
    }

    @Test fun cancellationStopsOutstandingRequests() = runBlocking {
        val slow = Provider("A", CompletableDeferred())
        val job = launch { Catalogue(listOf(slow)).load("old") }
        yield()
        job.cancelAndJoin()
        assertTrue(slow.requests.isEmpty())
    }
}
