package org.aura.core

import kotlin.test.*

class QueueHandoffTest {
    @Test fun onlyPublicRecordsCrossTheDeviceBoundary() {
        val public = Track("abcdefghijk", "YouTube", "Sky", Artist("Fixture"), artwork = "file:///private/cover",
            availability = Availability.Stream, credit = Credit("https://example.invalid/private"))
        val local = public.copy(provider = "Device", id = "content://private/song", availability = Availability.Local)
        val queue = Playback(queue = listOf(local, public, public), index = 2, elapsed = 4567)
        val body = QueueHandoff.snapshot(queue).encode()
        assertFalse(body.contains("private"))
        val imported = QueueHandoff.decode(body)
        assertEquals(1, imported.index)
        assertEquals(4567L, imported.elapsed)
        assertEquals(2, imported.tracks.size)
        assertFails { QueueHandoff.decode(body.replace("abcdefghijk", "file:///tmp")) }
        assertFails { QueueHandoff.snapshot(queue.copy(index = 0)) }
    }
}
