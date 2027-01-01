package org.aura.core

import java.nio.file.Files
import kotlin.test.*

class ListeningTest {
    @Test fun setupIsOnlyForNewProfilesAndOnlyKnownStylesCanBeSent() {
        val folder = Files.createTempDirectory("setup").toFile()
        try {
            val store = ListeningStore(folder.resolve("profile.json"))
            val fresh = store.read()
            assertFalse(fresh.setupComplete)
            assertTrue(store.decode("{}").setupComplete)
            assertNull(fresh.copy(discoveryStyle = "Jazz").discoveryQuery())
            store.write(fresh.copy(setupComplete = true, discoveryStyle = "Jazz"))
            assertEquals("Jazz music", store.read().discoveryQuery())
            assertNull(store.read().copy(discoveryStyle = "personal information").discoveryQuery())
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun savedMusicUsesProviderAndIdAndSurvivesReopening() {
        val folder = Files.createTempDirectory("orphic").toFile()
        val file = folder.resolve("user.json")
        try {
            val a = Track("same", "Device", "Test", Artist("A"), availability = Availability.Local)
            val b = a.copy(provider = "Second")
            val saved = Listening(
                themeMode = ThemeMode.Light,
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
            assertEquals(AccentPreset.Lime, loaded.accent)
            assertEquals(MotionMode.System, loaded.motionMode)
            assertTrue(loaded.marqueeEnabled)
            for (retired in listOf("Card", "FullBleed")) {
                val store = ListeningStore(file)
                val old = store.decode("""{"playerStyle":"$retired","themeMode":"Light","searchHistory":["saved"]}""")
                assertEquals(ThemeMode.Light, old.themeMode)
                assertEquals(listOf("saved"), old.searchHistory)
                assertFalse("playerStyle" in store.encode(old))
            }
            assertEquals(1.0f, loaded.playbackSpeed)
            assertFalse(loaded.skipSilence)
            assertTrue(loaded.searchHistory.isEmpty())
            assertEquals(LibrarySort.Default, loaded.librarySort)
        } finally {
            file.delete()
            folder.delete()
        }
    }

    @Test fun searchHistoryRenameSaveQueueAndSortWorkCleanly() {
        val t1 = Track("1", "Device", "Zebra", Artist("Beta"), durationMs = 200_000)
        val t2 = Track("2", "Device", "Alpha", Artist("Alpha"), durationMs = 100_000)
        val t3 = Track("3", "Device", "Middle", Artist("Gamma"), durationMs = 300_000)
        var state = Listening()
            .rememberedSearch("  Hindi hits ")
            .rememberedSearch("a") // too short, ignored
            .rememberedSearch("Ed Sheeran")
            .rememberedSearch("hindi hits")
        assertEquals(listOf("hindi hits", "Ed Sheeran"), state.searchHistory)
        assertEquals(listOf("Ed Sheeran"), state.removeSearch("Hindi Hits").searchHistory)

        state = state.saveQueueAsPlaylist("Roadtrip", listOf(t1, t2, t1, t3))
        assertEquals(listOf(t1, t2, t1, t3), state.playlists.single().tracks)
        state = state.renamePlaylist("Roadtrip", "Late Drive")
        assertEquals("Late Drive", state.playlists.single().name)
        assertEquals(listOf(t1, t2, t1, t3), state.playlists.single().tracks)

        assertEquals(listOf(t2, t3, t1), listOf(t1, t2, t3).sortedByMode(LibrarySort.Title))
        assertEquals(listOf(t2, t1, t3), listOf(t1, t2, t3).sortedByMode(LibrarySort.Artist))
        assertEquals(listOf(t3, t1, t2), listOf(t1, t2, t3).sortedByMode(LibrarySort.Duration))
    }

    @Test fun normalizedVolumeOnlyAttenuatesAndNeverClips() {
        assertEquals(1.0f, normalizedVolume(null))
        assertEquals(1.0f, normalizedVolume(-4.0f))
        assertEquals(1.0f, normalizedVolume(0.0f))
        assertTrue(normalizedVolume(6.0f) in 0.49f..0.51f)
        assertEquals(0.2f, normalizedVolume(24.0f))
    }

    @Test fun savingTrackPreservesPlaylistMetadataAndChecksNamesCaseInsensitively() {
        val t1 = Track("1", "YouTube", "One", Artist("A"), durationMs = 180_000L)
        val t2 = Track("2", "YouTube", "Two", Artist("B"), durationMs = 180_000L)
        val initial = Listening(
            playlists = listOf(
                Playlist("Focus", listOf(t1), description = "Deep work", source = "SpotifyLink", sourceId = "spotify:playlist:abc"),
                Playlist("Chill", listOf(t1)),
            )
        )
        val saved = initial.save("Focus", t2)
        val focus = saved.playlists.first { it.name == "Focus" }
        assertEquals(listOf(t1, t2), focus.tracks)
        assertEquals("Deep work", focus.description)
        assertEquals("SpotifyLink", focus.source)
        assertEquals("spotify:playlist:abc", focus.sourceId)

        // Case-insensitive name collision checks for rename and saveQueueAsPlaylist.
        assertEquals(initial, initial.renamePlaylist("Focus", "chill"))
        assertEquals(initial, initial.saveQueueAsPlaylist("focus", listOf(t2)))
    }

    @Test fun backupValidationDistinguishesValidEmptyLegacyAndInvalidInputs() {
        val folder = Files.createTempDirectory("orphic-backup").toFile()
        try {
            val store = ListeningStore(folder.resolve("user.json"))
            val song = Track("v1", "YouTube", "Track One", Artist("Artist"), durationMs = 200_000L, availability = Availability.Stream)
            val populated = Listening(
                favourites = listOf(song),
                playlists = listOf(Playlist("Saved", listOf(song), description = "Notes")),
            )

            // Valid v1 envelope round-trips cleanly.
            val encoded = store.encodeBackup(populated, exportedAtMs = 1_700_000_000L)
            val valid = store.decodeBackup(encoded).getOrThrow()
            assertFalse(valid.legacy)
            assertEquals(1, valid.version)
            assertEquals(populated, valid.library)
            assertFalse(valid.isEmpty)

            // Deliberately exported empty v1 backup succeeds and reports isEmpty = true.
            val emptyExport = store.encodeBackup(Listening())
            val emptyPreview = store.decodeBackup(emptyExport).getOrThrow()
            assertTrue(emptyPreview.isEmpty)
            assertFalse(emptyPreview.legacy)

            // Legitimate legacy raw Listening JSON with recognized keys succeeds.
            val legacy = store.decodeBackup("""{"favourites":[],"playlists":[{"name":"Old","tracks":[]}],"themeMode":"Light"}""").getOrThrow()
            assertTrue(legacy.legacy)
            assertEquals(ThemeMode.Light, legacy.library.themeMode)

            // Invalid, unrelated, truncated, unsupported version, and unsafe files must all fail.
            val rejected = listOf(
                "",
                "   ",
                "{}",
                """{"unrelated":true}""",
                """{"foo":"bar","count":1}""",
                "[]",
                """{"format":"other-app","version":1,"library":{}}""",
                """{"format":"orphic-backup","version":99,"library":{}}""",
                """{"format":"orphic-backup","version":1}""",
                """{"format":"orphic-backup","version":1,"library":{"playlists":[{"name":"","tracks":[]}]}}""",
                """{"format":"orphic-backup","version":1,"library":{"playbackSpeed":9.0}}""",
                """{"format":"orphic-backup","version":1,"library":{"eqBands":[0,0]}}""",
                """{"format":"orphic-backup","version":1,"library":{"favourites":[{"id":"file:///data/user/0/org.aura.player/files/../databases/aura.db","provider":"Device","title":"Bad","artist":{"name":"X"}}]}}""",
                """{"format":"orphic-backup","version":1,"library":""", // truncated
            )
            for (bad in rejected) {
                assertTrue(store.decodeBackup(bad).isFailure, "Expected rejection for: $bad")
            }

            // Oversized input rejected.
            val huge = "x".repeat(ListeningStore.MAX_BACKUP_BYTES + 10)
            assertTrue(store.decodeBackup(huge).isFailure)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun pauseHistoryAlsoStopsRememberedSearchAndListenerDefaultsLocalOnly() {
        val paused = Listening(searchHistory = listOf("existing"), pauseHistory = true)
        assertEquals(listOf("existing"), paused.rememberedSearch("New Query").searchHistory)

        assertFalse(paused.copy(listenBrainzEnabled = true).canScrobble())
        val active = paused.copy(pauseHistory = false)
        assertTrue(active.copy(listenBrainzEnabled = true).canScrobble())
        assertFalse(active.canScrobble())
        assertEquals(listOf("New Query", "existing"), active.rememberedSearch("New Query").searchHistory)

        // Default listener profile stays local with sync disabled, while legacy sync=true still decodes.
        val local = ListenerProfile(name = "Listener")
        assertFalse(local.sync)
        val decoded = kotlinx.serialization.json.Json.decodeFromString(
            ListenerProfile.serializer(),
            """{"name":"Alex","sync":true,"nickname":"@alex"}""",
        )
        assertEquals("Alex", decoded.name)
        assertTrue(decoded.sync)
        assertFalse(decoded.countEnabled)
        assertFailsWith<IllegalStateException> { decoded.countFields("1", 123L) }
        assertEquals("@alex", decoded.nickname)
    }

    @Test fun listenerCountRespectsProfileSharingChoice() {
        val profile = ListenerProfile("Private name", nickname = "@private")
        assertFalse(profile.countEnabled)
        assertTrue(profile.shareProfile)
        val optedIn = profile.copy(countEnabled = true, shareProfile = false)
        val encoded = kotlinx.serialization.json.Json.encodeToString(ListenerProfile.serializer(), optedIn)
        val restored = kotlinx.serialization.json.Json.decodeFromString(ListenerProfile.serializer(), encoded)
        assertEquals(optedIn, restored)
        assertEquals(mapOf<String, Any>("name" to "Listener", "appVersion" to "0.7.0", "lastActive" to 123L),
            restored.countFields("0.7.0", 123L))
        val shared = restored.copy(shareProfile = true).countFields("0.7.0", 123L)
        assertEquals(profile.name, shared["name"])
        assertEquals(profile.nickname, shared["nickname"])
        assertFailsWith<IllegalStateException> { restored.copy(countEnabled = false).countFields("0.7.0", 456L) }
    }

    @Test fun listenerSharingDefaultsPreserveAnonymousUpgradesAndExplicitChoices() {
        val json = kotlinx.serialization.json.Json
        val serializer = ListenerProfile.serializer()
        val legacy = json.decodeFromString(serializer, """{"name":"Alex","countEnabled":true}""")
        assertFalse(legacy.shareProfile)
        assertEquals("Listener", legacy.countFields("1", 42L)["name"])
        for (count in listOf(false, true)) for (share in listOf(false, true)) {
            val profile = ListenerProfile("Alex", countEnabled = count, shareProfile = share)
            assertEquals(profile, json.decodeFromString(serializer, json.encodeToString(serializer, profile)))
        }
    }

    @Test fun v070BackupWithoutNewFieldsStillRestores() {
        val folder = Files.createTempDirectory("orphic-v070-backup").toFile()
        try {
            val store = ListeningStore(folder.resolve("user.json"))
            val song = Track("abc12345678", "YouTube", "Legacy Song", Artist("Artist"), durationMs = 180_000L, availability = Availability.Stream)
            val full = Listening(favourites = listOf(song))
            val raw = store.encodeBackup(full, exportedAtMs = 1_700_000_000L)
            val root = kotlinx.serialization.json.Json.parseToJsonElement(raw) as kotlinx.serialization.json.JsonObject
            val lib = root["library"] as kotlinx.serialization.json.JsonObject
            val dropped = setOf(
                "customAccentHex", "dynamicColors", "hapticsEnabled", "hiddenNavTabs",
                "lyricsTranslationLanguage", "mobileAudioQuality", "cachePermissionConfirmed",
                "sponsorBlockEnabled", "autoplayEnabled", "lastFmEnabled",
                "strictDiscoveryMode", "offlineMode", "wifiOnlyDownloads",
                "downloadStorageLimitMb", "smartOfflineCleanup", "predictiveOfflineMixes",
                "lockScreenLyrics", "animatedArtwork",
                "adventure", "preferredLanguages", "preferredGenres",
            )
            val v070Lib = kotlinx.serialization.json.JsonObject(lib.filterKeys { it !in dropped })
            val v070 = kotlinx.serialization.json.JsonObject(root + ("library" to v070Lib)).toString()
            val restored = store.decodeBackup(v070).getOrThrow()
            assertEquals(listOf(song), restored.library.favourites)
            assertTrue(restored.library.autoplayEnabled)
            assertFalse(restored.library.offlineMode)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun lyricsTranslationLanguageRoundTripsAndOldBackupsStayCompatible() {
        val folder = Files.createTempDirectory("orphic-lyrics-backup").toFile()
        try {
            val store = ListeningStore(folder.resolve("user.json"))
            val song = Track("v1", "YouTube", "Track One", Artist("Artist"), durationMs = 200_000L, availability = Availability.Stream)
            val withTranslation = Listening(
                favourites = listOf(song),
                lyricsTranslationLanguage = "hi",
            )
            val encoded = store.encodeBackup(withTranslation, exportedAtMs = 1_700_000_000L)
            val restored = store.decodeBackup(encoded).getOrThrow()
            assertEquals(withTranslation, restored.library)
            assertNull(Listening().lyricsTranslationLanguage)

            val invalid = store.encodeBackup(
                withTranslation.copy(lyricsTranslationLanguage = "not-a-language"),
                exportedAtMs = 1_700_000_000L,
            )
            assertTrue(store.decodeBackup(invalid).isFailure)

            // An older v1 backup has no lyricsTranslationLanguage field.
            val root = kotlinx.serialization.json.Json.parseToJsonElement(encoded) as kotlinx.serialization.json.JsonObject
            val library = root["library"] as kotlinx.serialization.json.JsonObject
            val oldLibrary = kotlinx.serialization.json.JsonObject(library.filterKeys { it != "lyricsTranslationLanguage" })
            val oldRoot = kotlinx.serialization.json.JsonObject(root.toMutableMap().also { it["library"] = oldLibrary })
            val oldPreview = store.decodeBackup(oldRoot.toString()).getOrThrow()
            assertFalse(oldPreview.legacy)
            assertNull(oldPreview.library.lyricsTranslationLanguage)
            assertEquals(listOf(song), oldPreview.library.favourites)
        } finally {
            folder.deleteRecursively()
        }
    }
}
