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
            assertTrue(ytStream.canDownloadOffline(provider))
            assertTrue(Capability.DiskCache in provider.capabilities)
            assertFalse(spotifyStream.canDownloadOffline(SpotifyProvider(http) { 0 }))
            assertFalse(metadataOnly.canDownloadOffline(provider))
            assertFalse(local.canDownloadOffline(provider))
        }
    }

    @Test fun offlineReadinessPreservesDuplicatesSeparatesTransfersAndRejectsPartialOrMeta() {
        val localValid = Track("content://media/valid", "Device", "Local OK", Artist("A"), durationMs = 180_000L, availability = Availability.Local)
        val localDeleted = Track("content://media/gone", "Device", "Deleted", Artist("B"), durationMs = 120_000L, availability = Availability.Local)
        val ytDone = Track("yt-done", "YouTube", "Downloaded", Artist("C"), durationMs = 200_000L, availability = Availability.Stream)
        val ytIncomplete = Track("yt-tmp", "YouTube", "Partial", Artist("D"), durationMs = 150_000L, availability = Availability.Stream)
        val ytMissing = Track("yt-miss", "YouTube", "Not Saved", Artist("E"), durationMs = 0L, availability = Availability.Stream)
        val metaOnly = Track("sp-1", "Spotify", "Meta Only", Artist("F"), durationMs = 210_000L, availability = Availability.MetadataOnly)

        val playlist = Playlist(
            "Flight Mix",
            listOf(localValid, ytDone, localValid, localDeleted, ytIncomplete, ytMissing, ytMissing, metaOnly),
        )
        io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { error("No network allowed") }).use { http ->
            val providers = mapOf(
                "YouTube" to YouTubeProvider(http, { 0 }),
                "Spotify" to SpotifyProvider(http) { 0 },
            )
            val report = playlist.offlineReadiness(
                providers = providers,
                localReadable = { it.id == "content://media/valid" },
                isCompletedDownload = { it.id == "yt-done" },
                isIncompleteDownload = { it.id == "yt-tmp" },
            )
            // Ordered occurrences: localValid (x2) + ytDone = 3 ready out of 8 total.
            assertEquals(8, report.totalCount)
            assertEquals(3, report.readyCount)
            assertEquals(listOf(localValid, ytDone, localValid), report.readyTracks)
            assertEquals(560_000L, report.readyDurationMs)
            assertFalse(report.hasUnknownReadyDuration)
            // Unique eligible transfers: ytIncomplete + ytMissing (deduped) = 2.
            assertEquals(listOf("yt-tmp", "yt-miss"), report.downloadableUnique.map { it.id })
            assertEquals(1, report.incompleteCount)
            assertEquals(1, report.missingCount)
            assertEquals(1, report.restrictedCount)
            // Source playlist is unchanged.
            assertEquals(8, playlist.tracks.size)
        }
    }

    @Test fun offlineReadinessSupportsLargePlaylistCancellationAndUnknownDuration() {
        val tracks = List(1_000) { i ->
            Track("content://media/$i", "Device", "Track $i", Artist("Local"), durationMs = if (i == 0) 0L else 1000L, availability = Availability.Local)
        }
        val playlist = Playlist("Large", tracks)
        val report = playlist.offlineReadiness(
            providers = emptyMap(),
            localReadable = { true },
            isCompletedDownload = { false },
        )
        assertEquals(1_000, report.readyCount)
        assertEquals(999_000L, report.readyDurationMs)
        assertTrue(report.hasUnknownReadyDuration)

        var checks = 0
        assertFailsWith<IllegalStateException> {
            playlist.offlineReadiness(
                providers = emptyMap(),
                localReadable = { true },
                isCompletedDownload = { false },
                onCheck = { if (++checks == 5) error("Cancelled") },
            )
        }
        assertEquals(5, checks)
    }
}
