package org.aura.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SponsorBlockTest {
    @Test fun parsesMusicNonMusicSegmentsAndSkipsSafely() {
        val raw = """
            [
              {"category":"music_offtopic","segment":[0.0,14.5]},
              {"category":"sponsor","segment":[20.0,30.0]},
              {"category":"outro","segment":[180.0,195.0]},
              {"category":"intro","segment":[1.0,1.4]}
            ]
        """.trimIndent()
        val segments = parseSponsorSegments(raw)
        assertEquals(2, segments.size)
        assertEquals(14_500L, activeSponsorSkipMs(segments, 5_000L))
        assertNull(activeSponsorSkipMs(segments, 14_500L))
        assertNull(activeSponsorSkipMs(segments, 60_000L))
        assertEquals(195_000L, activeSponsorSkipMs(segments, 185_000L))
    }
}
