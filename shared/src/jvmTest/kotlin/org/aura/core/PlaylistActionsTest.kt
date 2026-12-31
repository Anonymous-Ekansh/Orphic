package org.aura.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random
import kotlin.test.*

class PlaylistActionsTest {
    private class FakeProvider(
        override val name: String,
        override val capabilities: Set<Capability>,
    ) : MusicProvider {
        override suspend fun browse(query: String, offset: Int, filter: SearchFilter): Page = Page()
        override suspend fun resolve(track: Track): String? = null
    }

    private class RecordingEngine : AudioEngine {
        override val state = MutableStateFlow(Playback())
        var played: Pair<Playlist, Track>? = null
        override fun play(playlist: Playlist, start: Track, position: Int) { played = playlist to start }
        override fun append(track: Track) {}
        override fun next() {}
        override fun previous() {}
        override fun jump(index: Int) {}
        override fun remove(index: Int) {}
        override fun toggle() {}
        override fun seek(positionMs: Long) {}
        override fun shuffle() {}
        override fun repeat() {}
    }

    private fun stream(id: String, provider: String = "Granted") =
        Track(id, provider, "Song $id", Artist("A"), durationMs = 180_000L, availability = Availability.Stream)

    private fun local(id: String) =
        Track(id, "Device", "Local $id", Artist("A"), durationMs = 180_000L, availability = Availability.Local)

    @Test fun randomPlayableStartOnlyReturnsPlayableTracks() {
        val providers = mapOf(
            "Granted" to FakeProvider("Granted", setOf(Capability.Playback)),
            "Denied" to FakeProvider("Denied", setOf(Capability.Search)),
            "Device" to FakeProvider("Device", setOf(Capability.Playback)),
        )
        val playable1 = stream("a")
        val playable2 = stream("b")
        val localTrack = local("local")
        val metadata = stream("meta").copy(availability = Availability.MetadataOnly)
        val playlist = Playlist(
            "Mix",
            listOf(stream("denied", "Denied"), metadata, playable1, playable2, localTrack),
        )
        val allowed = setOf(playable1, playable2, localTrack)
        for (seed in 0..40) {
            val start = assertNotNull(playlist.randomPlayableStart(providers, Random(seed)))
            assertTrue(start in allowed, "Unexpected start ${start.id} for seed $seed")
        }
        assertNull(Playlist("Only denied", listOf(stream("denied", "Denied"), metadata)).randomPlayableStart(providers))
    }

    @Test fun defaultShufflePlayStartsShuffledPlayableQueue() {
        val engine = RecordingEngine()
        val playlist = Playlist(
            name = "Road trip",
            tracks = listOf(
                stream("yt1", "YouTube"),
                stream("spotify", "Spotify"),
                stream("meta", "YouTube").copy(availability = Availability.MetadataOnly),
                stream("yt2", "YouTube"),
                local("local"),
            ),
            description = "Drive",
        )
        engine.playShuffled(playlist)
        val (queue, start) = assertNotNull(engine.played)
        assertEquals("Road trip", queue.name)
        assertEquals("Drive", queue.description)
        assertEquals(setOf("yt1", "spotify", "yt2", "local"), queue.tracks.map { it.id }.toSet())
        assertEquals(4, queue.tracks.size)
        assertEquals(start, queue.tracks.first())

        val empty = RecordingEngine()
        empty.playShuffled(Playlist("Nothing playable", listOf(stream("meta", "Catalogue").copy(availability = Availability.MetadataOnly))))
        assertNull(empty.played)
    }

    @Test fun downloadPlanSkipsOfflineAndDeniedTracksAndDedupes() {
        val providers = mapOf(
            "Granted" to FakeProvider("Granted", setOf(Capability.Playback, Capability.Download)),
            "Denied" to FakeProvider("Denied", setOf(Capability.Playback)),
            "Device" to FakeProvider("Device", setOf(Capability.Playback)),
        )
        val a = stream("a")
        val b = stream("b")
        val alreadySaved = stream("saved").copy(provider = "Granted")
        val denied = stream("denied", "Denied")
        val metadata = stream("meta").copy(availability = Availability.MetadataOnly)
        val localTrack = local("local")
        val playlist = Playlist(
            "Road trip",
            listOf(a, a, b, alreadySaved, denied, metadata, localTrack),
        )
        val plan = playlist.downloadPlan(providers) { it == alreadySaved }
        assertEquals(listOf(a, b), plan.candidates)
        assertEquals(2, plan.alreadyOffline)
        assertEquals(2, plan.unavailable)
        assertEquals(6, plan.uniqueTracks)
    }

    @Test fun downloadPlanNeverAllowsStreamsFromProviderWithoutDownloadGrant() {
        val youtubeLike = FakeProvider("YouTube", setOf(Capability.Discover, Capability.Search, Capability.Collections, Capability.Playback))
        val playlist = Playlist("YouTube mix", listOf(stream("yt1", "YouTube"), stream("yt1", "YouTube"), stream("yt2", "YouTube")))
        val plan = playlist.downloadPlan(mapOf("YouTube" to youtubeLike))
        assertTrue(plan.candidates.isEmpty())
        assertEquals(0, plan.alreadyOffline)
        assertEquals(2, plan.unavailable)
        assertEquals(2, plan.uniqueTracks)
    }

    @Test fun downloadPlanCountsOfflineLocalTracksAndEmptyPlaylist() {
        val providers = mapOf("Device" to FakeProvider("Device", setOf(Capability.Playback)))
        val localOnly = Playlist("Local", listOf(local("one"), local("two"), local("one")))
        val localPlan = localOnly.downloadPlan(providers)
        assertTrue(localPlan.candidates.isEmpty())
        assertEquals(2, localPlan.alreadyOffline)
        assertEquals(0, localPlan.unavailable)

        val emptyPlan = Playlist("Empty", emptyList()).downloadPlan(providers)
        assertTrue(emptyPlan.candidates.isEmpty())
        assertEquals(0, emptyPlan.uniqueTracks)
    }

    @Test fun shuffleStartsAtTheSelectedOccurrenceAndVisitsEveryIndex() {
        for (start in 0..99) {
            val order = initialShuffle(100, start, Random(start))
            assertEquals(start, order.first())
            assertEquals((0..99).toList(), order.sorted())
        }
    }

    @Test fun unavailableLocalFilesAreNotReportedAsCompleted() {
        val missing = local("gone")
        val plan = Playlist("Test", listOf(missing, missing))
            .downloadPlan(emptyMap(), localAvailable = { false })
        assertEquals(1, plan.unavailable)
        assertEquals(0, plan.alreadyOffline)
        assertTrue(plan.candidates.isEmpty())
    }
}
