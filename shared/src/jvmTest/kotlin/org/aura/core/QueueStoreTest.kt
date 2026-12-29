package org.aura.core

import java.nio.file.Files
import kotlin.test.*

class QueueStoreTest {
    @Test fun preservesDuplicatePositionAndRejectsMismatchedCheckpoints() {
        val root = Files.createTempDirectory("queue").toFile()
        try {
            val song = Track("fixture0001", "YouTube", "Tone", Artist("Test"), availability = Availability.Stream)
            val saved = SavedQueue(listOf(song, song.copy(id = "fixture0002"), song), listOf(2, 0, 1))
            val point = QueueCursor(saved.revision, 2, 8700, true, 2)
            val store = QueueStore(root)
            store.save(saved, point)
            assertEquals(saved to point, QueueStore(root).read())
            val old = root.resolve("cursor.json").readText()
            store.save(saved.copy(revision = "new"), point.copy(revision = "new"))
            root.resolve("cursor.json").writeText(old)
            assertNull(store.read())
            store.clear()
            assertNull(store.read())
        } finally {
            root.deleteRecursively()
        }
    }
}
