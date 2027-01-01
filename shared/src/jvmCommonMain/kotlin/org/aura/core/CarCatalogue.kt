package org.aura.core

import java.security.MessageDigest

/** A local snapshot. Browsing or searching never resolves a stream or contacts a provider. */
class CarCatalogue(saved: Listening, files: List<Track>, providers: List<MusicProvider>) {
    data class Entry(val id: String, val title: String, val track: Track? = null)
    private val sources = providers.associateBy { it.name }
    private val devices = files.associateBy { it.id }
    private val sections = linkedMapOf<String, List<Track>>()
    private val folders = mutableMapOf<String, Entry>()
    private val playlists = mutableListOf<Entry>()
    private val top = mutableListOf<Entry>()
    val root = Entry("root", "Orphic")

    init {
        folders[root.id] = root
        fun add(id: String, name: String, tracks: List<Track>, nested: Boolean = false) {
            val folder = Entry(id, name)
            folders[id] = folder
            if (nested) playlists += folder else top += folder
            sections[id] = tracks.mapNotNull { track ->
                if (!track.isPlayableWith(sources)) return@mapNotNull null
                when (track.provider) {
                    "Device" -> devices[track.id]
                    SpotifyProvider.NAME -> track.takeIf { it.id.isNotBlank() }
                    YouTubeProvider.NAME -> track.takeIf { it.availability == Availability.Stream && VIDEO_ID.matches(it.id) }
                    else -> null
                }
            }
        }
        add("favourites", "Favourites", saved.favourites)
        add("playlists", "Playlists", emptyList())
        saved.playlists.forEachIndexed { index, playlist ->
            add("list-$index-" + hash(playlist.name), playlist.name, playlist.tracks, true)
        }
        add("local", "On device", files)
        if (!saved.pauseHistory) add("recent", "Recently played", saved.recent)
    }

    private fun hash(key: String): String = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(key.encodeToByteArray()).copyOf(16))

    private fun song(parent: String, index: Int, track: Track) =
        Entry("$parent/$index/" + hash(downloadKey(track)), track.title, track)

    fun children(parent: String, page: Int, size: Int): List<Entry>? {
        val entries = when (parent) {
            root.id -> top
            "playlists" -> playlists
            else -> null
        }
        if (entries != null) return entries.slicePage(page, size)
        val songs = sections[parent] ?: return null
        val offset = offset(page, size, songs.size)
        return songs.slicePage(page, size).mapIndexed { i, track -> song(parent, offset + i, track) }
    }

    fun item(id: String): Entry? = folders[id] ?: selection(id)?.let { (tracks, index) ->
        Entry(id, tracks[index].title, tracks[index])
    }

    /** An old display row may no longer designate the same song after an edit. */
    private fun selection(id: String): PlayQueue? {
        val parts = id.split('/', limit = 3)
        if (parts.size != 3) return null
        val tracks = sections[parts[0]] ?: return null
        val index = parts[1].toIntOrNull() ?: return null
        val track = tracks.getOrNull(index) ?: return null
        if (id != song(parts[0], index, track).id) return null
        return PlayQueue(tracks, index)
    }

    private val punctuation = Regex("""[^\p{L}\p{N}\p{M}]+""")
    private fun normalized(text: String) = punctuation.replace(text.lowercase(), " ").trim()

    fun search(query: String, page: Int = 0, size: Int = Int.MAX_VALUE): List<Entry> {
        val phrase = normalized(query)
        if (phrase.isEmpty()) return emptyList()
        val terms = phrase.split(' ')
        val seen = HashSet<String>()
        val hits = mutableListOf<Pair<Int, Entry>>()
        for ((parent, tracks) in sections) tracks.forEachIndexed { index, track ->
            if (seen.add(downloadKey(track))) {
                val title = normalized(track.title)
                val artist = normalized(track.artist.name)
                val score = when {
                    phrase == "$title by $artist" || phrase == "$title $artist" || phrase == "$artist $title" -> 4
                    phrase == title -> 3
                    phrase == artist || phrase == normalized(track.album?.title.orEmpty()) -> 2
                    else -> {
                        val text = "$title $artist " + normalized(track.album?.title.orEmpty())
                        if (!terms.all { text.contains(it) }) return@forEachIndexed
                        1
                    }
                }
                hits += score to song(parent, index, track)
            }
        }
        return hits.sortedByDescending { it.first }.slicePage(page, size).map { it.second }
    }

    fun queue(id: String, query: String?): PlayQueue? {
        if (query == null) return selection(id)
        if (query.isBlank()) return sections.values.firstOrNull { it.isNotEmpty() }?.let { PlayQueue(it, 0) }
        val playlist = playlists.singleOrNull { it.title.equals(query.trim(), true) }
        if (playlist != null) return sections[playlist.id]?.takeIf { it.isNotEmpty() }?.let { PlayQueue(it, 0) }
        val matches = search(query).mapNotNull { it.track }
        return matches.takeIf { it.isNotEmpty() }?.let { PlayQueue(it, 0) }
    }

    private fun offset(page: Int, size: Int, length: Int) =
        (page.toLong() * size).coerceIn(0L, length.toLong()).toInt()

    private fun <T> List<T>.slicePage(page: Int, count: Int): List<T> {
        if (page < 0 || count <= 0) return emptyList()
        val start = offset(page, count, size)
        return subList(start, start + minOf(count, size - start))
    }
}
