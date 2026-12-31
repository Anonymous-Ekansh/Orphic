package org.aura.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class MusicVideoTest {
    private val song = Track("fixture0001", "YouTube", "Lights", Artist("Neon"), durationMs = 180_000, availability = Availability.Stream)
    private val official = "MUSIC_VIDEO_TYPE_OMV"

    @Test fun mapsOnlyTheSelectedSongsOfficialEdits() {
        fun panel(type: String) = Json.parseToJsonElement("""{"playlistPanelVideoWrapperRenderer":{
            "primaryRenderer":{"playlistPanelVideoRenderer":{"videoId":"fixture0001","musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}},
            "counterpart":[{"counterpartRenderer":{"playlistPanelVideoRenderer":{"videoId":"visual00001","musicVideoType":"$type"}},
            "segmentMap":{"segment":[
                {"primaryVideoStartTimeMilliseconds":"60000","counterpartVideoStartTimeMilliseconds":"73000"},
                {"primaryVideoStartTimeMilliseconds":0,"counterpartVideoStartTimeMilliseconds":3000}
            ]}}]}}""").jsonObject
        val link = assertNotNull(linkedVideo(panel(official), song.id))
        assertEquals("visual00001", link.id)
        assertEquals(4000, link.positionMs(1000))
        assertEquals(74000, link.positionMs(61000))
        assertEquals(1000, linkedVideo(panel(official), link.id)?.positionMs(1000))
        assertNull(linkedVideo(panel(official), "fixture0002"))
        assertNull(linkedVideo(panel("MUSIC_VIDEO_TYPE_UGC"), song.id))
    }

    @Test fun searchRequiresOfficialTypeArtistDurationAndVersion() {
        val candidate = MusicVideoItem(song.copy(id = "visual00001"), official, 0)
        assertEquals(candidate.track.id, matchOfficialVideo(song, listOf(candidate))?.id)
        assertNull(matchOfficialVideo(song, listOf(
            candidate.copy(type = "MUSIC_VIDEO_TYPE_ATV"),
            candidate.copy(track = candidate.track.copy(availability = Availability.MetadataOnly)),
            candidate.copy(track = candidate.track.copy(artist = Artist("Other"))),
            candidate.copy(track = candidate.track.copy(durationMs = 0)),
            candidate.copy(track = candidate.track.copy(title = "Lights (Remix)")),
        )))
    }

    @Test fun officialVideoWithAnExtendedEditNeedsAnExplicitProviderLink() {
        val studio = song.copy(durationMs = 226_000)
        val extended = MusicVideoItem(studio.copy(id = "visual00001", durationMs = 244_000), official, 0)
        assertNull(matchOfficialVideo(studio, listOf(extended)))
    }

    @Test fun rejectsIncompatibleFormatsBeforeProbing() {
        val response = Json.parseToJsonElement("""{"streamingData":{"adaptiveFormats":[
            {"itag":1,"width":640,"height":360,"mimeType":"audio/mp4","url":"a"},
            {"itag":2,"width":640,"height":360,"mimeType":"video/mp4; codecs=av01.0.04","url":"b"},
            {"itag":3,"width":1280,"height":720,"mimeType":"video/mp4; codecs=avc1.4d401f","url":"c"}],
            "formats":[{"itag":4,"width":640,"height":360,"mimeType":"video/mp4; codecs=avc1.4d401e","url":"d"}]}}""").jsonObject
        val formats = InnerTubeJson.videoFormats(response) { _, _, height, _ -> height <= 360 }
        assertEquals(listOf(4), formats.map { it.itag })
    }

    @Test fun shelfRequiresExplicitTagAndOfficialOrPopularVideo() {
        val row = Json.parseToJsonElement("""{"musicResponsiveListItemRenderer":{
            "navigationEndpoint":{"watchEndpoint":{"videoId":"visual00001","musicVideoType":"MUSIC_VIDEO_TYPE_UGC"}},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lights Mashup"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Neon • 1.2M views • 3:00"}]}}}]}}""").jsonObject
        val upload = musicVideos(row).single()
        assertEquals(1_200_000, upload.views)
        assertEquals(listOf(upload.track), qualityRemixes(listOf(upload)))
        val remix = upload.copy(type = official, views = 0, track = upload.track.copy(title = "Lights Remix"))
        assertEquals(listOf(remix.track), qualityRemixes(listOf(remix)))
        assertTrue(qualityRemixes(listOf(upload.copy(views = 999_999))).isEmpty())
        for (bad in listOf("Lights x Neon", "Lights Remix Slowed+Reverb", "Lights Mashup Teaser", "Lights Acoustic")) {
            assertTrue(qualityRemixes(listOf(remix.copy(track = remix.track.copy(title = bad)))).isEmpty())
        }
    }
}
