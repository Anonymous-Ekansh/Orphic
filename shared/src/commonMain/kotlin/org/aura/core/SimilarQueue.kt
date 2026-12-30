package org.aura.core

/**
 * Builds a playback queue around a picked track from related tracks and fallback results.
 * Other versions of the picked song (remix, slowed, live, cover, same upload) are left out
 * so the queue plays similar songs instead of variants of the same song.
 */
object SimilarQueueBuilder {
    private val BRACKETS = Regex("""\([^)]*\)|\[[^\]]*\]|\{[^}]*\}""")
    private val NON_TEXT = Regex("""[^\p{L}\p{N}]+""")
    private val NOISE = setOf(
        "official", "video", "audio", "lyric", "lyrics", "lyrical", "full", "song", "music",
        "hd", "4k", "remastered", "remaster", "version", "from", "movie", "film", "soundtrack",
        "feat", "ft", "featuring", "with", "remix", "remixed", "slowed", "reverb", "lofi",
        "lo", "fi", "live", "cover", "karaoke", "instrumental", "sped", "up", "nightcore",
        "8d", "mashup", "edit", "extended", "mix", "by", "original", "video", "visualizer",
    )

    /** Normalized base title with release noise and credited artist tokens removed. */
    fun songKey(title: String, artist: String = ""): String {
        val artistTokens = tokens(artist)
        return tokens(BRACKETS.replace(title, " "))
            .filter { token ->
                token !in NOISE && token !in artistTokens && !(token.length == 4 && token.all(Char::isDigit))
            }
            .joinToString(" ")
    }

    /** True when [candidate] is another version of [seed]'s song. */
    fun isSameSongVariant(seed: Track, candidate: Track): Boolean {
        if (seed.sameAs(candidate)) return true
        val seedKey = songKey(seed.title, seed.artist.name)
        val candidateKey = songKey(candidate.title, candidate.artist.name)
        if (seedKey.isEmpty() || candidateKey.isEmpty()) return false
        if (seedKey != candidateKey) return false
        // Removing artist words can turn unrelated titles into the same generic string.
        val sameArtist = RecommendationEngine.primaryArtistKey(seed.artist.name) ==
            RecommendationEngine.primaryArtistKey(candidate.artist.name)
        return sameArtist || songKey(seed.title) == songKey(candidate.title)
    }

    /** Queue start: the picked track, then related tracks, then fallback results. */
    fun build(
        seed: Track,
        related: List<Track>,
        fallback: List<Track> = emptyList(),
        limit: Int = 30,
    ): List<Track> {
        val queue = ArrayList<Track>(limit)
        val seen = HashSet<String>()
        fun add(track: Track, isSeed: Boolean = false) {
            if (queue.size >= limit) return
            if (!isSeed && !track.hasPlaybackSource()) return
            if (!isSeed && isSameSongVariant(seed, track)) return
            if (!seen.add("${track.provider}:${track.id}")) return
            queue += track
        }
        add(seed, isSeed = true)
        related.forEach { add(it) }
        fallback.forEach { add(it) }
        return queue
    }

    /** Extra related tracks to insert after the seed in [existing], without duplicates or same-song variants. */
    fun append(
        seed: Track,
        existing: List<Track>,
        candidates: List<Track>,
        limit: Int = 12,
    ): List<Track> {
        val seen = existing.mapTo(HashSet()) { "${it.provider}:${it.id}" }
        val additions = ArrayList<Track>(limit)
        for (track in candidates) {
            if (additions.size >= limit) break
            if (!track.hasPlaybackSource()) continue
            if (isSameSongVariant(seed, track)) continue
            if (!seen.add("${track.provider}:${track.id}")) continue
            additions += track
        }
        return additions
    }

    private fun tokens(value: String): List<String> =
        NON_TEXT.replace(value.lowercase(), " ")
            .trim()
            .split(' ')
            .filter(String::isNotEmpty)
}
