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
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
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
    fun mergerSupportsMergeReplaceAndCopyPreservingIncomingOccurrences() {
        val t1 = Track("id1", "YouTube", "One", Artist("A"), durationMs = 1000L)
        val t2 = Track("id2", "YouTube", "Two", Artist("B"), durationMs = 2000L)
        val t3 = Track("id3", "Spotify", "Three", Artist("C"), durationMs = 3000L, credit = Credit("https://open.spotify.com/track/id3", "via YouTube"))
        val initial = Listening(playlists = listOf(Playlist("Roadtrip", listOf(t1, t2))))

        val (mergedState, mergedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t2, t3, t3), PlaylistMergeMode.Merge)
        assertEquals("Roadtrip", mergedList.name)
        assertEquals(listOf(t1, t2, t3, t3), mergedList.tracks)
        assertEquals(1, mergedState.playlists.size)

        val (_, replacedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t3), PlaylistMergeMode.Replace)
        assertEquals(listOf(t3), replacedList.tracks)

        val (copiedState, copiedList) = PlaylistImportMerger.apply(initial, "Roadtrip", listOf(t3), PlaylistMergeMode.Copy)
        assertEquals("Roadtrip (2)", copiedList.name)
        assertEquals(2, copiedState.playlists.size)
    }

    @Test
    fun wireCodecRoundTripsFieldsAndRejectsMalformedInput() {
        val encoded = wireMessage {
            int32(1, 42)
            text(2, "hello")
            bytes(3, wireMessage { text(1, "nested") })
            int64(4, 1_700_000_000L)
        }
        val decoded = WireDecoder(encoded)
        assertEquals(42, decoded.int(1))
        assertEquals("hello", decoded.text(2))
        assertEquals("nested", decoded.message(3)?.text(1))
        assertEquals(1_700_000_000L, decoded.varint(4))
        assertFailsWith<IllegalArgumentException> { WireDecoder(byteArrayOf(0x12, 0x7F)) }
    }

    @Test
    fun proofOfWorkSolvesTrailingZeroChallenge() = runBlocking {
        val context = "ctx".encodeToByteArray()
        val prefix = byteArrayOf(0x01, 0x02, 0x03)
        val suffix = ProofOfWork.solve(context, prefix, bits = 6)
        assertEquals(16, suffix.size)
        val digest = MessageDigest.getInstance("SHA-1").digest(prefix + suffix)
        assertTrue(java.lang.Long.numberOfTrailingZeros(ByteBuffer.wrap(digest).getLong(12)) >= 6)
    }

    @Test
    fun rootlistParserExtractsPlaylistsAndSkipsUnavailableRows() {
        val picture = ByteArray(20) { 0xAB.toByte() }
        val raw = wireMessage {
            bytes(5, wireMessage {
                bytes(3, wireMessage { text(1, "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M") })
                bytes(3, wireMessage { text(1, "spotify:playlist:4aawyAB9vmqN3uQ7FjRGTy") })
                bytes(4, wireMessage {
                    bytes(2, wireMessage {
                        text(1, "Focus Flow")
                        bytes(3, picture)
                    })
                    int32(3, 18)
                    text(5, "anant")
                    int32(9, 0)
                })
                bytes(4, wireMessage {
                    bytes(2, wireMessage { text(1, "Gone List") })
                    int32(9, 808) // sint32(808) == 404
                })
            })
        }
        val parsed = SpotifyRootlistParser.parse(raw)
        assertEquals(1, parsed.size)
        assertEquals("Focus Flow", parsed.first().title)
        assertEquals(18, parsed.first().trackCount)
        assertEquals("anant", parsed.first().subtitle)
        assertEquals("https://i.scdn.co/image/${"ab".repeat(20)}", parsed.first().artwork)
    }

    @Test
    fun spotifyAuthStoreEncryptsAndRecoversCleanly() {
        val dir = Files.createTempDirectory("orphic-spotify-auth").toFile()
        try {
            val file = File(dir, "spotify_session.bin")
            val store = SpotifyAuthStore(file, ImportTestCipher())
            val session = SpotifySession(
                username = "anant_user",
                storedCredentialBase64 = "c2VjcmV0X2NyZWQ=",
                accessToken = "super_secret_access_token",
                expiresAtMs = 9_999_999L,
                deviceId = "dev-123",
                profile = SpotifyAccountProfile("Anant", "anant_user", 10L),
            )
            store.save(session)
            val rawText = file.readBytes().toString(Charsets.UTF_8)
            assertFalse(rawText.contains("super_secret_access_token"))
            assertFalse(rawText.contains("c2VjcmV0X2NyZWQ="))
            assertEquals(session, store.load())

            file.writeBytes(byteArrayOf(0x09, 0x08))
            assertNull(store.load())
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun spotifyConnectClientEmailOtpAndRootlistFlowWorks() = runBlocking {
        var loginCalls = 0
        val logs = mutableListOf<String>()
        val engine = MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/v1/clienttoken") -> respond(
                    content = wireMessage {
                        bytes(2, wireMessage {
                            text(1, "ctok_demo")
                            int32(2, 3600)
                        })
                    },
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/x-protobuf"),
                )
                path.endsWith("/v4/login") -> {
                    loginCalls++
                    val payload = if (loginCalls == 1) {
                        wireMessage {
                            bytes(3, wireMessage {
                                bytes(1, wireMessage {
                                    bytes(2, wireMessage { int32(1, 1); int32(2, 6) })
                                })
                            })
                            bytes(5, byteArrayOf(1, 2, 3, 4))
                        }
                    } else {
                        wireMessage {
                            bytes(1, wireMessage {
                                text(1, "anant_id")
                                text(2, "access_tok_secret")
                                bytes(3, byteArrayOf(9, 8, 7))
                                int32(4, 3600)
                            })
                        }
                    }
                    respond(
                        content = payload,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/x-protobuf"),
                    )
                }
                path.contains("/user-profile-view/v3/profile/") -> respond(
                    content = """{"name":"Anant Display"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                path.contains("/rootlist") -> respond(
                    content = wireMessage {
                        bytes(5, wireMessage {
                            bytes(3, wireMessage { text(1, "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M") })
                            bytes(4, wireMessage {
                                bytes(2, wireMessage { text(1, "Daily Drive") })
                                int32(3, 5)
                                text(5, "anant_id")
                            })
                        })
                    },
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/x-protobuf"),
                )
                path.contains("/playlist/v2/playlist/") -> respond(
                    content = wireMessage {
                        int32(2, 1)
                        bytes(5, wireMessage {
                            bytes(3, wireMessage { text(1, "spotify:track:4uLU6hMCjMI75M1A2tKUQC") })
                            bytes(3, wireMessage { text(1, "spotify:local:Artist:Album:Title:180") })
                        })
                    },
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/x-protobuf"),
                )
                path.endsWith("/extended-metadata/v0/extended-metadata") -> {
                    val sampleGid = java.math.BigInteger.ONE.shiftLeft(60).toByteArray().let { src ->
                        ByteArray(16).also { dst -> src.copyInto(dst, 16 - src.size.coerceAtMost(16)) }
                    }
                    val trackId = SpotifyTrackMetadataParser.trackIdFromGid(sampleGid)!!
                    val artHash = ByteArray(20) { 0xCD.toByte() }
                    val trackProto = wireMessage {
                        bytes(1, sampleGid)
                        text(2, "Sample Song")
                        bytes(3, wireMessage {
                            bytes(1, sampleGid)
                            text(2, "Demo Album")
                            bytes(9, wireMessage {
                                bytes(1, artHash)
                                int32(3, 1280) // sint32(1280) == 640
                            })
                        })
                        bytes(4, wireMessage { text(2, "Demo Artist") })
                        int32(7, 426000) // sint32(426000) == 213000ms
                    }
                    val expectedUri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
                    val responseProto = wireMessage {
                        bytes(2, wireMessage {
                            bytes(1, wireMessage { int32(1, 200) })
                            bytes(3, wireMessage {
                                bytes(1, wireMessage { int32(1, 200) })
                                text(2, expectedUri)
                                bytes(3, wireMessage { bytes(2, trackProto) })
                            })
                        })
                    }
                    assertTrue(trackId.length == 22)
                    respond(
                        content = responseProto,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/x-protobuf"),
                    )
                }
                else -> respond(ByteArray(0), status = HttpStatusCode.NotFound)
            }
        }
        val client = SpotifyConnectClient(HttpClient(engine), { 1_700_000_000_000L }, { logs += it })
        var askedLength = 0
        val session = client.signInWithEmail("listener@example.com") { len ->
            askedLength = len
            "123456"
        }
        assertEquals(6, askedLength)
        assertEquals("anant_id", session.username)
        assertEquals("Anant Display", session.profile.displayName)
        assertTrue(logs.none { it.contains("listener@example.com") || it.contains("123456") || it.contains("access_tok_secret") })

        val (_, playlists) = client.listPlaylists(session)
        assertEquals(1, playlists.size)
        assertEquals("Daily Drive", playlists.first().title)

        val (_, tracks) = client.fetchPlaylistTracks(session, "37i9dQZF1DXcBWIGoYBM5M")
        assertEquals(1, tracks.size)
        assertEquals("Spotify", tracks.first().provider)
        assertEquals("Sample Song", tracks.first().title)
        assertEquals("Demo Artist", tracks.first().artist.name)
        assertEquals(213_000L, tracks.first().durationMs)
        assertEquals("https://i.scdn.co/image/${"cd".repeat(20)}", tracks.first().artwork)
        assertEquals(Availability.MetadataOnly, tracks.first().availability)
        assertNull(tracks.first().credit?.license)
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
        assertEquals(1, calls)
        assertTrue(playlists.any { it.id == "LM" && it.title == "Liked Music" })
        val custom = playlists.first { it.id == "PLabcdef12345" }
        assertEquals("Late Night", custom.title)
        assertEquals(12, custom.trackCount)
        assertTrue(logs.none { it.contains("secret_cookie_value") })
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

    @Test
    fun mergePreservesLargeExistingPlaylistsMetadataAndIntentionalDuplicates() {
        fun track(id: String) = Track(id, "YouTube", "Title $id", Artist("Artist"), durationMs = 180_000L)

        for (size in listOf(499, 500, 501, 1000, 5000)) {
            val existingTracks = (1..size).map { track("e$it") }
            val incomingTracks = listOf(track("e1"), track("new1"), track("new2"))
            val initial = Listening(
                playlists = listOf(
                    Playlist(
                        name = "Archive",
                        tracks = existingTracks,
                        description = "My curated notes",
                        source = "YouTubeMusic",
                        sourceId = "PL_ORIG",
                    )
                )
            )
            val (mergedState, merged) = PlaylistImportMerger.apply(initial, "Archive", incomingTracks, PlaylistMergeMode.Merge)
            assertEquals(size + 2, merged.tracks.size, "Expected all $size existing tracks plus 2 new tracks")
            assertEquals("e1", merged.tracks.first().id)
            assertEquals("e$size", merged.tracks[size - 1].id)
            assertEquals("new1", merged.tracks[size].id)
            assertEquals("new2", merged.tracks[size + 1].id)
            assertEquals("My curated notes", merged.description)
            assertEquals("YouTubeMusic", merged.source)
            assertEquals("PL_ORIG", merged.sourceId)

            // Repeated merge is idempotent.
            val (_, reMerged) = PlaylistImportMerger.apply(mergedState, "Archive", incomingTracks, PlaylistMergeMode.Merge)
            assertEquals(merged.tracks.size, reMerged.tracks.size)
            assertEquals(merged.tracks, reMerged.tracks)
        }

        // Intentional duplicate tracks already inside the existing playlist stay intact.
        val dup = track("dup")
        val withDup = Listening(playlists = listOf(Playlist("Mix", listOf(dup, track("a"), dup))))
        val (_, mergedDup) = PlaylistImportMerger.apply(withDup, "Mix", listOf(dup, track("b")), PlaylistMergeMode.Merge)
        assertEquals(listOf("dup", "a", "dup", "b"), mergedDup.tracks.map { it.id })
    }
}
