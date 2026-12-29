package org.aura.core

import kotlin.test.*

class IntegrityReviewTest {
    private val song = Track("1", "YouTube", "One", Artist("Group"), availability = Availability.Stream)
    private val other = song.copy(id = "2", title = "Two")
    private val queue = listOf(song, other, song)

    @Test fun queueAndSingleRemovalKeepOccurrenceOrder() {
        val saved = Listening().saveQueueAsPlaylist("Mix", queue)
        assertEquals(queue, saved.playlists.single().tracks)
        assertEquals(listOf(other, song), saved.remove(song, "Mix").playlists.single().tracks)
    }

    @Test fun importCopiesAndReplacementsPreserveEveryOccurrence() {
        val rows = List(5000) { song.copy(id = "$it") } + queue
        val current = Listening(playlists = listOf(Playlist("Mix", queue)))
        for (mode in listOf(PlaylistMergeMode.Copy, PlaylistMergeMode.Replace)) {
            val result = PlaylistImportMerger.apply(current, "Mix", rows, mode).second
            assertEquals(rows.size, result.tracks.size)
            assertEquals(rows, result.tracks)
        }
    }

    @Test fun importCollisionCannotRetargetSyncOrReuseCopyName() {
        val original = Playlist("Mix", queue, source = "YouTubeLink", sourceId = "original")
        val library = Listening(playlists = listOf(original))
        val result = PlaylistImportMerger.apply(library, "Mix", queue, PlaylistMergeMode.Merge, "SpotifyLink", "other")
        assertEquals(original, result.second)
        val names = (2..105).map { original.copy(name = "Mix ($it)") } + original + original.copy(name = "Mix (new)")
        assertFalse(names.any { it.name == PlaylistImportMerger.uniqueCopyName("Mix", names) })
    }

    @Test fun selectedOccurrenceSurvivesSortAndReorder() {
        val pl = Playlist("Mix", queue, "notes", "YouTubeMusic", "PL1")
        val current = Listening(playlists = listOf(pl))
        val moved = current.moveTrackInPlaylist("Mix", 2, 1)
        assertEquals(pl.copy(tracks = listOf(song, song, other)), moved.playlists.single())
        assertEquals(moved, moved.removeAt(pl, 2))
        assertEquals(listOf(song, other), current.removeAt(pl, 2).playlists.single().tracks)
    }

    @Test fun repeatedSyncAddsOnlyMissingOccurrences() {
        val original = Listening(playlists = listOf(Playlist("Mix", listOf(song))))
        val merged = PlaylistImportMerger.apply(original, "Mix", queue).first
        assertEquals(queue, merged.playlists.single().tracks)
        assertEquals(merged, PlaylistImportMerger.apply(merged, "Mix", queue).first)
    }

    @Test fun refuseIncompleteEnvelopesAndUnrelatedLegacyCollisions() {
        val store = ListeningStore(java.io.File("unused"))
        for (bad in listOf(
            """{"themeMode":"Light","notOrphic":true}""",
            """{"playlists":[]}""",
            """{"format":"orphic-backup","version":1,"library":{"unrelated":true}}""",
            """{"format":"orphic-backup","version":1,"exportedAtMs":123,"library":{}}""",
            """{"version":99,"favourites":[]}""",
            """{"playlists":[{"name":"Mix","tracks":[]},{"name":"Mix","tracks":[]}]}""",
        )) assertTrue(store.decodeBackup(bad).isFailure, bad)
    }

    @Test fun interruptedOrStaleWriterCannotReplaceLatestLibrary() {
        val dir = kotlin.io.path.createTempDirectory("restore-test").toFile()
        try {
            val file = dir.resolve("listening.json")
            val original = Listening(playlists = listOf(Playlist("Mix", queue)))
            val store = ListeningStore(file)
            store.write(original)
            file.resolveSibling("listening.json.tmp").writeText("{")
            assertEquals(original, ListeningStore(file).read())
            val latest = original.toggle(song)
            assertTrue(store.compareAndWrite(original, latest))
            assertFalse(ListeningStore(file).compareAndWrite(original, Listening()))
            assertEquals(latest, store.read())
            assertEquals(latest, store.decodeBackup(store.encode(latest)).getOrThrow().library)
            val invalid = store.encodeBackup(latest).replace("\"themeMode\":\"Dark\",", "")
            assertTrue(store.decodeBackup(invalid).isFailure)
            assertEquals(latest, store.read())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun equalScoringDistinctIdsAreAmbiguous() {
        val target = song.copy(provider = "Spotify", durationMs = 180000)
        val first = target.copy(provider = "YouTube")
        assertNull(selectBestVideoId(target, listOf(first, first.copy(id = "different"))))
    }
}
