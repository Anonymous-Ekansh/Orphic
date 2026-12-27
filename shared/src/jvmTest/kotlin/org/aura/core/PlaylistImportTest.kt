package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.*

private class ImportTestCipher : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray = ByteArray(plain.size) { i -> (plain[i].toInt() xor 0x3C).toByte() }
    override fun decrypt(sealed: ByteArray): ByteArray = ByteArray(sealed.size) { i -> (sealed[i].toInt() xor 0x3C).toByte() }
}

class PlaylistImportTest {
    @Test
    fun linkParserValidatesSpotifyAndYouTubeLinksAndRejectsUnsafeInputs() {
        val spWeb = PlaylistLinkParser.parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123")
        assertNotNull(spWeb)
        assertEquals(RemotePlaylistSource.Spotify, spWeb.source)
        assertEquals(CollectionKind.Playlist, spWeb.kind)
        assertEquals("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M", spWeb.canonicalUrl)

        val spIntl = PlaylistLinkParser.parse("https://open.spotify.com/intl-hi/album/4aawyAB9vmqN3uQ7FjRGTy")
        assertNotNull(spIntl)
        assertEquals(CollectionKind.Album, spIntl.kind)
        assertEquals("spotify:album:4aawyAB9vmqN3uQ7FjRGTy", spIntl.canonicalUrl)

        val spUri = PlaylistLinkParser.parse("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M")
        assertNotNull(spUri)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", spUri.id)

        val yt = PlaylistLinkParser.parse("https://music.youtube.com/playlist?list=PL1234567890abcdef&si=xyz")
        assertNotNull(yt)
        assertEquals(RemotePlaylistSource.YouTubeMusic, yt.source)
        assertEquals("PL1234567890abcdef", yt.id)

        assertNull(PlaylistLinkParser.parse("http://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(PlaylistLinkParser.parse("https://evil.example/playlist?list=PL1234"))
        assertNull(PlaylistLinkParser.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(PlaylistLinkParser.parse("not a url"))
    }

    @Test
    fun mergerSupportsMergeReplaceAndCopyWithoutDuplicating() {
        val t1 = Track("id1", "YouTube", "One", Artist("A"), durationMs = 1000L)
        val t2 = Track("id2", "YouTube", "Two", Artist("B"), durationMs = 2000L)
        val t3 = Track("id3", "Spotify", "Three", Artist("C"), durationMs = 3000L, credit = Credit("https://open.spotify.com/track/id3", "via YouTube"))
        val initial = Listening(playlists = listOf(Playlist("Roadtrip", listOf(t1, t2))))

        val (mergedState, mergedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t2, t3, t3), PlaylistMergeMode.Merge)
        assertEquals("Roadtrip", mergedList.name)
        assertEquals(listOf(t1, t2, t3), mergedList.tracks)
        assertEquals(1, mergedState.playlists.size)

        val (_, replacedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t3), PlaylistMergeMode.Replace)
        assertEquals(listOf(t3), replacedList.tracks)

        val (copiedState, copiedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t3), PlaylistMergeMode.Copy)
        assertEquals("Roadtrip (2)", copiedList.name)
        assertEquals(2, copiedState.playlists.size)
    }

    @Test
    fun pkceBuildsValidS256AuthorizeUrl() {
        assertTrue(SpotifyPkce.validClientId("0123456789abcdef0123456789ABCDEF"))
        assertFalse(SpotifyPkce.validClientId("too-short"))
        val verifier = SpotifyPkce.generateVerifier()
        val challenge = SpotifyPkce.codeChallenge(verifier)
        assertTrue(challenge.isNotBlank() && !challenge.contains('=') && !challenge.contains('+'))
        val url = SpotifyPkce.authorizeUrl("0123456789abcdef0123456789abcdef", "state123", challenge)
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("orphic%3A%2F%2Fspotify%2Fcallback"))
    }

    @Test
    fun youtubeLibraryClientListsPlaylistsAndStopsWhenNoContinuation() = runBlocking {
        var calls = 0
        val logs = mutableListOf<String>()
        val engine = MockEngine { request ->
            calls++
            val url = request.url.toString()
            assertTrue(url.contains("/youtubei/v1/browse"))
            respond(
                content = """
                    {
                      "contents": {
                        "items": [{
                          "musicTwoRowItemRenderer": {
                            "title": { "runs": [{ "text": "Late Night" }] },
                            "subtitle": { "runs": [{ "text": "Playlist • 12 songs" }] },
                            "navigationEndpoint": {
                              "browseEndpoint": { "browseId": "VLPLabcdef12345" }
                            },
                            "thumbnailRenderer": {
                              "musicThumbnailRenderer": {
                                "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/pl.jpg", "width": 544 }] }
                              }
                            }
                          }
                        }]
                      }
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val session = AuthSession(
            cookie = "SAPISID=secret_cookie_value",
            visitorData = "CgtVisitor",
            dataSyncId = "112233",
            profile = AccountProfile("Listener"),
        )
        val client = YouTubeLibraryClient(HttpClient(engine), { 1_700_000_000_000L }) { logs += it }
        val playlists = client.listPlaylists(session)
        assertEquals(1, calls) // Properly breaks when continuation is null.
        assertTrue(playlists.any { it.id == "LM" && it.title == "Liked Music" })
        val custom = playlists.first { it.id == "PLabcdef12345" }
        assertEquals("Late Night", custom.title)
        assertEquals(12, custom.trackCount)
        assertTrue(logs.none { it.contains("secret_cookie_value") })
    }

    @Test
    fun spotifyAuthStoreEncryptsAndRecoversCleanly() {
        val dir = Files.createTempDirectory("orphic-spotify-auth").toFile()
        try {
            val file = File(dir, "spotify_session.bin")
            val store = SpotifyAuthStore(file, ImportTestCipher())
            val session = SpotifySession(
                clientId = "0123456789abcdef0123456789abcdef",
                accessToken = "super_secret_access_token",
                refreshToken = "super_secret_refresh_token",
                expiresAtMs = 9_999_999L,
                profile = SpotifyAccountProfile("Anant", "anant_user", 10L),
            )
            store.save(session)
            assertFalse(file.readBytes().toString(Charsets.UTF_8).contains("super_secret_access_token"))
            assertEquals(session, store.load())

            file.writeBytes(byteArrayOf(0x09, 0x08))
            assertNull(store.load())
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun spotifyConnectClientFetchesPlaylistsAndTracksWithProvenance() = runBlocking {
        var apiCalls = 0
        val engine = MockEngine { request ->
            apiCalls++
            val path = request.url.encodedPath
            val body = when {
                path.endsWith("/me/playlists") -> """
                    {
                      "items": [{
                        "id": "37i9dQZF1DXcBWIGoYBM5M",
                        "name": "Focus Mix",
                        "owner": { "display_name": "Anant" },
                        "tracks": { "total": 1 },
                        "images": [{ "url": "https://i.scdn.co/image/cover", "width": 640 }]
                      }],
                      "next": null
                    }
                """.trimIndent()
                path.contains("/playlists/37i9dQZF1DXcBWIGoYBM5M/tracks") -> """
                    {
                      "items": [{
                        "track": {
                          "type": "track",
                          "is_local": false,
                          "id": "4uLU6hMCjMI75M1A2tKUQC",
                          "name": "Sample Song",
                          "duration_ms": 213000,
                          "artists": [{ "name": "Demo Artist" }],
                          "album": { "name": "Demo Album", "images": [{ "url": "https://i.scdn.co/image/a", "width": 300 }] }
                        }
                      }],
                      "next": null
                    }
                """.trimIndent()
                else -> "{}"
            }
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val session = SpotifySession(
            clientId = "0123456789abcdef0123456789abcdef",
            accessToken = "tok123",
            refreshToken = "ref123",
            expiresAtMs = 1_800_000_000_000L,
            profile = SpotifyAccountProfile("Anant", "anant_id"),
        )
        val client = SpotifyConnectClient(HttpClient(engine), { 1_700_000_000_000L })
        val (_, playlists) = client.listPlaylists(session)
        assertEquals(1, playlists.size)
        assertEquals("Focus Mix", playlists.first().title)

        val (_, tracks) = client.fetchPlaylistTracks(session, "37i9dQZF1DXcBWIGoYBM5M")
        assertEquals(1, tracks.size)
        assertEquals("Spotify", tracks.first().provider)
        assertEquals("via YouTube", tracks.first().credit?.license)
        assertEquals(2, apiCalls) // Stops after single page when next is null.
    }

    @Test
    fun youtubeTracksParserExtractsPlayableVideoItems() {
        val raw = """
            {
              "contents": {
                "items": [{
                  "musicResponsiveListItemRenderer": {
                    "playlistItemData": { "videoId": "dQw4w9WgXcQ" },
                    "flexColumns": [
                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Track Title" }] } } },
                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist Name • 3:45" }] } } }
                    ]
                  }
                }]
              }
            }
        """.trimIndent()
        val (tracks, next) = YouTubeLibraryParser.parseTracksPage(Json.parseToJsonElement(raw) as JsonObject)
        assertNull(next)
        assertEquals(1, tracks.size)
        assertEquals("dQw4w9WgXcQ", tracks.first().id)
        assertEquals("YouTube", tracks.first().provider)
        assertEquals(225_000L, tracks.first().durationMs)
    }
}
