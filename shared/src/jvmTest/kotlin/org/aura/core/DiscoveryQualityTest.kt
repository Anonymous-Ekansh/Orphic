package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiscoveryQualityTest {
    @Test fun dedupKeyMatchesSameSongAcrossProvidersAndEditions() {
        val yt = Track("v1", "YouTube", "Perfect (Official Music Video)", Artist("Ed Sheeran"), durationMs = 264_000L)
        val sp = Track("sp1", "Spotify", "Perfect", Artist("Ed Sheeran"), durationMs = 263_000L, availability = Availability.MetadataOnly)
        val other = Track("v2", "YouTube", "Shape of You", Artist("Ed Sheeran"), durationMs = 234_000L)
        assertEquals(yt.dedupKey(), sp.dedupKey())
        assertTrue(yt.dedupKey() != other.dedupKey())
    }

    @Test fun compilationSpamRegexFiltersSeoListsAndKeepsRealSongs() {
        assertTrue(Track("1", "YouTube", "Top 100 Songs 2026 (Billboard 2026 Top 100 & Top Hits)", Artist("Various")).isCompilationSpam())
        assertTrue(Track("2", "YouTube", "Top Hits 2026 Best English Songs 2026 -Trending Music 2026", Artist("Mix")).isCompilationSpam())
        assertTrue(Track("3", "YouTube", "90s Bollywood Nonstop Jukebox", Artist("Channel")).isCompilationSpam())
        assertTrue(Track("6", "YouTube", "Coffee First, World Later | Top Hits Music Spotify 2026|| New Popular English Songs", Artist("Mix")).isCompilationSpam())
        assertFalse(Track("4", "YouTube", "Shape of You", Artist("Ed Sheeran")).isCompilationSpam())
        assertFalse(Track("5", "YouTube", "Khat", Artist("Navjot Ahuja")).isCompilationSpam())
    }
}
