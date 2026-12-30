package org.aura.core

import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.*

class ContextualBanditTest {
    @Test fun betaThompsonUpdatesDeterministicallyAndRewardsWinningArm() {
        val goodArm = BanditArm("cluster_0", RecommendationSource.YouTubeRadio, isDiscovery = true)
        val badArm = BanditArm("cluster_0", RecommendationSource.SearchFallback, isDiscovery = true)
        var state = BanditState()
        repeat(8) {
            state = ContextualBandit.update(state, goodArm, ListenOutcome.Complete, nowMs = 1_000L + it)
            state = ContextualBandit.update(state, badArm, ListenOutcome.InstantSkip, nowMs = 1_000L + it)
        }
        assertTrue((state.arms[goodArm.key]?.mean ?: 0.0) > 0.75)
        assertTrue((state.arms[badArm.key]?.mean ?: 1.0) < 0.25)

        // Seeded sampling must be 100% deterministic.
        val s1 = ContextualBandit.sample(state, goodArm, Random(123L))
        val s2 = ContextualBandit.sample(state, goodArm, Random(123L))
        assertEquals(s1, s2)
        assertTrue(s1 in 0.0..1.0)
    }

    @Test fun banditStoreRoundTripsAndRecoversFromCorruptJson() {
        val dir = Files.createTempDirectory("orphic-bandit").toFile()
        try {
            val file = File(dir, "bandit_state.json")
            val store = BanditStore(file)
            val arm = BanditArm("explore", RecommendationSource.SpotifyRelated, isDiscovery = true)
            val updated = ContextualBandit.update(BanditState(), arm, ListenOutcome.Complete, isReplay = true, nowMs = 5_000L)
            store.save(updated)
            assertEquals(updated, store.load())

            file.writeText("{corrupt")
            assertEquals(BanditState(), store.load())
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
