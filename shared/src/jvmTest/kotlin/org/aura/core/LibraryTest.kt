package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import org.aura.db.AuraDatabase
import java.nio.file.Files
import kotlin.test.*

class LibraryTest {
    @Test
    fun persistentGrantsAreCheckedAfterReopening() = runBlocking {
        val file = Files.createTempFile("aura", ".db")
        val url = "jdbc:sqlite:$file"
        try {
            JdbcSqliteDriver(url).use { driver ->
                AuraDatabase.Schema.create(driver)
                val library = DeviceLibrary(AuraDatabase(driver)) { true }
                library.save("content://a", "Old name", "A", null, 1000, null)
                library.save("content://a", "New name", "A", "Album", 1500, "file:///a")
                library.save("content://b", "Other", "B", null, 2000, null)
            }
            JdbcSqliteDriver(url).use { driver ->
                val library = DeviceLibrary(AuraDatabase(driver)) { it.endsWith("a") }
                val tracks = library.browse("", 0).tracks
                assertEquals(2, tracks.size)
                assertEquals("New name", tracks.first().title)
                assertEquals("file:///a", tracks.first().artwork)
                assertEquals("content://a", library.resolve(tracks.first()))
                assertNull(library.resolve(tracks.first().copy(provider = "External")))
                assertEquals(Availability.MetadataOnly, tracks.last().availability)
                assertNull(library.resolve(tracks.last()))
                library.forget("content://b")
                assertEquals(1, library.browse("", 0).tracks.size)
            }
        } finally {
            Files.deleteIfExists(file)
        }
        Unit
    }

    @Test
    fun pagingAndMultiFieldSearch() {
        val tracks = List(25) { Track("$it", "Device", "Piece $it", Artist("Aria"), Album("Night")) }
        val page = tracks.page("NIGHT aria", 0)
        assertEquals(24, page.tracks.size)
        val last = tracks.page("night", assertNotNull(page.next))
        assertEquals(tracks, page.tracks + last.tracks)
        assertNull(last.next)
        assertTrue(tracks.page("not found", 0).tracks.isEmpty())
    }
}
