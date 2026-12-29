package org.aura.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class InnerTubeParsingTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun playabilityDistinguishesRestrictionsFromTechnicalBlocks() {
        assertNull(InnerTubeJson.classifyPlayability("OK", ""))
        assertEquals(StreamFailure.Busy, InnerTubeJson.classifyPlayability("UNPLAYABLE", "Sign in to confirm you’re not a bot"))
        assertEquals(StreamFailure.SignIn, InnerTubeJson.classifyPlayability("LOGIN_REQUIRED", "Please sign in"))
        assertTrue(InnerTubeJson.isBotCheck("UNPLAYABLE", "Sign in to confirm you’re not a bot"))
        assertFalse(InnerTubeJson.isBotCheck("LOGIN_REQUIRED", "Please sign in"))
        assertEquals(StreamFailure.Missing, InnerTubeJson.classifyPlayability("UNPLAYABLE", "This video is not available"))
        assertEquals(StreamFailure.Denied, InnerTubeJson.classifyPlayability("UNPLAYABLE", "This video is age-restricted"))
        assertEquals(StreamFailure.Denied, InnerTubeJson.classifyPlayability("UNPLAYABLE", "This video is not available in your country"))
        assertEquals(StreamFailure.Busy, InnerTubeJson.classifyPlayability("UNPLAYABLE", "The page needs to be reloaded."))
        assertEquals(StreamFailure.Busy, InnerTubeJson.classifyPlayability("ERROR", "Something unknown"))
    }

    @Test fun audioFormatsPreferDirectThenBitrateAndIgnoreVideo() {
        val root = obj(
            """
            {"streamingData":{"expiresInSeconds":"21540","adaptiveFormats":[
              {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":170436,"url":"https://media/251","contentLength":"5367240","approxDurationMs":"296241"},
              {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":131154,"signatureCipher":"s=abc&sp=sig&url=https%3A%2F%2Fmedia%2F140"},
              {"itag":249,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":70811,"url":"https://media/249"},
              {"itag":599,"mimeType":"audio/mp4; codecs=\"mp4a.40.5\"","bitrate":32481},
              {"itag":137,"mimeType":"video/mp4; codecs=\"avc1\"","bitrate":4000000,"url":"https://media/137"}
            ]}}
            """.trimIndent()
        )
        val formats = InnerTubeJson.audioFormats(root)
        assertEquals(listOf(251, 249, 140), formats.map { it.itag })
        assertEquals("https://media/251", formats.first().url)
        assertEquals(5367240L, formats.first().contentLength)
        assertEquals("s=abc&sp=sig&url=https%3A%2F%2Fmedia%2F140", formats.last().cipher)
        assertEquals(21540L, InnerTubeJson.expiresInSeconds(root))
    }

    @Test fun audioFormatsRespectQualityAndParseLoudness() {
        val root = obj(
            """
            {
              "playerConfig":{"audioConfig":{"loudnessDb":-4.2}},
              "streamingData":{"adaptiveFormats":[
                {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":170436,"url":"https://media/251"},
                {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":131154,"url":"https://media/140"},
                {"itag":249,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":70811,"url":"https://media/249"}
              ]}
            }
            """.trimIndent()
        )
        assertEquals(listOf(251, 140, 249), InnerTubeJson.audioFormats(root, AudioQuality.High).map { it.itag })
        assertEquals(140, InnerTubeJson.audioFormats(root, AudioQuality.Balanced).first().itag)
        assertEquals(140, InnerTubeJson.audioFormats(root, AudioQuality.PreferAac).first().itag)
        assertEquals(251, InnerTubeJson.audioFormats(root, AudioQuality.PreferLossless).first().itag)
        val withFlac = obj(root.toString().replace("audio/mp4", "audio/flac"))
        assertEquals(140, InnerTubeJson.audioFormats(withFlac, AudioQuality.PreferLossless).first().itag)
        assertEquals(249, InnerTubeJson.audioFormats(root, AudioQuality.DataSaver).first().itag)
        assertEquals(-4.2f, InnerTubeJson.loudnessDb(root))
    }

    @Test fun searchParsesCompactVideoResults() {
        val root = obj(
            """
            {"contents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[
              {"compactVideoRenderer":{
                "videoId":"KrJ5c-Egz-U",
                "title":{"runs":[{"text":"Khat"}]},
                "longBylineText":{"runs":[{"text":"Navjot Ahuja - Topic"}]},
                "lengthText":{"runs":[{"text":"4:56"}]}
              }},
              {"compactVideoRenderer":{
                "videoId":"l6E16JAk_Fs",
                "title":{"runs":[{"text":"Navjot Ahuja - Khat (Official Lyrical Video)"}]},
                "shortBylineText":{"runs":[{"text":"Navjot Ahuja"}]},
                "lengthText":{"runs":[{"text":"4:57"}]}
              }}
            ]}}]}}}
            """.trimIndent()
        )
        val tracks = InnerTubeJson.searchTracks(root)
        assertEquals(2, tracks.size)
        val first = tracks.first()
        assertEquals("KrJ5c-Egz-U", first.id)
        assertEquals("YouTube", first.provider)
        assertEquals("Khat", first.title)
        assertEquals("Navjot Ahuja", first.artist.name)
        assertEquals(296000L, first.durationMs)
        assertEquals(Availability.Stream, first.availability)
        assertEquals("https://music.youtube.com/watch?v=KrJ5c-Egz-U", first.credit?.page)
        assertEquals(297000L, tracks[1].durationMs)
    }

    @Test fun webRemixSearchParsesMusicItemsAndContinuation() {
        val root = obj(
            """
            {
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {"musicResponsiveListItemRenderer": {
                      "overlay": {"musicItemThumbnailOverlayRenderer": {"content": {"musicPlayButtonRenderer": {"playNavigationEndpoint": {"watchEndpoint": {"videoId": "KrJ5c-Egz-U"}}}}}},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Khat"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Navjot Ahuja"}, {"text": " • "}, {"text": "Khat"}, {"text": " • "}, {"text": "4:57"}]}}}
                      ]
                    }}
                  ],
                  "continuations": [{"nextContinuationData": {"continuation": "CONT_NEXT"}}]
                }
              }
            }
            """.trimIndent()
        )
        val page = InnerTubeJson.searchPage(root)
        val track = assertNotNull(page.tracks.single())
        assertEquals("KrJ5c-Egz-U", track.id)
        assertEquals("Khat", track.title)
        assertEquals("Navjot Ahuja", track.artist.name)
        assertEquals("Khat", track.album?.title)
        assertEquals(297000L, track.durationMs)
        assertEquals("CONT_NEXT", page.continuation)
    }

    @Test fun webRemixSearchLeavesAlbumNullWhenRowHasOnlyArtistAndDuration() {
        val root = obj(
            """
            {
              "contents": {
                "musicShelfRenderer": {
                  "contents": [
                    {"musicResponsiveListItemRenderer": {
                      "playNavigationEndpoint": {"watchEndpoint": {"videoId": "KrJ5c-Egz-U"}},
                      "flexColumns": [
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Khat"}]}}},
                        {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Navjot Ahuja"}, {"text": " • "}, {"text": "4:57"}]}}}
                      ]
                    }}
                  ]
                }
              }
            }
            """.trimIndent()
        )
        val track = assertNotNull(InnerTubeJson.searchPage(root).tracks.single())
        assertEquals("Navjot Ahuja", track.artist.name)
        assertNull(track.album)
        assertEquals(297000L, track.durationMs)
    }

    @Test fun durationAndUrlHelpers() {
        assertEquals(297000L, InnerTubeJson.durationMs("4:57"))
        assertEquals(3723000L, InnerTubeJson.durationMs("1:02:03"))
        assertEquals(0L, InnerTubeJson.durationMs("LIVE"))
        assertEquals("https://media/x?cver=2.0&a=1", patchClientVersion("https://media/x?cver=1.0&a=1", "2.0"))
        val cipher = decodeQueryString("s=abc%3D&sp=sig&url=https%3A%2F%2Fmedia%2F140%3Fa%3D1")
        assertEquals("abc=", cipher["s"])
        assertEquals("https://media/140?a=1", cipher["url"])
        assertEquals("https://media/140?a=1&signature=a%2Bb", appendQueryParameter("https://media/140?a=1", "signature", "a+b"))
    }

    @Test fun unknownExtractionErrorsAreTechnicalNotRestrictions() {
        assertEquals(StreamFailure.Busy, classifyFailure(Exception("Extractor failed without a reason")))
        assertEquals(StreamFailure.Denied, classifyFailure(Exception("Status 403")))
        assertEquals(StreamFailure.Busy, classifyFailure(Exception("Sign in to confirm you're not a bot")))
        assertEquals(StreamFailure.SignIn, classifyFailure(Exception("Please sign in to continue")))
    }

    @Test fun radioPanelParsesTracksExcludesSeedAndExtractsContinuation() {
        val root = obj(
            """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [{
                        "tabRenderer": {
                          "content": {
                            "musicQueueRenderer": {
                              "content": {
                                "playlistPanelRenderer": {
                                  "contents": [
                                    {"playlistPanelVideoRenderer": {
                                      "videoId": "SeedTrack01",
                                      "title": {"runs": [{"text": "Seed Song"}]},
                                      "shortBylineText": {"runs": [{"text": "Seed Artist"}]},
                                      "lengthText": {"runs": [{"text": "3:20"}]}
                                    }},
                                    {"playlistPanelVideoRenderer": {
                                      "videoId": "NextTrack02",
                                      "title": {"runs": [{"text": "Midnight Glow"}]},
                                      "shortBylineText": {"runs": [{"text": "Nova - Topic • 2025"}]},
                                      "lengthText": {"runs": [{"text": "3:45"}]}
                                    }},
                                    {"playlistPanelVideoRenderer": {
                                      "videoId": "NextTrack03",
                                      "title": {"runs": [{"text": "Long Mix"}]},
                                      "longBylineText": {"runs": [{"text": "DJ Echo"}]},
                                      "lengthText": {"runs": [{"text": "4:10"}]}
                                    }}
                                  ],
                                  "continuations": [
                                    {"nextRadioContinuationData": {"continuation": "RADIO_CONT_1"}}
                                  ]
                                }
                              }
                            }
                          }
                        }
                      }]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val page = InnerTubeJson.parseRadioPage(root, excludeId = "SeedTrack01")
        assertEquals(listOf("NextTrack02", "NextTrack03"), page.tracks.map { it.id })
        assertEquals("Nova", page.tracks.first().artist.name)
        assertEquals(225_000L, page.tracks.first().durationMs)
        assertEquals("RADIO_CONT_1", page.continuation)
    }
}
