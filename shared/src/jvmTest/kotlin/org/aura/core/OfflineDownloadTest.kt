package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import org.aura.db.AuraDatabase
import kotlin.test.*

class OfflineDownloadTest {
    @Test fun deviceLibraryResolvesBothContentAndFileDownloads() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AuraDatabase.Schema.create(driver)
        val db = AuraDatabase(driver)
        val library = DeviceLibrary(db) { true }

        val contentTrack = Track("content://media/1", "Device", "Imported", Artist("Local"), availability = Availability.Local)
        val downloadedTrack = Track("file:///data/user/0/org.aura.player/files/downloads/abc.m4a", "Device", "Saved", Artist("Online"), availability = Availability.Local)
        val badScheme = Track("http://example.com/x.mp3", "Device", "Bad", Artist("X"), availability = Availability.Local)

        assertEquals(contentTrack.id, library.resolve(contentTrack))
        assertEquals(downloadedTrack.id, library.resolve(downloadedTrack))
        assertNull(library.resolve(badScheme))

        assertFalse(contentTrack.isDownloadedLocal())
        assertTrue(downloadedTrack.isDownloadedLocal())
        assertEquals("Device:file:///data/user/0/org.aura.player/files/downloads/abc.m4a", downloadKey(downloadedTrack))
    }

    @Test fun contentRangeTotalParsesValidAndRejectsInvalid() {
        assertEquals(3_456_789L, parseContentRangeTotal("bytes 0-524287/3456789"))
        assertEquals(-1L, parseContentRangeTotal("bytes 0-100/*"))
        assertEquals(-1L, parseContentRangeTotal(null))
        assertEquals(-1L, parseContentRangeTotal("bytes 0-100/"))
    }
}
