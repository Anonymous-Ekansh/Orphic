package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SimilarQueueTest {
    private fun track(id: String, title: String, artist: String) = Track(
        id = id,
        provider = "YouTube",
        title = title,
        artist = Artist(artist),
        availability = Availability.Stream,
    )

    private val seed = track("seed", "Kesariya", "Arijit Singh")

    @Test fun sameSongVariantsAreRecognized() {
        assertTrue(SimilarQueueBuilder.isSameSongVariant(seed, track("v1", "Kesariya (Slowed + Reverb)", "Arijit Singh")))
        assertTrue(SimilarQueueBuilder.isSameSongVariant(seed, track("v2", "Kesariya - Lofi Mix", "Arijit Singh")))
        assertTrue(SimilarQueueBuilder.isSameSongVariant(seed, track("v3", "Kesariya | Official Video", "Arijit Singh")))
        assertTrue(SimilarQueueBuilder.isSameSongVariant(seed, track("v4", "Kesariya", "Arijit Singh")))
        assertFalse(SimilarQueueBuilder.isSameSongVariant(seed, track("s1", "Kesariya Tera Ishq Nahi", "Arijit Singh")))
        assertFalse(SimilarQueueBuilder.isSameSongVariant(seed, track("s2", "Raataan Lambiyan", "Jubin Nautiyal")))
    }

    @Test fun queueStartsWithSeedThenRelatedAndSkipsVariants() {
        val related = listOf(
            seed,
            track("v1", "Kesariya (Slowed + Reverb)", "Arijit Singh"),
            track("r1", "Raataan Lambiyan", "Jubin Nautiyal"),
            track("r2", "Tum Hi Ho", "Arijit Singh"),
        )
        val fallback = listOf(
            track("v2", "Kesariya - Remix", "Arijit Singh"),
            track("f1", "Channa Mereya", "Arijit Singh"),
            track("r1", "Raataan Lambiyan", "Jubin Nautiyal"),
        )
        val queue = SimilarQueueBuilder.build(seed, related, fallback)
        assertEquals(listOf("seed", "r1", "r2", "f1"), queue.map { it.id })
    }

    @Test fun relatedFromSearchSeedSitsRightAfterSeedAndFallbackStaysAfterIt() {
        val fallback = listOf(
            track("f1", "Channa Mereya", "Arijit Singh"),
            track("f2", "Tum Hi Ho", "Arijit Singh"),
        )
        val related = listOf(track("r1", "Raataan Lambiyan", "Jubin Nautiyal"))
        val initial = SimilarQueueBuilder.build(seed, emptyList(), fallback)
        assertEquals(listOf("seed", "f1", "f2"), initial.map { it.id })
        val final = SimilarQueueBuilder.build(seed, related, initial.drop(1))
        assertEquals(listOf("seed", "r1", "f1", "f2"), final.map { it.id })
    }

    @Test fun appendSkipsExistingAndSameSongVariants() {
        val existing = listOf(seed, track("r1", "Raataan Lambiyan", "Jubin Nautiyal"))
        val candidates = listOf(
            track("v1", "Kesariya (Slowed)", "Arijit Singh"),
            existing[1],
            track("r3", "Tum Hi Ho", "Arijit Singh"),
        )
        val additions = SimilarQueueBuilder.append(seed, existing, candidates)
        assertEquals(listOf("r3"), additions.map { it.id })
    }
}
