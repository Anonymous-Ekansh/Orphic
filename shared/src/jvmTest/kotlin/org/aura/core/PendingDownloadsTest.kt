package org.aura.core

import kotlin.io.path.createTempDirectory
import kotlin.test.*

class PendingDownloadsTest {
    @Test fun snapshotsSurviveRestartAndDoNotCollideOnDisplayName() {
        val dir = createTempDirectory("batch").toFile()
        try {
            val track = Track("abcdefghijk", "YouTube", "One", Artist("First"))
            val first = Playlist("Mix", listOf(track, track))
            val second = first.copy(tracks = listOf(track.copy(id = "second")))
            val store = PendingDownloads(dir)
            store.remember(first)
            store.remember(second)
            val reopened = PendingDownloads(dir)
            assertEquals(setOf(first, second), reopened.pending().toSet())
            reopened.finish(second)
            assertEquals(listOf(first), store.pending())
        } finally { dir.deleteRecursively() }
    }
}
