package org.aura.core

import kotlin.test.*

class PlaylistExportTest {
    @Test fun privatePathsAndInjectedDirectivesAreNeverShared() {
        val public = Track("abcdefghijk", "YouTube", "Title", Artist("Person"))
        val local = public.copy(id = "content://private/audio/7", provider = "Device", title = "One\n#EXTVLCOPT:bad")
        val lines = Playlist("Mix\r\n#play", listOf(public, local, public)).toM3u().lines()
        assertEquals(2, lines.count { it.endsWith("watch?v=abcdefghijk") })
        assertFalse(lines.any { it.contains("private") || it.startsWith("#EXTVLCOPT") || it == "#play" })
    }

    @Test fun playlistToM3uFormatsTracksAndLinksCleanly() {
        val pl = Playlist(
            "Road Trip",
            listOf(
                Track("abcdefghijk", "YouTube", "Khat", Artist("Navjot Ahuja"), durationMs = 296_000L, availability = Availability.Stream),
                Track("sp123456789", "Spotify", "Obsessed", Artist("Riar Saab"), durationMs = 190_000L, availability = Availability.MetadataOnly),
            ),
        )
        val m3u = pl.toM3u()
        assertTrue(m3u.startsWith("#EXTM3U\n#PLAYLIST:Road Trip"))
        assertTrue(m3u.contains("#EXTINF:296,Navjot Ahuja - Khat\nhttps://music.youtube.com/watch?v=abcdefghijk"))
        assertTrue(m3u.contains("https://open.spotify.com/track/sp123456789"))
    }
}
