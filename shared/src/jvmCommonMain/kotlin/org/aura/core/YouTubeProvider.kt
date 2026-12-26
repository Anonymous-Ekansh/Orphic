package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page as PipePage
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.services.youtube.YoutubeService
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap

const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")
private const val DISCOVERY_TTL_MS = 600_000L
private const val SESSION_TTL_MS = 180_000L

internal fun videoIdFromUrl(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val value = runCatching { Url(url) }.getOrNull() ?: return null
    val host = value.host.lowercase()
    val id = when {
        host == "youtu.be" -> value.encodedPath.removePrefix("/")
        host == "youtube.com" || host.endsWith(".youtube.com") ->
            if (value.encodedPath == "/watch") value.parameters["v"]
            else value.encodedPath.substringAfter("/shorts/", "").substringAfter("/embed/", "").takeIf {
                value.encodedPath.contains("/shorts/") || value.encodedPath.contains("/embed/")
            }
        else -> null
    } ?: return null
    return id.takeIf(VIDEO_ID::matches)
}

internal fun youtubeThumbnail(id: String) = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

private class KtorDownloader(private val http: HttpClient) : Downloader() {
    override fun execute(request: Request): Response = runBlocking {
        try {
            val response = http.request(request.url()) {
                method = HttpMethod.parse(request.httpMethod())
                request.headers().forEach { (name, values) ->
                    when {
                        name.equals("Host", true) -> Unit
                        name.equals("Content-Length", true) -> Unit
                        name.equals("Accept-Encoding", true) -> Unit
                        name.equals("Content-Type", true) -> Unit
                        else -> values.forEach { headers.append(name, it) }
                    }
                }
                request.headers()["Content-Type"]?.let { values ->
                    header(HttpHeaders.ContentType, values.joinToString(", "))
                }
                if (headers[HttpHeaders.UserAgent] == null) header(HttpHeaders.UserAgent, BROWSER_USER_AGENT)
                request.dataToSend()?.takeIf { it.isNotEmpty() }?.let { setBody(it) }
                timeout {
                    connectTimeoutMillis = 10_000
                    requestTimeoutMillis = 20_000
                }
            }
            val body = response.bodyAsText()
            val headers = response.headers.entries().associate { it.key to it.value }
            Response(response.status.value, response.status.description, headers, body, response.request.url.toString())
        } catch (cancel: CancellationException) {
            throw IOException("Request cancelled", cancel)
        } catch (timeout: InterruptedIOException) {
            throw timeout
        } catch (failure: IOException) {
            throw failure
        } catch (failure: Exception) {
            throw IOException("Request failed", failure)
        }
    }
}

private data class Parsed(val tracks: List<Track>, val collections: List<MusicCollection>, val next: PipePage?)

private class SearchSession(
    val extractor: SearchExtractor,
    val initial: Page,
    val at: Long,
) {
    val pages = mutableListOf<PipePage?>(null)
}

private class PlaylistSession(
    val extractor: PlaylistExtractor,
    val initial: Page,
    val at: Long,
) {
    val pages = mutableListOf<PipePage?>(null)
}

private data class TrackData(
    val urls: List<String>,
    var index: Int = 0,
    val expiresAt: Long,
    val related: List<Track>,
    val fetchedAt: Long,
)

/**
 * Mainstream search and on-demand audio resolution through YouTube Music, using
 * NewPipeExtractor (GPL-3.0) for search, playlists and stream extraction.
 * Stream links are resolved only for the exact selected video ID and stay in memory.
 */
class YouTubeProvider(
    client: HttpClient,
    private val now: () -> Long,
) : MusicProvider, RecommendationProvider {
    override val name = "YouTube"
    override val capabilities = setOf(Capability.Discover, Capability.Search, Capability.Collections, Capability.Playback)

    private val service: YoutubeService
    private val searchLock = Mutex()
    private val streamLock = Mutex()
    private val sessions = LinkedHashMap<String, SearchSession>()
    private val playlists = LinkedHashMap<String, PlaylistSession>()
    private var discovery: Pair<Long, List<Track>>? = null
    private val data = ConcurrentHashMap<String, TrackData>()
    private val failures = ConcurrentHashMap<String, StreamFailure>()

    init {
        NewPipe.init(KtorDownloader(client), Localization("en", "IN"))
        service = NewPipe.getService(0) as YoutubeService
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    override suspend fun browse(query: String, offset: Int, filter: SearchFilter): Page = searchLock.withLock {
        searchLocked(query.trim(), offset, filter)
    }

    override suspend fun collection(item: MusicCollection, offset: Int): Page = searchLock.withLock {
        collectionLocked(item, offset)
    }

    private suspend fun searchLocked(query: String, offset: Int, filter: SearchFilter): Page {
        if (query.isBlank() && filter != SearchFilter.Songs) return Page()
        if (query.isBlank()) return discoveryLocked()
        val key = filter.name + "\u0000" + query
        if (offset == 0) {
            sessions[key]?.takeIf { now() - it.at < SESSION_TTL_MS }?.let { return it.initial }
            val handler = io { service.searchQHFactory.fromQuery(query, listOf(filter.parameter()), "") }
            val (parsed, extractor) = fetchInitial(handler, filter)
            val next = if (parsed.next != null) 1 else null
            val page = Page(tracks = parsed.tracks, collections = parsed.collections, next = next)
            val session = SearchSession(extractor, page, now())
            if (parsed.next != null) session.pages.add(parsed.next)
            sessions[key] = session
            if (sessions.size > 16) sessions.remove(sessions.keys.first())
            return page
        }
        val session = sessions[key] ?: return Page()
        val token = session.pages.getOrNull(offset) ?: return Page()
        val page = io { session.extractor.getPage(token) }
        val parsed = parseItems(page.items, filter)
        if (page.nextPage != null) session.pages.add(page.nextPage)
        return Page(parsed.tracks, parsed.collections, next = if (page.nextPage != null) offset + 1 else null)
    }

    private suspend fun fetchInitial(handler: SearchQueryHandler, filter: SearchFilter): Pair<Parsed, SearchExtractor> {
        val extractor = io {
            service.getSearchExtractor(handler).also { it.fetchPage() }
        }
        val page = io { extractor.getInitialPage() }
        return parseItems(page.items, filter).copy(next = page.nextPage) to extractor
    }

    private suspend fun discoveryLocked(): Page {
        discovery?.takeIf { now() - it.first < DISCOVERY_TTL_MS }?.let { return Page(tracks = it.second) }
        var firstError: Throwable? = null
        // Search the mainstream Hindi and English pools together instead of one after another.
        val batches = coroutineScope {
            DISCOVERY_QUERIES.map { query ->
                async(Dispatchers.IO) {
                    try {
                        val handler = service.searchQHFactory.fromQuery(
                            query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), ""
                        )
                        val extractor = service.getSearchExtractor(handler).also { it.fetchPage() }
                        extractor.getInitialPage().items
                            .filterIsInstance<StreamInfoItem>()
                            .mapNotNull(::streamItem)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        synchronized(this@YouTubeProvider) { if (firstError == null) firstError = error }
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        val mixed = buildList {
            for (i in 0 until (batches.maxOfOrNull { it.size } ?: 0)) {
                for (batch in batches) batch.getOrNull(i)?.let { add(it) }
            }
        }.distinctBy { it.id }.take(30)
        if (mixed.isNotEmpty()) {
            discovery = now() to mixed
            return Page(tracks = mixed)
        }
        throw ProviderFailureException(
            firstError?.let(::classifyFailure) ?: StreamFailure.Missing,
            "${name} couldn’t load recommendations right now. Try a search or retry.",
        )
    }

    private suspend fun collectionLocked(item: MusicCollection, offset: Int): Page {
        if (item.provider != name) return Page()
        if (item.kind == CollectionKind.Artist) return searchLocked(item.title, offset, SearchFilter.Songs)
        if (!item.url.startsWith("https://")) return Page()
        val key = item.url
        if (offset == 0) {
            playlists[key]?.takeIf { now() - it.at < SESSION_TTL_MS }?.let { return it.initial }
            val link = io { service.playlistLHFactory.fromUrl(item.url) }
            val extractor = io { service.getPlaylistExtractor(link).also { it.fetchPage() } }
            val title = runCatching { extractor.name }.getOrNull()?.trim()?.ifBlank { item.title } ?: item.title
            val page = io { extractor.getInitialPage() }
            val tracks = page.items.mapNotNull { playlistTrack(it, title) }
            val result = Page(tracks = tracks, next = if (page.nextPage != null) 1 else null)
            val session = PlaylistSession(extractor, result, now())
            if (page.nextPage != null) session.pages.add(page.nextPage)
            playlists[key] = session
            if (playlists.size > 12) playlists.remove(playlists.keys.first())
            return result
        }
        val session = playlists[key] ?: return Page()
        val token = session.pages.getOrNull(offset) ?: return Page()
        val page = io { session.extractor.getPage(token) }
        val title = runCatching { session.extractor.name }.getOrNull()?.trim()?.ifBlank { item.title } ?: item.title
        val tracks = page.items.mapNotNull { playlistTrack(it, title) }
        if (page.nextPage != null) session.pages.add(page.nextPage)
        return Page(tracks = tracks, next = if (page.nextPage != null) offset + 1 else null)
    }

    private fun SearchFilter.parameter(): String = when (this) {
        SearchFilter.Songs -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
        SearchFilter.Albums -> YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS
        SearchFilter.Playlists -> YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS
        SearchFilter.Artists -> YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
    }

    private fun parseItems(items: List<org.schabi.newpipe.extractor.InfoItem>, filter: SearchFilter): Parsed {
        val tracks = mutableListOf<Track>()
        val collections = mutableListOf<MusicCollection>()
        for (item in items) {
            when (item) {
                is StreamInfoItem -> if (filter == SearchFilter.Songs) streamItem(item)?.let(tracks::add)
                is PlaylistInfoItem -> {
                    val url = item.url ?: continue
                    val title = item.name?.trim().orEmpty()
                    if (title.isBlank()) continue
                    val kind = if (filter == SearchFilter.Albums) CollectionKind.Album else CollectionKind.Playlist
                    collections += MusicCollection(
                        id = url,
                        provider = name,
                        kind = kind,
                        title = title,
                        subtitle = item.uploaderName?.trim().orEmpty(),
                        artwork = bestImage(item.thumbnails),
                        url = url,
                        trackCount = item.streamCount,
                    )
                }
                is ChannelInfoItem -> {
                    val url = item.url ?: continue
                    val title = item.name?.trim().orEmpty()
                    if (title.isBlank()) continue
                    val count = item.streamCount
                    collections += MusicCollection(
                        id = url,
                        provider = name,
                        kind = CollectionKind.Artist,
                        title = title,
                        subtitle = if (count > 0) "Artist · $count videos" else "Artist",
                        artwork = bestImage(item.thumbnails),
                        url = url,
                        trackCount = count,
                    )
                }
            }
        }
        return Parsed(tracks, collections, next = null)
    }

    private fun bestImage(images: List<org.schabi.newpipe.extractor.Image>?): String? =
        images.orEmpty().maxByOrNull {
            (it.width.coerceAtLeast(0).toLong()) * (it.height.coerceAtLeast(0).toLong())
        }?.url ?: images.orEmpty().firstOrNull()?.url

    private fun streamItem(item: StreamInfoItem): Track? {
        val id = videoIdFromUrl(item.url) ?: return null
        val title = item.name?.trim().orEmpty().ifBlank { return null }
        val uploader = item.uploaderName?.trim().orEmpty()
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .ifBlank { "YouTube" }
        val duration = item.duration.takeIf { it > 0 }?.times(1000L) ?: 0L
        return Track(
            id = id,
            provider = name,
            title = title,
            artist = Artist(uploader),
            durationMs = duration,
            artwork = youtubeThumbnail(id),
            availability = Availability.Stream,
            credit = Credit("https://music.youtube.com/watch?v=$id"),
        )
    }

    private fun playlistTrack(item: StreamInfoItem, albumTitle: String): Track? =
        streamItem(item)?.copy(album = Album(albumTitle))

    override suspend fun resolve(track: Track): String? {
        if (track.provider != name || track.availability == Availability.MetadataOnly) return null
        return resolveId(track.id)
    }

    /** Resolve a video ID to a full-length audio-only stream URL. Exact ID only. */
    suspend fun resolveId(id: String, force: Boolean = false): String? {
        if (!VIDEO_ID.matches(id)) return null
        return streamLock.withLock {
            val cached = data[id]
            if (!force && cached != null && cached.index < cached.urls.size && cached.expiresAt > now() + 120_000L) {
                failures.remove(id)
                return@withLock cached.urls[cached.index]
            }
            val info = try {
                fetchInfo(id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                failures[id] = classifyFailure(error)
                return@withLock null
            }
            val candidates = audioCandidates(info.audioStreams)
            if (candidates.isEmpty()) {
                failures[id] = StreamFailure.NoAudio
                return@withLock null
            }
            val expiresAt = candidates.mapNotNull { candidate -> expiryOf(candidate) }.minOrNull()
                ?: (now() + 30 * 60_000L)
            data[id] = TrackData(candidates, 0, expiresAt, mapRelated(info, id), now())
            failures.remove(id)
            trimData()
            candidates.first()
        }
    }

    fun failure(videoId: String): StreamFailure? = failures[videoId]

    /** On a refused stream, move to the next unexpired audio format before fetching a new link. */
    override fun invalidate(track: Track) {
        if (track.provider != name) return
        val cached = data[track.id] ?: return
        var next = cached.index + 1
        while (next < cached.urls.size) {
            val expiry = expiryOf(cached.urls[next])
            if (expiry == null || expiry > now()) break
            next++
        }
        if (next < cached.urls.size) cached.index = next else data.remove(track.id)
    }

    override suspend fun related(track: Track): List<Track> {
        if (track.provider != name || !VIDEO_ID.matches(track.id)) return emptyList()
        data[track.id]?.takeIf { now() - it.fetchedAt < 30 * 60_000L }?.let { return it.related }
        return streamLock.withLock {
            data[track.id]?.takeIf { now() - it.fetchedAt < 30 * 60_000L }?.let { return@withLock it.related }
            val info = try {
                fetchInfo(track.id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                return@withLock emptyList()
            }
            val related = mapRelated(info, track.id)
            val old = data[track.id]
            val candidates = old?.urls ?: audioCandidates(info.audioStreams)
            if (candidates.isNotEmpty()) {
                data[track.id] = TrackData(
                    urls = candidates,
                    index = old?.index ?: 0,
                    expiresAt = old?.expiresAt
                        ?: (candidates.mapNotNull { expiryOf(it) }.minOrNull() ?: (now() + 30 * 60_000L)),
                    related = related,
                    fetchedAt = now(),
                )
                trimData()
            }
            related
        }
    }

    private suspend fun fetchInfo(id: String): StreamInfo =
        io { StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$id") }

    private fun audioCandidates(streams: List<AudioStream>): List<String> =
        streams.asSequence()
            .filter { it.isUrl && it.url?.startsWith("https://") == true }
            .sortedWith(
                compareByDescending<AudioStream> {
                    it.averageBitrate.toLong().coerceAtLeast(it.bitrate.toLong())
                }.thenByDescending {
                    if (it.format == MediaFormat.WEBMA_OPUS || it.format == MediaFormat.OPUS) 1 else 0
                }
            )
            .mapNotNull { it.url?.takeIf { url -> url.startsWith("https://") } }
            .distinct()
            .take(4)
            .toList()

    private fun mapRelated(info: StreamInfo, id: String): List<Track> {
        val all = info.relatedStreams
            .mapNotNull { (it as? StreamInfoItem)?.let(::streamItem) }
            .filter { it.id != id }
            .distinctBy { it.id }
        val songs = all.filter { it.durationMs in 30_000L..900_000L }
        return (songs.ifEmpty { all }).take(12)
    }

    private fun expiryOf(url: String): Long? =
        Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

    private fun trimData() {
        while (data.size > 16) {
            val oldest = data.entries.minByOrNull { it.value.fetchedAt }?.key ?: break
            data.remove(oldest)
        }
    }

    override fun notice(error: Throwable): String {
        if (error is ProviderFailureException) return "$name: ${error.failure.message}"
        val failure = classifyFailure(error)
        return when (failure) {
            StreamFailure.Timeout -> "$name took too long. Check your connection and retry."
            StreamFailure.SignIn -> "$name: ${failure.message}"
            StreamFailure.Busy -> "$name: ${failure.message}"
            StreamFailure.Network -> "$name: ${failure.message}"
            else -> "$name is unavailable. Check your connection and retry."
        }
    }

    companion object {
        const val NAME = "YouTube"
        val DISCOVERY_QUERIES = listOf(
            "trending hindi songs 2026",
            "trending english songs 2026",
        )
    }
}
