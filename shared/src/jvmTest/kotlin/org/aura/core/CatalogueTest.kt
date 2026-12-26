package org.aura.core

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.http.*
import kotlinx.coroutines.*
import org.aura.db.AuraDatabase
import kotlin.test.*

class CatalogueTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val db = AuraDatabase(driver)
    private var now = 1_000_000L
    private val manifest = """
        {"metadata":{"identifier":"MusopenCollectionAsFlac","licenseurl":"http://creativecommons.org/publicdomain/mark/1.0/"},
        "files":[
          {"source":"original","format":"Flac","title":"Composer - Aria","artist":"Artist","name":"set/a.flac","length":"21.4"},
          {"source":"derivative","format":"VBR MP3","name":"set/a.mp3","original":"set/a.flac","size":"500"},
          {"source":"derivative","format":"Ogg Vorbis","name":"set/a.ogg","original":"set/a.flac","size":"500"},
          {"source":"original","format":"Flac","title":"Composer - Unavailable","name":"set/b.flac"},
          {"source":"derivative","format":"VBR MP3","name":"set/b.mp3","original":"set/b.flac","size":"500","private":"true"}
        ]}
    """.trimIndent()

    @BeforeTest fun create() { AuraDatabase.Schema.create(driver) }
    @AfterTest fun close() { driver.close() }

    @Test fun respectsRightsAndExactFileIdentity() = runBlocking {
        val source = Musopen(db, { now }) { manifest }
        val page = source.browse("", 0)
        val track = page.tracks.first()
        assertEquals(21400L, track.durationMs)
        assertTrue(assertNotNull(source.resolve(track)).endsWith("/set/a.mp3"))
        assertNull(source.resolve(track.copy(id = "../other.mp3")))
        assertNull(source.resolve(track.copy(provider = "Another provider")))
        assertNull(source.resolve(page.tracks.last()))
        assertEquals(Availability.MetadataOnly, page.tracks.last().availability)
    }

    @Test fun fallsBackOnlyToAnotherEncodingOfTheSameRecording() = runBlocking {
        val source = Musopen(db, { now }) { manifest.replace("set/a.mp3", "../a.mp3") }
        val track = source.browse("Artist Aria", 0).tracks.single()
        assertTrue(assertNotNull(source.resolve(track)).endsWith("/set/a.ogg"))
    }

    @Test fun restartUsesCacheAndStaleFailureCannotAuthorizePlayback() = runBlocking {
        Musopen(db, { now }) { manifest }.browse("", 0)
        var count = 0
        val source = Musopen(db, { now }) {
            count++
            if (count == 1) throw SlowDown(60)
            manifest
        }
        val track = source.browse("Aria", 0).tracks.single()
        assertEquals(0, count)
        now += 24 * 3600000
        val stale = source.browse("", 0)
        assertNotNull(stale.notice)
        assertNull(source.resolve(track))
        assertTrue(stale.tracks.all { it.availability == Availability.MetadataOnly })
        now += 59000
        source.browse("", 0)
        assertEquals(1, count)
        now += 1001
        assertNull(source.browse("", 0).notice)
        assertEquals(2, count)
    }

    @Test fun revokedLicenseEvictsCache() = runBlocking {
        var body = manifest
        val source = Musopen(db, { now }) { body }
        val track = source.browse("", 0).tracks.first()
        body = manifest.replace("publicdomain", "restricted")
        now += 24 * 3600000
        assertTrue(source.browse("", 0).tracks.isEmpty())
        assertNull(source.resolve(track))
        assertNull(db.catalogueQueries.lookup("MusopenCollectionAsFlac").executeAsOneOrNull())
    }

    @Test fun searchFallsBackToLocalWhenDiscoveryFails() = runBlocking {
        val local = DeviceLibrary(db) { true }
        local.save("content://owned", "Aria", "Artist", null, 2000, null)
        val source = Musopen(db, { now }) { error("offline") }
        val catalogue = Catalogue(listOf(local, source))
        assertTrue(catalogue.load("").tracks.isEmpty())
        val feed = catalogue.load("Aria")
        assertNotNull(feed.notice)
        assertEquals(Availability.Local, feed.tracks.single().availability)
    }

    @Test fun httpRateLimitDoesNotRetryImmediately() = runBlocking {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("", HttpStatusCode.TooManyRequests, headersOf("Retry-After", "90"))
        }
        HttpClient(engine) { install(HttpTimeout) }.use {
            val failure = assertFailsWith<SlowDown> { ArchiveClient(it).manifest() }
            assertEquals(90L, failure.seconds)
            assertEquals(1, requests)
        }
    }

    @Test fun mixedQueueSkipsUnavailableWithoutChangingSelectedTrack() = runBlocking {
        val local = DeviceLibrary(db) { true }
        local.save("content://local", "Aria", "Artist", null, 1000, null)
        val owned = local.browse("", 0).tracks.single()
        val source = Musopen(db, { now }) { manifest }
        val (remote, blocked) = source.browse("", 0).tracks
        val playlist = Playlist("Mix", listOf(blocked, remote, owned))
        val sources = listOf(local, source).associateBy { it.name }
        val queue = assertNotNull(playlist.resolveQueue(sources, owned))
        assertEquals(listOf(remote, owned), queue.items.map { it.track })
        assertEquals(1, queue.startIndex)
        assertNull(playlist.resolveQueue(sources, blocked))
    }

    @Test fun discoveryOnlyProviderCannotQueueTracksOrReceiveSearches() = runBlocking {
        val source = object : MusicProvider {
            override val name = "Index"
            override val capabilities = setOf(Capability.Discover)
            override suspend fun browse(query: String, offset: Int): Page {
                check(query.isEmpty())
                return Page(listOf(Track("one", name, "Piece", Artist("A"), availability = Availability.Stream)))
            }
            override fun resolve(track: Track) = error("Must not resolve without playback capability")
        }
        val catalogue = Catalogue(listOf(source))
        assertEquals(Availability.MetadataOnly, catalogue.load("").tracks.single().availability)
        assertTrue(catalogue.load("Piece").tracks.isEmpty())
    }
}
