package org.aura.core

import kotlinx.serialization.Serializable

/** Supported external services for playlist import. */
enum class RemotePlaylistSource(val label: String) {
    YouTubeMusic("YouTube Music"),
    Spotify("Spotify"),
}

/** Lightweight preview of a remote playlist available to import locally. */
data class RemotePlaylistSummary(
    val id: String,
    val source: RemotePlaylistSource,
    val title: String,
    val subtitle: String = "",
    val artwork: String? = null,
    val trackCount: Int? = null,
)

/** Strictly validated playlist or album reference extracted from a pasted URL or URI. */
data class ParsedPlaylistLink(
    val source: RemotePlaylistSource,
    val kind: CollectionKind,
    val id: String,
    val canonicalUrl: String,
)

/** How to handle an import when a local playlist with the same title already exists. */
enum class PlaylistMergeMode(val label: String) {
    Merge("Merge missing tracks"),
    Replace("Replace playlist"),
    Copy("Save as copy"),
}

/** Pure-Kotlin URL/URI parser with strict host and identifier allowlists. */
object PlaylistLinkParser {
    private val SPOTIFY_ID = Regex("^[A-Za-z0-9]{15,32}$")
    private val YOUTUBE_LIST_ID = Regex("^[A-Za-z0-9_-]{2,80}$")
    private val SPOTIFY_HOSTS = setOf("open.spotify.com", "play.spotify.com")
    private val YOUTUBE_HOSTS = setOf("music.youtube.com", "www.youtube.com", "youtube.com", "m.youtube.com")

    fun parse(raw: String): ParsedPlaylistLink? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 512) return null

        // spotify:playlist:<id> or spotify:album:<id>
        if (text.startsWith("spotify:", ignoreCase = true)) {
            val parts = text.split(':')
            if (parts.size != 3) return null
            val kind = when (parts[1].lowercase()) {
                "playlist" -> CollectionKind.Playlist
                "album" -> CollectionKind.Album
                else -> return null
            }
            val id = parts[2].substringBefore('?')
            if (!SPOTIFY_ID.matches(id)) return null
            return ParsedPlaylistLink(
                source = RemotePlaylistSource.Spotify,
                kind = kind,
                id = id,
                canonicalUrl = "spotify:${parts[1].lowercase()}:$id",
            )
        }

        val schemeSep = text.indexOf("://")
        if (schemeSep <= 0) return null
        val scheme = text.substring(0, schemeSep).lowercase()
        if (scheme != "https") return null
        val withoutScheme = text.substring(schemeSep + 3)
        val pathStart = withoutScheme.indexOf('/').let { if (it < 0) withoutScheme.length else it }
        val host = withoutScheme.substring(0, pathStart).substringBefore('?').substringBefore('#').lowercase()
        val pathAndQuery = withoutScheme.substring(pathStart)
        val path = pathAndQuery.substringBefore('?').substringBefore('#')
        val query = pathAndQuery.substringAfter('?', "").substringBefore('#')

        if (host in SPOTIFY_HOSTS) {
            val segments = path.split('/').filter { it.isNotEmpty() }.toMutableList()
            if (segments.firstOrNull()?.startsWith("intl-") == true) segments.removeAt(0)
            if (segments.size < 2) return null
            val kind = when (segments[0].lowercase()) {
                "playlist" -> CollectionKind.Playlist
                "album" -> CollectionKind.Album
                else -> return null
            }
            val id = segments[1]
            if (!SPOTIFY_ID.matches(id)) return null
            return ParsedPlaylistLink(
                source = RemotePlaylistSource.Spotify,
                kind = kind,
                id = id,
                canonicalUrl = "spotify:${segments[0].lowercase()}:$id",
            )
        }

        if (host in YOUTUBE_HOSTS) {
            val listId = query.split('&')
                .firstOrNull { it.startsWith("list=") }
                ?.substringAfter("list=")
                ?.trim()
                ?: return null
            if (!YOUTUBE_LIST_ID.matches(listId)) return null
            return ParsedPlaylistLink(
                source = RemotePlaylistSource.YouTubeMusic,
                kind = CollectionKind.Playlist,
                id = listId,
                canonicalUrl = "https://music.youtube.com/playlist?list=$listId",
            )
        }

        return null
    }
}

/** Pure-Kotlin non-destructive merge helpers for imported playlists. */
object PlaylistImportMerger {
    const val MAX_IMPORT_TRACKS = 500

    fun cleanTitle(raw: String, fallback: String = "Imported playlist"): String =
        raw.trim().replace(Regex("\\s+"), " ").take(60).ifEmpty { fallback }

    fun uniqueCopyName(base: String, existing: Collection<Playlist>): String {
        val names = existing.map { it.name.lowercase() }.toSet()
        val stem = cleanTitle(base)
        if (stem.lowercase() !in names) return stem
        var index = 2
        while (index < 100) {
            val suffix = " ($index)"
            val candidate = stem.take(60 - suffix.length) + suffix
            if (candidate.lowercase() !in names) return candidate
            index++
        }
        return stem.take(54) + " (new)"
    }

    fun apply(
        current: Listening,
        title: String,
        incoming: List<Track>,
        mode: PlaylistMergeMode = PlaylistMergeMode.Merge,
    ): Pair<Listening, Playlist> {
        val deduped = incoming
            .distinctBy { "${it.provider}:${it.id}" }
            .take(MAX_IMPORT_TRACKS)
        val cleanName = cleanTitle(title)
        val existing = current.playlists.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }

        if (existing == null || mode == PlaylistMergeMode.Copy) {
            val finalName = if (existing == null) cleanName else uniqueCopyName(cleanName, current.playlists)
            val created = Playlist(finalName, deduped)
            return current.copy(playlists = current.playlists + created) to created
        }

        val updated = when (mode) {
            PlaylistMergeMode.Replace -> existing.copy(tracks = deduped)
            PlaylistMergeMode.Merge -> {
                val seen = existing.tracks.map { "${it.provider}:${it.id}" }.toHashSet()
                val added = deduped.filter { seen.add("${it.provider}:${it.id}") }
                existing.copy(tracks = (existing.tracks + added).take(MAX_IMPORT_TRACKS))
            }
            PlaylistMergeMode.Copy -> error("Handled above")
        }
        return current.copy(
            playlists = current.playlists.map { if (it.name == existing.name) updated else it },
        ) to updated
    }
}

/** Non-secret Spotify account summary safe for Compose UI. */
@Serializable
data class SpotifyAccountProfile(
    val displayName: String,
    val userId: String,
    val connectedAtMs: Long = 0L,
)

/** Secret Spotify web-player session encrypted separately in `spotify_session.bin`. */
@Serializable
data class SpotifySession(
    val spDcCookie: String,
    val accessToken: String,
    val expiresAtMs: Long,
    val profile: SpotifyAccountProfile,
)

/** Pure-Kotlin cookie and navigation helpers for Spotify direct WebView sign-in. */
object SpotifyCookieTools {
    /** Extracts a non-blank `sp_dc` session cookie value from one or more `Cookie` headers. */
    fun extractSpDc(headers: Iterable<String>): String? {
        val merged = CookieTools.merge(headers)
        return merged["sp_dc"]?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    /** Formats a minimal cookie header carrying only `sp_dc`. */
    fun formatSpDcHeader(spDcValue: String): String = "sp_dc=${spDcValue.trim()}"

    /** True when the raw cookie string contains a valid `sp_dc` token. */
    fun hasSpDc(cookieHeader: String?): Boolean =
        !cookieHeader.isNullOrBlank() && extractSpDc(listOf(cookieHeader)) != null

    /** Restricts WebView sign-in navigation to HTTPS Spotify and supported SSO providers. */
    fun isAllowedSignInHost(host: String?): Boolean {
        val normalized = host?.trim()?.lowercase()?.removeSuffix(".") ?: return false
        return normalized == "spotify.com" ||
            normalized.endsWith(".spotify.com") ||
            normalized == "accounts.google.com" ||
            normalized.endsWith(".google.com") ||
            normalized == "appleid.apple.com"
    }
}

/** Public Spotify connection state exposed to Compose UI. Never exposes cookies or tokens. */
sealed interface SpotifyAuthState {
    data object Disconnected : SpotifyAuthState
    data object Connecting : SpotifyAuthState
    data class Connected(val profile: SpotifyAccountProfile) : SpotifyAuthState
    data class Failed(val reason: String) : SpotifyAuthState
}
