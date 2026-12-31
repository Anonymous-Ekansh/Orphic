package org.aura.core

import java.nio.file.Files
import kotlin.test.*

class QueueStoreTest {
    @Test fun offlineModeSurvivesCheckpointAndMissingItem() {
        val root = Files.createTempDirectory("offline-queue").toFile()
        try {
            val song = Track("fixture0001", "YouTube", "Tone", Artist("Fixture"), availability = Availability.Stream)
            val saved = SavedQueue(listOf(song, song), listOf(0, 1), mode = QueueMode.Offline)
            val point = QueueCursor(saved.revision, 1, 430, false, 0)
            QueueStore(root).save(saved, point)
            val (queue, cursor) = assertNotNull(QueueStore(root).read())
            assertEquals(QueueMode.Offline, queue.mode)
            assertEquals(QueueMode.Offline, queue.restorable(cursor) { it == 1 }?.first?.mode)
        } finally {
            root.deleteRecursively()
        }
    }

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

    @Test fun restoreRemapsDuplicatePositionsAndKeepsTheShuffleSuccessor() {
        val song = Track("fixture0001", "YouTube", "Tone", Artist("Test"), availability = Availability.Stream)
        val saved = SavedQueue(listOf(song, song.copy(id = "fixture0002"), song), listOf(1, 2, 0))
        val point = QueueCursor(saved.revision, 2, 8700, true, 2)
        val (kept, cursor) = assertNotNull(saved.restorable(point) { it != 1 })
        assertEquals(listOf(song, song), kept.tracks)
        assertEquals(listOf(1, 0), kept.order)
        assertEquals(1, cursor.index)
        assertEquals(8700L, cursor.positionMs)
        val (_, next) = assertNotNull(saved.restorable(point.copy(index = 1)) { it != 1 })
        assertEquals(1, next.index)
        assertEquals(0L, next.positionMs)
        assertNull(saved.restorable(point) { false })
    }

    @Test fun uncommittedQueueDoesNotDisplaceTheLastCheckpoint() {
        val root = Files.createTempDirectory("queue").toFile()
        try {
            val saved = SavedQueue(listOf(Track("fixture0001", "YouTube", "Tone", Artist("Test"))), listOf(0))
            val point = QueueCursor(saved.revision, 0, 2500, false, 0)
            QueueStore(root).save(saved, point)
            root.resolve("queue-next.json").writeText(root.resolve("queue.json").readText().replace(saved.revision, "pending"))
            assertEquals(saved to point, QueueStore(root).read())
        } finally { root.deleteRecursively() }
    }
}
