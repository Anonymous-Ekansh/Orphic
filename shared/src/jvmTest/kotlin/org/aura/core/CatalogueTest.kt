package org.aura.core

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class CatalogueTest {
    private class Fake(
        override val name: String,
        override val capabilities: Set<Capability>,
        private val onCollection: suspend (MusicCollection, Int) -> Page = { _, _ -> Page() },
        private val onBrowse: suspend (String, Int, SearchFilter) -> Page = { _, _, _ -> Page() },
    ) : MusicProvider {
        val browsed = mutableListOf<Pair<String, SearchFilter>>()
        val resolved = mutableListOf<String>()
        override suspend fun browse(query: String, offset: Int, filter: SearchFilter): Page {
            browsed += query to filter
            return onBrowse(query, offset, filter)
        }
        override suspend fun resolve(track: Track): String? {
            resolved += track.id
            return if (track.availability == Availability.Stream) "https://stream.test/${track.id}" else null
        }
        override suspend fun collection(item: MusicCollection, offset: Int): Page = onCollection(item, offset)
    }

    @Test fun searchDoesNotResolveStreamsUntilPlayback() = runBlocking {
        val track = Track("abc123", "YT", "Song", Artist("Artist"), availability = Availability.Stream)
        val yt = Fake("YT", Capability.entries.toSet()) { _, _, _ -> Page(listOf(track), next = 1) }
        val catalogue = Catalogue(listOf(yt))
        val feed = catalogue.load("Song")
        assertEquals(listOf(track), feed.tracks)
        assertTrue(yt.resolved.isEmpty())
        val other = track.copy(id = "other99", title = "Song")
        assertEquals("https://stream.test/abc123", yt.resolve(track))
        assertEquals("https://stream.test/other99", yt.resolve(other))
        assertNull(yt.resolve(track.copy(availability = Availability.MetadataOnly)))
    }

    @Test fun filtersRouteOnlyToCollectionProvidersAndOpenReadsTracks() = runBlocking<Unit> {
        val album = MusicCollection("pl1", "YT", CollectionKind.Album, "Album", "Artist", null, "https://list/1", 2)
        val yt = Fake("YT", setOf(Capability.Search, Capability.Collections)) { _, _, _ -> Page() }
        val ytWithCollections = Fake("YT", setOf(Capability.Search, Capability.Collections)) { _, _, filter ->
            if (filter == SearchFilter.Albums) Page(collections = listOf(album)) else Page()
        }
        val songs = Fake("Device", setOf(Capability.Search, Capability.Playback)) { _, _, _ ->
            Page(listOf(Track("content://a", "Device", "A", Artist("B"), availability = Availability.Local)))
        }
        val catalogue = Catalogue(listOf(songs, ytWithCollections))
        val feed = catalogue.load("Artist", filter = SearchFilter.Albums)
        assertEquals(listOf(album), feed.collections)
        assertTrue(feed.tracks.isEmpty())
        assertEquals(listOf("Artist" to SearchFilter.Albums), ytWithCollections.browsed)
        assertTrue(songs.browsed.isEmpty())
        assertNotNull(ytWithCollections)
        val opened = Catalogue(
            listOf(songs, object : MusicProvider {
                override val name = "YT"
                override val capabilities = setOf(Capability.Collections)
                override suspend fun browse(query: String, offset: Int, filter: SearchFilter) = Page()
                override suspend fun resolve(track: Track): String? = null
                override suspend fun collection(item: MusicCollection, offset: Int): Page =
                    Page(listOf(Track("v1", "YT", "T1", Artist("A"), availability = Availability.Stream)))
            })
        ).open(album)
        assertEquals("Album", opened.heading)
        assertEquals(listOf("T1"), opened.tracks.map { it.title })
    }

    @Test fun collectionPagingUsesIdentityEvenWhenSearchScopeIsAll() = runBlocking {
        val album = MusicCollection("1", "A", CollectionKind.Album, "Same", artwork = "cover", url = "album1")
        val provider = Fake("A", setOf(Capability.Collections), onCollection = { item, offset ->
            Page(listOf(Track("${item.id}-$offset", "A", "Song", Artist("Band"))), next = offset + 1)
        })
        val catalogue = Catalogue(listOf(provider))
        val first = catalogue.open(album).copy(source = null)
        val next = catalogue.open(album, first)
        assertEquals(album, next.collection)
        assertEquals(listOf("1-0", "1-1"), next.tracks.map { it.id })
        val other = catalogue.open(album.copy(id = "2", url = "album2"), next)
        assertEquals("2-0", other.tracks.single().id)
        assertTrue(provider.resolved.isEmpty())
    }

    @Test fun failedProviderShowsNoticeAndOthersContinue() = runBlocking {
        val local = Fake("Device", setOf(Capability.Search, Capability.Playback)) { _, _, _ ->
            Page(listOf(Track("content://a", "Device", "Aria", Artist("Artist"), availability = Availability.Local)))
        }
        val broken = Fake("YouTube", Capability.entries.toSet()) { _, _, _ -> error("offline") }
        val feed = Catalogue(listOf(broken, local)).load("Aria")
        assertNotNull(feed.notice)
        assertEquals(Availability.Local, feed.tracks.single().availability)
    }

    @Test fun discoveryOnlyProviderCannotReceiveSearches() = runBlocking {
        val source = Fake("Index", setOf(Capability.Discover)) { query, _, _ ->
            check(query.isEmpty())
            Page(listOf(Track("one", "Index", "Piece", Artist("A"), availability = Availability.Stream)))
        }
        val catalogue = Catalogue(listOf(source))
        assertTrue(catalogue.load("Piece").tracks.isEmpty())
        assertTrue(catalogue.load("Piece").collections.isEmpty())
    }

    @Test fun mixedQueueSkipsUnavailableWithoutChangingSelectedTrack() = runBlocking {
        val local = Fake("Device", setOf(Capability.Search, Capability.Playback))
        val stream = Fake("YouTube", setOf(Capability.Search, Capability.Playback))
        val good = Track("v1", "YouTube", "Good", Artist("A"), availability = Availability.Stream)
        val blocked = Track("v2", "YouTube", "Blocked", Artist("A"), availability = Availability.MetadataOnly)
        val owned = Track("content://local", "Device", "Owned", Artist("A"), availability = Availability.Local)
        val providers = listOf(local, stream).associateBy { it.name }
        val queue = assertNotNull(Playlist("Mix", listOf(blocked, good, owned)).resolveQueue(providers, owned))
        assertEquals(listOf(good, owned), queue.items)
        assertEquals(1, queue.startIndex)
        assertNull(Playlist("Mix", listOf(blocked, good, owned)).resolveQueue(providers, blocked))
        assertTrue(stream.resolved.isEmpty())
    }

    @Test fun discoveryLoadsFeaturedAndPartnersButNotOtherDefaults() = runBlocking {
        val youtube = Fake("YouTube", setOf(Capability.Discover, Capability.Search, Capability.Playback)) { _, _, _ ->
            Page(listOf(Track("v1", "YouTube", "YT Song", Artist("A"), availability = Availability.Stream)))
        }
        val spotify = Fake("Spotify", setOf(Capability.Discover, Capability.Search, Capability.Playback)) { _, _, _ ->
            Page(listOf(Track("s1", "Spotify", "SP Song", Artist("B"), availability = Availability.Stream)))
        }
        val device = Fake("Device", setOf(Capability.Search, Capability.Playback))
        val catalogue = Catalogue(listOf(youtube, spotify, device), featured = youtube, discoverPartners = listOf(spotify))
        val feed = catalogue.load("")
        assertEquals(setOf("YouTube", "Spotify"), feed.tracks.map { it.provider }.toSet())
        assertTrue(device.browsed.isEmpty())
        assertTrue(spotify.browsed.isNotEmpty())
    }

    @Test fun blankQueryWithFilterDoesNotRunDiscovery() = runBlocking {
        val yt = Fake("YouTube", Capability.entries.toSet()) { _, _, _ ->
            Page(listOf(Track("v1", "YouTube", "T", Artist("A"), availability = Availability.Stream)))
        }
        val feed = Catalogue(listOf(yt), featured = yt).load("", filter = SearchFilter.Albums)
        assertTrue(feed.tracks.isEmpty())
        assertTrue(yt.browsed.isEmpty())
    }

    @Test fun findAlbumMatchesTitleAndArtistAndPrefersTrackProvider() = runBlocking {
        val wrongArtist = MusicCollection("wrong", "YouTube", CollectionKind.Album, "Kesariya", "Other Singer", artwork = "art", url = "yt://wrong")
        val ytRight = MusicCollection("yt-right", "YouTube", CollectionKind.Album, "Kesariya", "Arijit Singh", artwork = "art", url = "yt://right")
        val spotifyRight = MusicCollection("sp-right", "Spotify", CollectionKind.Album, "Kesariya", "Arijit Singh · 2022", artwork = "art", url = "spotify:album:1")
        val longer = MusicCollection("longer", "YouTube", CollectionKind.Album, "Kesariya Tera Ishq Nahi", "Arijit Singh", url = "yt://longer")
        val yt = Fake("YouTube", setOf(Capability.Collections)) { _, _, filter ->
            if (filter == SearchFilter.Albums) Page(collections = listOf(longer, wrongArtist, ytRight)) else Page()
        }
        val spotify = Fake("Spotify", setOf(Capability.Collections)) { _, _, filter ->
            if (filter == SearchFilter.Albums) Page(collections = listOf(spotifyRight)) else Page()
        }
        val catalogue = Catalogue(listOf(yt, spotify))

        assertEquals("yt-right", catalogue.findAlbum("Kesariya", "Arijit Singh", preferredProvider = "YouTube")?.id)
        assertEquals("sp-right", catalogue.findAlbum("Kesariya", "Arijit Singh", preferredProvider = "Spotify")?.id)
        assertNull(catalogue.findAlbum("Kesariya", "Nobody"))
        assertNull(catalogue.findAlbum("Kesariya Tera Ishq", "Arijit Singh"))
        assertTrue(yt.browsed.any { it.second == SearchFilter.Albums && it.first.contains("Kesariya") && it.first.contains("Arijit Singh") })
    }

    @Test fun artistCollectionsDeduplicateAcrossProvidersPreferringArtworkAndSpotify() = runBlocking {
        val ytArijitNoArt = MusicCollection("yt1", "YouTube", CollectionKind.Artist, "Arijit Singh", "YouTube", null, "yt://a1")
        val spArijit = MusicCollection("sp1", "Spotify", CollectionKind.Artist, "  arijit   singh ", "Spotify", "https://img/a", "sp://a1")
        val ytAtif = MusicCollection("yt2", "YouTube", CollectionKind.Artist, "Atif Aslam", "YouTube", "https://img/b", "yt://a2")
        val spAtif = MusicCollection("sp2", "Spotify", CollectionKind.Artist, "Atif Aslam", "Spotify", "https://img/b2", "sp://a2")
        val ytAlbum = MusicCollection("al1", "YouTube", CollectionKind.Album, "Greatest Hits", url = "yt://al1")
        val spAlbum = MusicCollection("al2", "Spotify", CollectionKind.Album, "Greatest Hits", url = "sp://al2")

        val yt = Fake("YouTube", setOf(Capability.Collections)) { _, _, filter ->
            if (filter == SearchFilter.Artists) Page(collections = listOf(ytArijitNoArt, ytAtif))
            else Page(collections = listOf(ytAlbum))
        }
        val sp = Fake("Spotify", setOf(Capability.Collections)) { _, _, filter ->
            if (filter == SearchFilter.Artists) Page(collections = listOf(spArijit, spAtif))
            else Page(collections = listOf(spAlbum))
        }
        val catalogue = Catalogue(listOf(yt, sp))
        val artists = catalogue.load("Arijit", filter = SearchFilter.Artists)
        assertEquals(2, artists.collections.size)
        assertEquals("sp1", artists.collections.first().id)
        assertEquals("sp2", artists.collections.last().id)

        val albums = catalogue.load("Greatest Hits", filter = SearchFilter.Albums)
        assertEquals(2, albums.collections.size) // Non-artist collections stay distinct.

        val matched = catalogue.findArtist("Arijit Singh")
        assertNotNull(matched)
        assertEquals("Spotify", matched.provider)
        assertEquals("sp1", matched.id)
    }
}
