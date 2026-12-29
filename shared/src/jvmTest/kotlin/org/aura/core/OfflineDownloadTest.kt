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

    @Test fun ownedFileCheckAllowsDownloadsAndBlocksTraversal() {
        val root = java.nio.file.Files.createTempDirectory("orphic-dl-test").toFile()
        try {
            val downloads = java.io.File(root, "downloads").apply { mkdirs() }
            val inside = java.io.File(downloads, "abc.m4a").apply { writeText("ok") }
            val sibling = java.io.File(root, "aura.db").apply { writeText("db") }
            val traversal = java.io.File(downloads, "../aura.db")
            val prefixSpoof = java.io.File(root, "downloads_evil/abc.m4a")

            assertTrue(isOwnedFile(downloads, inside))
            assertFalse(isOwnedFile(downloads, sibling))
            assertFalse(isOwnedFile(downloads, traversal))
            assertFalse(isOwnedFile(downloads, prefixSpoof))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun downloadAuthorizationNeverInfersRightsForSpotifyOrMetadataOnly() {
        val ytStream = Track("abc", "YouTube", "Song", Artist("A"), availability = Availability.Stream)
        val spotifyStream = Track("sp1", "Spotify", "Song", Artist("A"), availability = Availability.Stream)
        val metadataOnly = Track("m1", "YouTube", "Song", Artist("A"), availability = Availability.MetadataOnly)
        val local = Track("content://media/1", "Device", "Song", Artist("A"), availability = Availability.Local)

        io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { error("Unexpected request") }).use { http ->
            val provider = YouTubeProvider(http, { 0 })
            assertFalse(ytStream.canDownloadOffline(provider))
            assertFalse(Capability.DiskCache in provider.capabilities)
            assertFalse(spotifyStream.canDownloadOffline(SpotifyProvider(http) { 0 }))
            assertFalse(metadataOnly.canDownloadOffline(provider))
            assertFalse(local.canDownloadOffline(provider))
        }
    }
}
