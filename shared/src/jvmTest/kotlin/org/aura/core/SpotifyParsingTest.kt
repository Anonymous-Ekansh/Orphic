package org.aura.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class SpotifyParsingTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun totpMatchesRfcReferenceVector() {
        assertEquals("742275", SpotifyTotp.code("JBSWY3DPEHPK3PXP", 1_234_567_890L))
        assertTrue(SpotifyTotp.validSecret("JBSWY3DPEHPK3PXP"))
        assertFalse(SpotifyTotp.validSecret("not base32!"))
    }

    @Test fun searchParsesTracksAlbumsPlaylistsAndArtists() {
        val data = obj(
            """
            {"searchV2":{
              "tracksV2":{"totalCount":2,"items":[{"item":{"data":{
                "uri":"spotify:track:t1","name":"Tu Mil Jaaye (From \"KING\")","duration":{"totalMilliseconds":315000},
                "artists":{"items":[{"profile":{"name":"Sachin-Jigar"}},{"profile":{"name":"Arijit Singh"}}]},
                "albumOfTrack":{"name":"KING","coverArt":{"sources":[{"url":"https://img/small","width":64,"height":64},{"url":"https://img/big","width":640,"height":640}]}},
                "playability":{"playable":true}}}}]},
              "albumsV2":{"totalCount":1,"items":[{"data":{"uri":"spotify:album:a1","name":"Album One","date":{"year":2026},
                "artists":{"items":[{"profile":{"name":"Artist One"}}]},"coverArt":{"sources":[{"url":"https://img/album"}]}}}]},
              "playlists":{"totalCount":1,"items":[{"data":{"uri":"spotify:playlist:p1","name":"Hot Hits Hindi",
                "ownerV2":{"data":{"name":"Spotify"}},"images":{"items":[{"sources":[{"url":"https://img/pl"}]}]}}}]},
              "artists":{"totalCount":1,"items":[{"data":{"uri":"spotify:artist:ar1","profile":{"name":"Arijit Singh"},
                "visuals":{"avatarImage":{"sources":[{"url":"https://img/ar"}]}}}}]}
            }}
            """.trimIndent()
        )
        val songs = SpotifyJson.parseSearch(data, SearchFilter.Songs, 0)
        val track = assertNotNull(songs.tracks.single())
        assertEquals("t1", track.id)
        assertEquals("Spotify", track.provider)
        assertEquals("Sachin-Jigar, Arijit Singh", track.artist.name)
        assertEquals("https://img/big", track.artwork)
        assertEquals(Availability.MetadataOnly, track.availability)
        assertNull(track.credit?.license)
        assertEquals("https://open.spotify.com/track/t1", track.credit?.page)
        assertEquals(1, songs.next)

        val albums = SpotifyJson.parseSearch(data, SearchFilter.Albums, 0)
        assertEquals(CollectionKind.Album, albums.collections.single().kind)
        assertEquals("Artist One · 2026", albums.collections.single().subtitle)

        val playlists = SpotifyJson.parseSearch(data, SearchFilter.Playlists, 0)
        assertEquals("Hot Hits Hindi", playlists.collections.single().title)
        assertEquals("https://img/pl", playlists.collections.single().artwork)

        val artists = SpotifyJson.parseSearch(data, SearchFilter.Artists, 0)
        assertEquals(CollectionKind.Artist, artists.collections.single().kind)
        assertEquals("https://img/ar", artists.collections.single().artwork)
    }

    @Test fun playlistAndAlbumPagesKeepPaging() {
        val playlist = obj(
            """
            {"playlistV2":{"uri":"spotify:playlist:p1","name":"Hot Hits Hindi","ownerV2":{"data":{"name":"Spotify"}},
              "images":{"items":[{"sources":[{"url":"https://img/pl"}]}]},
              "content":{"totalCount":50,"items":[{"itemV2":{"data":{
                "uri":"spotify:track:t1","name":"Song One","trackDuration":{"totalMilliseconds":200000},
                "artists":{"items":[{"profile":{"name":"Singer"}}]},
                "albumOfTrack":{"name":"Album","coverArt":{"sources":[{"url":"https://img/a"}]}}}}}]}}}
            """.trimIndent()
        )
        val meta = assertNotNull(SpotifyJson.playlistCollection(playlist))
        assertEquals("Hot Hits Hindi", meta.title)
        assertEquals(50, meta.trackCount)
        val page = SpotifyJson.parsePlaylist(playlist, 0)
        assertEquals("Song One", page.tracks.single().title)
        assertEquals("https://img/a", page.tracks.single().album?.artwork)
        assertEquals(1, page.next)

        val album = obj(
            """
            {"albumUnion":{"name":"Scorpion","artists":{"items":[{"profile":{"name":"Drake"}}]},
              "coverArt":{"sources":[{"url":"https://img/scorpion"}]},
              "tracksV2":{"totalCount":25,"items":[{"track":{"uri":"spotify:track:a1","name":"Survival",
                "duration":{"totalMilliseconds":136186},"artists":{"items":[{"profile":{"name":"Drake"}}]}}}]}}}
            """.trimIndent()
        )
        val tracks = SpotifyJson.parseAlbum(album, 0)
        assertEquals("Survival", tracks.tracks.single().title)
        assertEquals("Scorpion", tracks.tracks.single().album?.title)
        assertEquals("https://img/scorpion", tracks.tracks.single().artwork)
        assertEquals(1, tracks.next)
    }

    @Test fun artistPageReturnsTopTracksAndRelatedArtists() {
        val artist = obj(
            """
            {"artistUnion":{"discography":{"topTracks":{"items":[{"track":{"uri":"spotify:track:t1","name":"Top Song",
              "duration":{"totalMilliseconds":200000},"artists":{"items":[{"profile":{"name":"Shreya Ghoshal"}}]},
              "albumOfTrack":{"name":"Album","coverArt":{"sources":[{"url":"https://img/a"}]}}}}]}},
              "relatedContent":{"relatedArtists":{"items":[{"uri":"spotify:artist:ar2","profile":{"name":"Arijit Singh"},
                "visuals":{"avatarImage":{"sources":[{"url":"https://img/ar2"}]}}}]}}}}
            """.trimIndent()
        )
        val page = SpotifyJson.parseArtist(artist)
        assertEquals("Top Song", page.tracks.single().title)
        assertEquals("Arijit Singh", page.collections.single().title)
        assertEquals(CollectionKind.Artist, page.collections.single().kind)
    }

    @Test fun matchingRejectsDifferentRecordingsAndAcceptsExactOnes() {
        val exact = assertNotNull(
            matchScore("Kesariya (From \"Brahmastra\")", "Arijit Singh", 269000, "Kesariya", "Arijit Singh", 269000)
        )
        assertTrue(exact > 0.55)
        assertNull(matchScore("Same Title", "First Artist", 0, "Same Title", "Another Singer", 0))
        assertNull(matchScore("Same Title", "", 200000, "Same Title", "Another Singer", 200000))
        assertNull(matchScore("Kesariya", "Arijit Singh", 269000, "Kesariya (Remix)", "Arijit Singh", 269000))
        assertNull(matchScore("Kesariya (Remix)", "Arijit Singh", 269000, "Kesariya", "Arijit Singh", 269000))
        assertNull(matchScore("Kesariya", "Arijit Singh", 269000, "Kesariya", "Arijit Singh", 90000))
        assertNull(matchScore("Kesariya", "Arijit Singh", 269000, "Shape of You", "Ed Sheeran", 269000))
        assertNotNull(matchScore("KALYANI", "ARJN, Shreya Ghoshal", 269000, "KALYANI (with Shreya Ghoshal) OFFICIAL MUSIC VIDEO", "ARJN", 269000))
        assertNotNull(matchScore("Apna Bana Le - From \"Bhediya\"", "Sachin-Jigar, Arijit Singh", 261000, "Apna Bana Le", "Arijit Singh - Topic", 261000))
        assertNotNull(matchScore("Chaleya", "Anirudh Ravichander, Arijit Singh", 200000, "Chaleya", "Pritam & Arijit Singh", 201000))
        assertNotNull(matchScore("Tum Hi Ho", "Arijit Singh", 262000, "Tum Hi Ho | Arijit Singh | Aashiqui 2", "T-Series", 262000))
        assertNull(matchScore("Tum Hi Ho", "Arijit Singh", 262000, "Tum Hi Ho | Arijit Singh (Lofi)", "T-Series", 262000))
        assertNull(matchScore("Tum Hi Ho", "Arijit Singh", 262000, "Tum Hi Ho | Arijit Singh | Aashiqui 2", "T-Series", 120000))
        // Stricter version, duration, and missing-duration checks.
        assertNull(matchScore("Midnight", "Artist A", 200_000, "Midnight (Extended)", "Artist A", 200_000))
        assertNull(matchScore("Midnight", "Artist A", 200_000, "Midnight (Demo)", "Artist A", 200_000))
        assertNull(matchScore("Midnight", "Artist A", 200_000, "Midnight Tribute", "Artist A", 200_000))
        assertNull(matchScore("Midnight", "Artist A", 200_000, "Midnight 8D", "Artist A", 200_000))
        assertNull(matchScore("Midnight", "Artist A", 200_000, "Midnight", "Artist A", 218_000))
        assertNull(matchScore("Tum Hi Ho", "Arijit Singh", 262_000, "Tum Hi Ho | Arijit Singh", "T-Series", 0))
    }

    @Test fun selectBestVideoRejectsAmbiguousDifferentDurationAndLowConfidenceMatches() {
        val target = Track("sp1", "Spotify", "Midnight City", Artist("M83"), durationMs = 243_000L, availability = Availability.Stream)
        val exact = Track("yt1", "YouTube", "Midnight City", Artist("M83"), durationMs = 243_000L, availability = Availability.Stream)
        val wrongCut = Track("yt2", "YouTube", "Midnight City", Artist("M83"), durationMs = 250_000L, availability = Availability.Stream)
        assertEquals("yt1", selectBestVideoId(target, listOf(exact)))

        // Two equally close candidates with materially different durations (> 2s apart) must fail conservatively.
        val closeA = Track("ytA", "YouTube", "Midnight City", Artist("M83"), durationMs = 241_000L, availability = Availability.Stream)
        val closeB = Track("ytB", "YouTube", "Midnight City", Artist("M83"), durationMs = 245_000L, availability = Availability.Stream)
        assertNull(selectBestVideoId(target, listOf(closeA, closeB)))

        // An exact duration match cleanly wins over a 3s-off cut.
        val offBy3s = Track("yt3s", "YouTube", "Midnight City", Artist("M83"), durationMs = 246_000L, availability = Availability.Stream)
        assertEquals("yt1", selectBestVideoId(target, listOf(exact, offBy3s)))

        // Identical recordings with matching durations within 2s stay unambiguous (closer duration wins).
        val dupB = Track("ytC", "YouTube", "Midnight City", Artist("M83"), durationMs = 242_000L, availability = Availability.Stream)
        assertEquals("ytC", selectBestVideoId(target, listOf(closeA, dupB)))
        assertNull(selectBestVideoId(target, listOf(Track("ytLow", "YouTube", "Midnight", Artist("M83"), durationMs = 0L))))
        assertNull(selectBestVideoId(target, emptyList()))
        assertNotNull(selectBestVideoId(target, listOf(wrongCut)))
    }
}
