package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.net.URLEncoder

private const val YTM_ORIGIN = "https://music.youtube.com"
private const val MAX_PLAYLIST_PAGES = 5
private const val MAX_TRACK_PAGES = PlaylistImportMerger.MAX_PAGES

/** Pure-JSON parser for authenticated YouTube Music library and playlist browse responses. */
internal object YouTubeLibraryParser {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    private fun str(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun textOf(element: JsonElement?): String? = when (element) {
        is JsonObject -> str(element, "simpleText") ?: (element["runs"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let { r -> str(r, "text") } }
            ?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
        is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        else -> null
    }

    private fun bestThumbnail(element: JsonElement?): String? {
        val obj = element as? JsonObject ?: return null
        val list = obj["thumbnails"] as? JsonArray
            ?: ((obj["musicThumbnailRenderer"] as? JsonObject)?.get("thumbnail") as? JsonObject)?.get("thumbnails") as? JsonArray
            ?: return null
        return list.mapNotNull { it as? JsonObject }
            .mapNotNull { t -> str(t, "url")?.takeIf { it.startsWith("https://") }?.let { it to ((t["width"] as? JsonPrimitive)?.intOrNull ?: 0) } }
            .maxByOrNull { it.second }?.first
    }

    private fun findContinuation(element: JsonElement): String? = when (element) {
        is JsonObject -> {
            (element["nextContinuationData"] as? JsonObject)?.let { str(it, "continuation") }
                ?: (element["continuationCommand"] as? JsonObject)?.let { str(it, "token") }
                ?: element.values.firstNotNullOfOrNull(::findContinuation)
        }
        is JsonArray -> element.firstNotNullOfOrNull(::findContinuation)
        else -> null
    }

    private fun normalizePlaylistId(rawBrowseId: String): String? {
        val id = rawBrowseId.trim().removePrefix("VL")
        if (id.isEmpty() || id == "SE") return null
        return id.takeIf { Regex("^[A-Za-z0-9_-]{2,80}$").matches(it) }
    }

    private fun playlistFromTwoRow(obj: JsonObject): RemotePlaylistSummary? {
        val nav = obj["navigationEndpoint"] as? JsonObject ?: return null
        val browseId = (nav["browseEndpoint"] as? JsonObject)?.let { str(it, "browseId") } ?: return null
        if (!browseId.startsWith("VL")) return null
        val id = normalizePlaylistId(browseId) ?: return null
        val title = textOf(obj["title"]) ?: return null
        val subtitle = textOf(obj["subtitle"]).orEmpty()
        val art = bestThumbnail(obj["thumbnailRenderer"])
        val count = Regex("(\\d+)\\s+(?:song|track|video)", RegexOption.IGNORE_CASE)
            .find(subtitle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return RemotePlaylistSummary(
            id = id,
            source = RemotePlaylistSource.YouTubeMusic,
            title = title,
            subtitle = subtitle,
            artwork = art,
            trackCount = count,
        )
    }

    fun parsePlaylistsPage(root: JsonObject): Pair<List<RemotePlaylistSummary>, String?> {
        val found = LinkedHashMap<String, RemotePlaylistSummary>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    (element["musicTwoRowItemRenderer"] as? JsonObject)
                        ?.let(::playlistFromTwoRow)
                        ?.let { found.putIfAbsent(it.id, it) }
                    element.values.forEach(::visit)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        val continuation = (root["contents"] ?: root["continuationContents"])?.let(::findContinuation)
        return found.values.toList() to continuation
    }

    private fun firstVideoId(element: JsonElement): String? = when (element) {
        is JsonObject -> {
            (element["videoId"] as? JsonPrimitive)?.contentOrNull?.takeIf(VIDEO_ID::matches)
                ?: element.values.firstNotNullOfOrNull(::firstVideoId)
        }
        is JsonArray -> element.firstNotNullOfOrNull(::firstVideoId)
        else -> null
    }

    private fun flexRuns(renderer: JsonObject, index: Int): List<String> {
        val cols = renderer["flexColumns"] as? JsonArray ?: return emptyList()
        val col = cols.getOrNull(index) as? JsonObject ?: return emptyList()
        val flex = col["musicResponsiveListItemFlexColumnRenderer"] as? JsonObject ?: return emptyList()
        val runs = (flex["text"] as? JsonObject)?.get("runs") as? JsonArray ?: return emptyList()
        return runs.mapNotNull { (it as? JsonObject)?.let { r -> str(r, "text") } }
    }

    private fun trackFromListItem(renderer: JsonObject): Track? {
        val videoId = firstVideoId(renderer) ?: return null
        val title = flexRuns(renderer, 0).joinToString("").trim().ifBlank { return null }
        val meta = flexRuns(renderer, 1).joinToString("").trim()
        val artist = meta.substringBefore("•").trim().ifBlank { "YouTube" }
        val durationText = (renderer["fixedColumns"] as? JsonArray)
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.get("musicResponsiveListItemFixedColumnRenderer")
            ?.let { it as? JsonObject }
            ?.let { textOf(it["text"]) }
            ?: Regex("\\d{1,2}:\\d{2}(?::\\d{2})?").findAll(meta).lastOrNull()?.value
        val art = bestThumbnail(renderer["thumbnail"]) ?: youtubeThumbnail(videoId)
        return Track(
            id = videoId,
            provider = YouTubeProvider.NAME,
            title = title,
            artist = Artist(artist),
            durationMs = InnerTubeJson.durationMs(durationText),
            artwork = art,
            availability = Availability.Stream,
            credit = Credit("https://music.youtube.com/watch?v=$videoId"),
        )
    }

    fun parseTracksPage(root: JsonObject): Pair<List<Track>, String?> {
        val found = mutableListOf<Track>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    (element["musicResponsiveListItemRenderer"] as? JsonObject)
                        ?.let(::trackFromListItem)?.let(found::add)
                    element.values.forEach(::visit)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        val continuation = (root["contents"] ?: root["continuationContents"])?.let(::findContinuation)
        return found.toList() to continuation
    }
}

/**
 * Fetches a signed-in listener's YouTube Music playlists and tracks using encrypted session credentials.
 * Never logs cookies, Authorization headers, or raw JSON payloads.
 */
class YouTubeLibraryClient(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
) {
    suspend fun listPlaylists(session: AuthSession): List<RemotePlaylistSummary> {
        val all = LinkedHashMap<String, RemotePlaylistSummary>()
        // Liked Music is always available on signed-in accounts even if omitted from the shelf.
        all["LM"] = RemotePlaylistSummary(
            id = "LM",
            source = RemotePlaylistSource.YouTubeMusic,
            title = "Liked Music",
            subtitle = "YouTube Music",
        )
        var continuation: String? = null
        for (pageIndex in 0 until MAX_PLAYLIST_PAGES) {
            val root = browse(session, browseId = if (pageIndex == 0) "FEmusic_liked_playlists" else null, continuation = continuation)
            val (items, next) = YouTubeLibraryParser.parsePlaylistsPage(root)
            items.forEach { all.putIfAbsent(it.id, it) }
            if (next == null || next == continuation) break
            continuation = next
        }
        diagnostics?.invoke("stage=ytm_playlists count=${all.size}")
        return all.values.toList()
    }

    suspend fun fetchPlaylistTracks(session: AuthSession, playlistId: String): List<Track> {
        val cleanId = playlistId.trim().removePrefix("VL")
        require(Regex("^[A-Za-z0-9_-]{2,80}$").matches(cleanId)) { "Invalid playlist ID" }
        val browseId = "VL$cleanId"
        val collected = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        var continuation: String? = null
        for (pageIndex in 0 until MAX_TRACK_PAGES) {
            val root = browse(session, browseId = if (pageIndex == 0) browseId else null, continuation = continuation)
            val (tracks, next) = YouTubeLibraryParser.parseTracksPage(root)
            collected.addAll(tracks)
            if (collected.size > PlaylistImportMerger.MAX_IMPORT_TRACKS || tracks.isEmpty() && pageIndex > 0) PlaylistImportMerger.incomplete()
            if (next == null) break
            if (!seen.add(next) || pageIndex == MAX_TRACK_PAGES - 1) PlaylistImportMerger.incomplete()
            continuation = next
        }
        diagnostics?.invoke("stage=ytm_playlist_tracks count=${collected.size}")
        return collected.toList()
    }

    private suspend fun browse(
        session: AuthSession,
        browseId: String?,
        continuation: String?,
    ): JsonObject {
        val authHeader = AuthSigning.authorizationHeader(
            cookieHeader = session.cookie,
            origin = YTM_ORIGIN,
            epochSeconds = now() / 1000L,
        ) ?: throw ProviderFailureException(StreamFailure.SignIn, "YouTube Music sign-in expired. Please sign in again.")

        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", YtClients.WEB_REMIX.name)
                    put("clientVersion", YtClients.WEB_REMIX.version)
                    put("hl", "en")
                    put("gl", "US")
                    session.visitorData?.let { put("visitorData", it) }
                }
            }
            if (browseId != null) put("browseId", browseId)
        }
        val query = continuation?.let {
            "&continuation=${URLEncoder.encode(it, "UTF-8")}&ctoken=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()

        val response = try {
            http.post("$YTM_ORIGIN/youtubei/v1/browse?prettyPrint=false$query") {
                contentType(ContentType.Application.Json)
                header("Authorization", authHeader)
                header("Cookie", session.cookie)
                header("X-Goog-AuthUser", "0")
                header("X-Goog-Api-Format-Version", "1")
                header("X-YouTube-Client-Name", YtClients.WEB_REMIX.clientId)
                header("X-YouTube-Client-Version", YtClients.WEB_REMIX.version)
                session.visitorData?.let { header("X-Goog-Visitor-Id", it) }
                header("Origin", YTM_ORIGIN)
                header("X-Origin", YTM_ORIGIN)
                header("Referer", "$YTM_ORIGIN/")
                header(HttpHeaders.UserAgent, YtClients.WEB_REMIX.userAgent)
                setBody(body.toString())
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 15_000
                    socketTimeoutMillis = 15_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }

        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=ytm_browse http=$status")
            throw ProviderFailureException(
                failure = if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status),
                httpStatus = status,
            )
        }
        return runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Unexpected YouTube Music response.")
    }
}
