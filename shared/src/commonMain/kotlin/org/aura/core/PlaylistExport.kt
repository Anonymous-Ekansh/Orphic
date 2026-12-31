package org.aura.core

/** Share permanent public links only. Local paths, document grants and signed stream URLs stay private. */
fun Playlist.toM3u(): String = buildString {
    fun clean(value: String) = value.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }.joinToString("")
    val publicId = Regex("[a-zA-Z0-9_-]{1,128}")
    appendLine("#EXTM3U")
    appendLine("#PLAYLIST:" + clean(name))
    for (track in tracks) {
        val label = clean(track.artist.name) + " - " + clean(track.title)
        val link = when {
            !publicId.matches(track.id) -> null
            track.provider == "YouTube" -> "https://music.youtube.com/watch?v=" + track.id
            track.provider == "Spotify" -> "https://open.spotify.com/track/" + track.id
            else -> null
        }
        if (link == null) appendLine("# Unlinked: $label")
        else {
            val seconds = if (track.durationMs > 0) track.durationMs / 1000 else -1L
            appendLine("#EXTINF:$seconds,$label")
            appendLine(link)
        }
    }
}
