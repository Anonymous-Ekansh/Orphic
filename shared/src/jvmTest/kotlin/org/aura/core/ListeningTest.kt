package org.aura.core

import java.nio.file.Files
import kotlin.test.*

class ListeningTest {
    @Test fun savedMusicUsesProviderAndIdAndSurvivesReopening() {
        val folder = Files.createTempDirectory("orphic").toFile()
        val file = folder.resolve("user.json")
        try {
            val a = Track("same", "Device", "Test", Artist("A"), availability = Availability.Local)
            val b = a.copy(provider = "Second")
            val saved = Listening(
                themeMode = ThemeMode.Light,
                playerStyle = PlayerStyle.FullBleed,
                ambientGlow = false,
                glassBlur = false,
                inlineLyrics = false,
                skipSilence = true,
                playbackSpeed = 1.25f,
            ).heard(a).heard(b).heard(a).toggle(a)
                .save("Set", a).save("Set", a.copy(title = "Updated")).save("Set", b)
            val store = ListeningStore(file)
            store.write(Listening())
            store.write(saved)
            assertEquals(saved, ListeningStore(file).read())
            assertEquals(listOf(a, b), saved.recent)
            assertEquals(listOf(a, b), saved.playlists.single().tracks)
            assertTrue(saved.remove(a, "Set").favourite(a))
            assertFalse(saved.remove(a).favourite(a))
            assertEquals(listOf(b), saved.remove(a).recent)
            assertEquals(saved.recent, saved.copy(pauseHistory = true).heard(Track("c", "Device", "C", Artist("A"))).recent)
        } finally {
            file.delete()
            folder.delete()
        }
    }

    @Test fun legacyJsonWithSnowFieldLoadsCleanly() {
        val folder = Files.createTempDirectory("orphic-legacy").toFile()
        val file = folder.resolve("user.json")
        try {
            file.writeText("""{"favourites":[],"playlists":[],"recent":[],"snow":true}""")
            val loaded = ListeningStore(file).read()
            assertEquals(ThemeMode.Dark, loaded.themeMode)
            assertEquals(PlayerStyle.Card, loaded.playerStyle)
            assertEquals(1.0f, loaded.playbackSpeed)
            assertFalse(loaded.skipSilence)
        } finally {
            file.delete()
            folder.delete()
        }
    }
}
