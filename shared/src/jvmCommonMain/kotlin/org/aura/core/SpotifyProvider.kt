package org.aura.core

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

internal const val SPOTIFY_WEB_VERSION = "1.3.14.779.g4bab4af7ca2a"
private const val SPOTIFY_VERSION = SPOTIFY_WEB_VERSION
private const val SPOTIFY_CLIENT_ID = "d8a5ed958d274c2e8ee717e6a4b0971d"
internal const val SPOTIFY_WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:161.0) Gecko/20100101 Firefox/161.0"
private const val USER_AGENT = SPOTIFY_WEB_USER_AGENT
internal const val SPOTIFY_TOKEN_URL = "https://open.spotify.com/api/token"
private const val TOKEN_URL = SPOTIFY_TOKEN_URL
internal const val SPOTIFY_SERVER_TIME_URL = "https://open.spotify.com/api/server-time"
private const val SERVER_TIME_URL = SPOTIFY_SERVER_TIME_URL
private const val CLIENT_TOKEN_URL = "https://clienttoken.spotify.com/v1/clienttoken"
private const val GQL_URL = "https://api-partner.spotify.com/pathfinder/v2/query"
internal const val SPOTIFY_NUANCE_URL =
    "https://gist.githubusercontent.com/sonic-liberation/22ed9c6ba463899e933427f7de1f0eef/raw/nuances.json"
private const val NUANCE_URL = SPOTIFY_NUANCE_URL

private const val HASH_SEARCH = "4801118d4a100f756e833d33984436a3899cff359c532f8fd3aaf174b60b3b49"
private const val HASH_ALBUM = "b9bfabef66ed756e5e13f68a942deb60bd4125ec1f1be8cc42769dc0259b4b10"
private const val HASH_ARTIST = "5b9e64f43843fa3a9b6a98543600299b0a2cbbbccfdcdcef2402eb9c1017ca4c"
private const val HASH_PLAYLIST = "346811f856fb0b7e4f6c59f8ebea78dd081c6e2fb01b77c954b26259d5fc6763"

private const val SEARCH_TTL_MS = 180_000L
private const val DISCOVERY_TTL_MS = 600_000L

internal object SpotifyTotp {
    fun validSecret(secret: String): Boolean = Regex("^[A-Z2-7]+=*$").matches(secret)

    fun code(secret: String, serverTimeSec: Long, intervalSec: Long = 30L): String {
        val clean = secret.uppercase().replace("=", "")
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val key = ArrayList<Byte>()
        var buffer = 0
        var bits = 0
        for (ch in clean) {
            val value = alphabet.indexOf(ch)
            if (value < 0) continue
            buffer = (buffer shl 5) or value
            bits += 5
            if (bits >= 8) {
                bits -= 8
                key.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        val step = serverTimeSec / intervalSec
        val time = ByteArray(8)
        var v = step
        for (i in 7 downTo 0) {
            time[i] = (v and 0xFF).toByte()
            v = v shr 8
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key.toByteArray(), "HmacSHA1"))
        val hash = mac.doFinal(time)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        return (binary % 1_000_000).toString().padStart(6, '0')
    }
}

/** Pure parsing of Spotify Pathfinder payloads. Kept separate so it can be tested offline. */
internal object SpotifyJson {
    private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = get(key) as? JsonArray
    private fun JsonObject.str(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
    private fun JsonObject.bool(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull

    private fun pickSources(sources: JsonArray?): String? {
        val candidates = sources.orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val url = o.str("url") ?: return@mapNotNull null
            val width = o.long("width") ?: 0L
            val height = o.long("height") ?: 0L
            Triple(url, width, height)
        }
        return candidates.maxByOrNull { it.second * it.third }?.first ?: candidates.firstOrNull()?.first
    }

    private fun coverArt(obj: JsonObject?): String? = pickSources(obj?.arr("sources"))

    private fun playlistImage(obj: JsonObject?): String? {
        val first = obj?.arr("items")?.firstOrNull() as? JsonObject ?: return null
        return pickSources(first.arr("sources"))
    }

    private fun artistNames(track: JsonObject): String =
        track.obj("artists")?.arr("items").orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("profile")?.str("name")?.trim()?.takeIf(String::isNotBlank) }
            .distinct()
            .joinToString(", ")

    fun track(data: JsonObject, fallbackAlbum: String? = null, fallbackArt: String? = null, albumYear: Int? = null): Track? {
        val uri = data.str("uri") ?: return null
        if (!uri.startsWith("spotify:track:")) return null
        val id = uri.substringAfterLast(':').takeIf(String::isNotBlank) ?: return null
        val mediaType = data.str("mediaType")
        if (mediaType != null && mediaType != "AUDIO") return null
        if (data.obj("playability")?.bool("playable") == false) return null
        val title = data.str("name")?.trim()?.takeIf(String::isNotBlank) ?: return null
        val albumObj = data.obj("albumOfTrack")
        val artwork = coverArt(albumObj?.obj("coverArt")) ?: coverArt(data.obj("coverArt")) ?: fallbackArt
        val albumName = albumObj?.str("name")?.trim()?.takeIf(String::isNotBlank) ?: fallbackAlbum
        val duration = data.obj("duration")?.long("totalMilliseconds")
            ?: data.obj("trackDuration")?.long("totalMilliseconds") ?: 0L
        val artist = artistNames(data).ifBlank { "Spotify" }
        return Track(
            id = id,
            provider = SpotifyProvider.NAME,
            title = title,
            artist = Artist(artist),
            album = albumName?.let { Album(it, artwork, albumObj?.obj("date")?.long("year")?.toInt() ?: albumYear) },
            durationMs = duration,
            artwork = artwork,
            availability = Availability.Stream,
            credit = Credit("https://open.spotify.com/track/$id"),
        )
    }

    private fun albumCollection(data: JsonObject): MusicCollection? {
        val uri = data.str("uri") ?: return null
        if (!uri.startsWith("spotify:album:")) return null
        val name = data.str("name")?.trim()?.takeIf(String::isNotBlank) ?: return null
        val artists = data.obj("artists")?.arr("items").orEmpty()
            .mapNotNull { (it as? JsonObject)?.obj("profile")?.str("name")?.trim()?.takeIf(String::isNotBlank) }
            .distinct().joinToString(", ")
        val year = data.obj("date")?.long("year")?.takeIf { it > 1900 }?.toString()
        val subtitle = listOfNotNull(artists.takeIf(String::isNotBlank), year).joinToString(" · ")
        return MusicCollection(
            id = uri,
            provider = SpotifyProvider.NAME,
            kind = CollectionKind.Album,
            title = name,
            subtitle = subtitle,
            artwork = coverArt(data.obj("coverArt")),
            url = uri,
        )
    }

    private fun playlistSearchCollection(data: JsonObject): MusicCollection? {
        val uri = data.str("uri") ?: return null
        if (!uri.startsWith("spotify:playlist:")) return null
        val name = data.str("name")?.trim()?.takeIf(String::isNotBlank) ?: return null
        val owner = data.obj("ownerV2")?.obj("data")?.str("name")?.trim().orEmpty()
        return MusicCollection(
            id = uri,
            provider = SpotifyProvider.NAME,
            kind = CollectionKind.Playlist,
            title = name,
            subtitle = owner,
            artwork = playlistImage(data.obj("images")),
            url = uri,
        )
    }

    private fun artistCollection(data: JsonObject): MusicCollection? {
        val uri = data.str("uri") ?: return null
        if (!uri.startsWith("spotify:artist:")) return null
        val name = data.obj("profile")?.str("name")?.trim()?.takeIf(String::isNotBlank) ?: return null
        return MusicCollection(
            id = uri,
            provider = SpotifyProvider.NAME,
            kind = CollectionKind.Artist,
            title = name,
            subtitle = "Artist",
            artwork = coverArt(data.obj("visuals")?.obj("avatarImage")),
            url = uri,
        )
    }

    fun parseSearch(data: JsonObject, filter: SearchFilter, offset: Int): Page {
        val search = data.obj("searchV2") ?: return Page()
        fun next(key: String, got: Int): Int? {
            val total = search.obj(key)?.long("totalCount") ?: return null
            return if (got > 0 && offset + got < total) offset + got else null
        }
        return when (filter) {
            SearchFilter.Songs -> {
                val items = search.obj("tracksV2")?.arr("items").orEmpty()
                val tracks = items.mapNotNull { item ->
                    (item as? JsonObject)?.obj("item")?.obj("data")?.let { track(it) }
                }
                Page(tracks = tracks, next = next("tracksV2", tracks.size))
            }
            SearchFilter.Albums -> {
                val items = search.obj("albumsV2")?.arr("items").orEmpty()
                val collections = items.mapNotNull { item ->
                    (item as? JsonObject)?.obj("data")?.let(::albumCollection)
                }
                Page(collections = collections, next = next("albumsV2", collections.size))
            }
            SearchFilter.Playlists -> {
                val items = search.obj("playlists")?.arr("items").orEmpty()
                val collections = items.mapNotNull { item ->
                    (item as? JsonObject)?.obj("data")?.let(::playlistSearchCollection)
                }
                Page(collections = collections, next = next("playlists", collections.size))
            }
            SearchFilter.Artists -> {
                val items = search.obj("artists")?.arr("items").orEmpty()
                val collections = items.mapNotNull { item ->
                    (item as? JsonObject)?.obj("data")?.let(::artistCollection)
                }
                Page(collections = collections, next = next("artists", collections.size))
            }
        }
    }

    fun playlistCollection(data: JsonObject): MusicCollection? {
        val playlist = data.obj("playlistV2") ?: return null
        val uri = playlist.str("uri") ?: return null
        if (!uri.startsWith("spotify:playlist:")) return null
        val name = playlist.str("name")?.trim()?.takeIf(String::isNotBlank) ?: return null
        val owner = playlist.obj("ownerV2")?.obj("data")?.str("name")?.trim().orEmpty()
        val total = playlist.obj("content")?.long("totalCount") ?: -1L
        return MusicCollection(
            id = uri,
            provider = SpotifyProvider.NAME,
            kind = CollectionKind.Playlist,
            title = name,
            subtitle = owner,
            artwork = playlistImage(playlist.obj("images")),
            url = uri,
            trackCount = total,
        )
    }

    fun parsePlaylist(data: JsonObject, offset: Int): Page {
        val playlist = data.obj("playlistV2") ?: return Page()
        val content = playlist.obj("content") ?: return Page()
        val items = content.arr("items").orEmpty()
        val tracks = items.mapNotNull { item ->
            val entry = (item as? JsonObject)?.obj("itemV2")?.obj("data") ?: return@mapNotNull null
            track(entry)
        }
        val total = content.long("totalCount") ?: 0L
        val next = if (items.isNotEmpty() && offset + items.size < total) offset + items.size else null
        return Page(tracks = tracks, next = next)
    }

    fun parseAlbum(data: JsonObject, offset: Int): Page {
        val album = data.obj("albumUnion") ?: return Page()
        val name = album.str("name")?.trim()?.takeIf(String::isNotBlank)
        val artwork = coverArt(album.obj("coverArt"))
        val tracksObj = album.obj("tracksV2") ?: return Page()
        val items = tracksObj.arr("items").orEmpty()
        val tracks = items.mapNotNull { item ->
            (item as? JsonObject)?.obj("track")?.let { track(it, name, artwork, album.obj("date")?.long("year")?.toInt()) }
        }
        val total = tracksObj.long("totalCount") ?: 0L
        val next = if (tracks.isNotEmpty() && offset + items.size < total) offset + items.size else null
        return Page(tracks = tracks, next = next)
    }

    fun parseArtist(data: JsonObject): Page {
        val artist = data.obj("artistUnion") ?: return Page()
        val tracks = artist.obj("discography")?.obj("topTracks")?.arr("items").orEmpty()
            .mapNotNull { item -> (item as? JsonObject)?.obj("track")?.let { track(it) } }
        val related = artist.obj("relatedContent")?.obj("relatedArtists")?.arr("items").orEmpty()
            .mapNotNull { item -> (item as? JsonObject)?.let(::artistCollection) }
        return Page(tracks = tracks.take(10), collections = related.take(8))
    }
}

private val VERSION_WORDS = setOf(
    "remix", "remixed", "mix", "slowed", "reverb", "lofi", "acoustic", "live", "instrumental",
    "karaoke", "cover", "edit", "mashup", "unplugged", "sped", "reprise",
    "extended", "radio", "demo", "intro", "outro", "remake", "tribute", "parody", "8d",
    "orchestral", "symphonic", "session", "unreleased", "remastered", "remaster", "reverb", "nightcore",
)

internal fun versionTokens(value: String): Set<String> = value.lowercase()
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
    .split(' ')
    .filter(String::isNotEmpty)
    .map { if (it == "remixed") "remix" else it }
    .filter { it in VERSION_WORDS }
    .toSet()

private val TITLE_SUFFIX_REGEX = Regex(
    "\\s+-\\s+(from\\b.*|original motion picture.*|motion picture.*|single|remaster(?:ed)?\\b.*|bonus track.*|soundtrack.*|audio\\b.*|lyric(?:al|s)?\\b.*)$",
    RegexOption.IGNORE_CASE,
)

internal fun stripTitleSuffix(value: String): String =
    value.replace(TITLE_SUFFIX_REGEX, "").trim().ifBlank { value.trim() }

internal fun normalizeTitle(value: String): String {
    val stripped = stripTitleSuffix(value)
    val base = stripped.lowercase()
        .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
        .replace(
            Regex("\\b(feat|ft|featuring|with|from|official|video|lyrical|lyrics|audio|full|music|remastered|remaster|version|song|hd|4k)\\b"),
            " ",
        )
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")
    val versions = versionTokens(value)
    if (versions.isEmpty()) return base
    return (base.split(' ').filter(String::isNotEmpty).toSet() + versions).joinToString(" ")
}

private val ARTIST_SPLIT_REGEX = Regex("\\s*(?:,|&|•|·|\\||/|\\b(?:feat\\.?|ft\\.?|featuring|and|with|x)\\b)\\s*", RegexOption.IGNORE_CASE)
private val ARTIST_NOISE_REGEX = Regex("\\s*(?:-\\s*topic|\\bvevo\\b|\\bofficial\\b|\\bmusic\\b)$", RegexOption.IGNORE_CASE)

internal fun splitArtists(raw: String): Set<String> = raw
    .split(ARTIST_SPLIT_REGEX)
    .map { it.replace(ARTIST_NOISE_REGEX, "").trim() }
    .map(::normalizeTitle)
    .filter { it.isNotBlank() }
    .toSet()

/** Score a YouTube candidate against a Spotify track. Null means the candidate is a different recording. */
internal fun matchScore(
    spotifyTitle: String,
    spotifyArtist: String,
    durationMs: Long,
    candidateTitle: String,
    candidateArtist: String,
    candidateDurationMs: Long,
): Double? {
    // A remix, lofi or live version is a different recording even when the title words match.
    if (versionTokens(spotifyTitle) != versionTokens(candidateTitle)) return null
    val a = normalizeTitle(spotifyTitle).split(' ').filter(String::isNotEmpty)
    val b = normalizeTitle(candidateTitle).split(' ').filter(String::isNotEmpty)
    if (a.isEmpty() || b.isEmpty()) return null
    val setA = a.toSet()
    val setB = b.toSet()
    val intersection = (setA intersect setB).size
    val coverage = intersection.toDouble() / setA.size
    val jaccard = intersection.toDouble() / (setA union setB).size
    if (coverage < 0.5) return null
    val titleScore = 0.65 * coverage + 0.35 * jaccard

    val diff = if (durationMs > 0 && candidateDurationMs > 0) abs(durationMs - candidateDurationMs) else null
    if (diff != null && diff > 10_000L) return null

    // Require an independently credited artist (supports &, •, ft., x, "- Topic", and official
    // label uploads that put the credited artist inside the title alongside matching duration).
    val wanted = splitArtists(spotifyArtist)
    if (wanted.isEmpty()) return null
    val offered = splitArtists(candidateArtist)
    val common = wanted.intersect(offered)
    val candidateTitleNorm = normalizeTitle(candidateTitle)
    val titleArtistMatch = common.isEmpty() &&
        diff != null && diff <= 10_000L &&
        coverage >= 0.85 &&
        wanted.any { it.length >= 4 && candidateTitleNorm.contains(it) }
    if (common.isEmpty() && !titleArtistMatch) return null
    val artistScore = if (common.isNotEmpty()) common.size.toDouble() / wanted.size else 0.7

    val durationScore = if (diff != null) (1.0 - diff / 10_000.0).coerceIn(0.0, 1.0) else 0.35
    return titleScore * 0.65 + artistScore * 0.2 + durationScore * 0.15
}

internal const val MIN_MATCH_CONFIDENCE = 0.72
private const val AMBIGUOUS_SCORE_GAP = 0.04

/**
 * Rank recording counterparts. This score does not grant download permission.
 */
internal fun selectBestVideoId(track: Track, candidates: List<Track>): String? {
    val scored = candidates.mapNotNull { candidate ->
        if (candidate.provider != YouTubeProvider.NAME || candidate.availability != Availability.Stream ||
            candidate.durationMs <= 0L || track.durationMs <= 0L ||
            splitArtists(track.artist.name).intersect(splitArtists(candidate.artist.name)).isEmpty()
        ) return@mapNotNull null
        val score = matchScore(
            track.title, track.artist.name, track.durationMs,
            candidate.title, candidate.artist.name, candidate.durationMs,
        ) ?: return@mapNotNull null
        candidate to score
    }.sortedByDescending { it.second }.distinctBy { it.first.id }
    val (best, bestScore) = scored.firstOrNull() ?: return null
    if (bestScore < MIN_MATCH_CONFIDENCE) return null
    val runnerUp = scored.getOrNull(1)
    if (runnerUp != null && runnerUp.first.id != best.id && bestScore - runnerUp.second < AMBIGUOUS_SCORE_GAP) {
        val other = runnerUp.first
        val sameRecording = normalizeTitle(best.title) == normalizeTitle(other.title) &&
            splitArtists(best.artist.name) == splitArtists(other.artist.name) &&
            abs(best.durationMs - other.durationMs) <= 2_000L
        if (!sameRecording || bestScore == runnerUp.second) return null
    }
    return best.id
}

/**
 * Spotify discovery backed by YouTube stream matching when [youtube] is supplied.
 */
class SpotifyProvider(
    private val http: HttpClient,
    private val now: () -> Long,
    private val youtube: YouTubeProvider? = null,
) : MusicProvider {
    constructor(http: HttpClient, now: () -> Long) : this(http, now, null)
    override val name = "Spotify"
    override val capabilities = if (youtube != null) {
        setOf(Capability.Discover, Capability.Search, Capability.Collections, Capability.Playback, Capability.Download, Capability.DiskCache)
    } else {
        setOf(Capability.Discover, Capability.Search, Capability.Collections)
    }

    private val authLock = Mutex()
    private val matchLock = Mutex()
    private val matches = ConcurrentHashMap<String, String>()
    private val failures = ConcurrentHashMap<String, StreamFailure>()
    private val searchCache = ConcurrentHashMap<String, Pair<Long, Page>>()
    private val deviceId: String by lazy { UUID.randomUUID().toString() }
    private var accessToken: String? = null
    private var accessExpiresAt = 0L
    private var clientToken: String? = null
    private var clientExpiresAt = 0L
    private var nuance: Pair<Int, String>? = null
    private var discovered: Pair<Long, Page>? = null

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun request(
        url: String,
        method: HttpMethod = HttpMethod.Get,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Pair<Int, String> {
        return try {
            val response = http.request(url) {
                this.method = method
                headers.forEach { (key, value) -> header(key, value) }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }
            response.status.value to response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
    }

    private suspend fun fetchText(url: String): String {
        val (status, body) = request(
            url,
            headers = mapOf("Accept" to "application/json, text/plain, */*", "Accept-Language" to "en"),
        )
        if (status !in 200..299) throw httpError(status)
        return body
    }

    private fun httpError(status: Int): ProviderFailureException = when (status) {
        403, 451 -> ProviderFailureException(StreamFailure.Denied)
        401 -> ProviderFailureException(StreamFailure.SignIn, "Spotify asked for a sign-in check.")
        404, 410 -> ProviderFailureException(StreamFailure.Missing, "Spotify item is no longer available.")
        429, 503 -> ProviderFailureException(StreamFailure.Busy)
        else -> ProviderFailureException(StreamFailure.Busy, "Spotify discovery is unavailable right now.")
    }

    private suspend fun ensureAuth() {
        if (accessToken != null && clientToken != null && now() < accessExpiresAt - 60_000L && now() < clientExpiresAt - 60_000L) return
        authLock.withLock {
            if (accessToken != null && clientToken != null && now() < accessExpiresAt - 60_000L && now() < clientExpiresAt - 60_000L) return@withLock
            val fresh = fetchAccessToken()
            accessToken = fresh.first
            accessExpiresAt = fresh.second
            clientToken = fetchClientToken()
            if (clientToken == null) throw ProviderFailureException(StreamFailure.Busy)
        }
    }

    private suspend fun nuanceData(): Pair<Int, String> {
        nuance?.let { return it }
        val fetched = try {
            val body = http.get(NUANCE_URL) { header(HttpHeaders.Accept, "application/json") }.bodyAsText()
            val array = Json.parseToJsonElement(body) as? JsonArray
            array.orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val version = (obj["v"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
                val secret = (obj["s"] as? JsonPrimitive)?.contentOrNull?.trim() ?: return@mapNotNull null
                if (version > 0 && SpotifyTotp.validSecret(secret)) version to secret else null
            }.maxByOrNull { it.first }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        val value = fetched ?: throw ProviderFailureException(StreamFailure.Busy)
        nuance = value
        return value
    }

    private suspend fun fetchAccessToken(): Pair<String, Long> {
        val (version, secret) = nuanceData()
        val serverTime = try {
            val body = fetchText(SERVER_TIME_URL)
            val obj = Json.parseToJsonElement(body) as? JsonObject
            (obj?.get("serverTime") as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: (now() / 1000)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: ProviderFailureException) {
            if (!error.failure.retryOnce) throw error
            now() / 1000
        } catch (_: Exception) {
            now() / 1000
        }
        val code = SpotifyTotp.code(secret, serverTime)
        val url = buildString {
            append(TOKEN_URL)
            append("?reason=init&productType=web-player")
            append("&totp=").append(code)
            append("&totpServer=").append(code)
            append("&totpVer=").append(version)
        }
        val (status, body) = request(
            url,
            headers = mapOf(
                "Accept" to "application/json, text/plain, */*",
                "User-Agent" to USER_AGENT,
                "Origin" to "https://open.spotify.com",
                "Referer" to "https://open.spotify.com/",
            ),
        )
        if (status !in 200..299) throw httpError(status)
        val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify token response was unreadable.")
        val token = (obj["accessToken"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify token response was empty.")
        val expiry = (obj["accessTokenExpirationTimestampMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            ?: (now() + 30 * 60_000L)
        return token to expiry
    }

    private suspend fun fetchClientToken(): String? {
        val payload = buildJsonObject {
            putJsonObject("client_data") {
                put("client_version", SPOTIFY_VERSION)
                put("client_id", SPOTIFY_CLIENT_ID)
                putJsonObject("js_sdk_data") {
                    put("device_brand", "unknown")
                    put("device_model", "unknown")
                    put("os", "windows")
                    put("os_version", "NT 10.0")
                    put("device_id", deviceId)
                    put("device_type", "computer")
                }
            }
        }.toString()
        return try {
            val (status, body) = request(
                CLIENT_TOKEN_URL,
                method = HttpMethod.Post,
                body = payload,
                headers = mapOf(
                    "Accept" to "application/json",
                    "User-Agent" to USER_AGENT,
                    "Origin" to "https://open.spotify.com",
                    "Referer" to "https://open.spotify.com/",
                ),
            )
            if (status !in 200..299) throw httpError(status)
            val obj = Json.parseToJsonElement(body) as? JsonObject ?: return null
            val grant = obj["granted_token"] as? JsonObject ?: return null
            val token = (grant["token"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
            val expires = (grant["refresh_after_seconds"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                ?: (grant["expires_after_seconds"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
                ?: 3600L
            clientExpiresAt = now() + expires.coerceAtLeast(60L) * 1000L
            token
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: ProviderFailureException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun gql(operation: String, hash: String, variables: JsonObject, retried: Boolean = false): JsonObject {
        ensureAuth()
        val usedAccess = accessToken
        val usedClient = clientToken
        val body = buildJsonObject {
            put("operationName", operation)
            put("variables", variables)
            putJsonObject("extensions") {
                putJsonObject("persistedQuery") {
                    put("version", 1)
                    put("sha256Hash", hash)
                }
            }
        }.toString()
        val headers = buildMap {
            usedAccess?.let { put("Authorization", "Bearer $it") }
            usedClient?.let { put("client-token", it) }
            put("User-Agent", USER_AGENT)
            put("app-platform", "WebPlayer")
            put("spotify-app-version", SPOTIFY_VERSION)
            put("Origin", "https://open.spotify.com")
            put("Referer", "https://open.spotify.com/")
            put("Content-Type", "application/json;charset=UTF-8")
            put("Accept", "application/json")
            put("Accept-Language", "en")
        }
        val (status, text) = request(GQL_URL, method = HttpMethod.Post, body = body, headers = headers)
        if (status == 401 && !retried) {
            authLock.withLock {
                if (accessToken == usedAccess && clientToken == usedClient) {
                    accessExpiresAt = 0L
                    clientExpiresAt = 0L
                }
            }
            return gql(operation, hash, variables, retried = true)
        }
        if (status == 429) throw ProviderFailureException(StreamFailure.Busy)
        if (status !in 200..299) throw httpError(status)
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify returned an unreadable response.")
        val errors = root["errors"] as? JsonArray
        if (!errors.isNullOrEmpty()) {
            val message = errors.firstOrNull()?.let { (it as? JsonObject)?.get("message") as? JsonPrimitive }?.contentOrNull.orEmpty()
            if (message.contains("PersistedQueryNotFound", ignoreCase = true)) {
                throw ProviderFailureException(StreamFailure.Busy, "Spotify discovery needs a refresh. Try again later.")
            }
            throw ProviderFailureException(StreamFailure.Busy, "Spotify discovery is unavailable right now.")
        }
        return root["data"] as? JsonObject ?: root
    }

    private suspend fun search(query: String, offset: Int, filter: SearchFilter): Page {
        val key = "${filter.name}\u0000$query\u0000$offset"
        searchCache[key]?.takeIf { now() - it.first < SEARCH_TTL_MS }?.let { return it.second }
        val variable = buildJsonObject {
            put("searchTerm", query)
            put("offset", offset)
            put("limit", 20)
            put("numberOfTopResults", 10)
            put("includeAudiobooks", false)
            put("includeArtistHasConcertsField", false)
            put("includePreviews", false)
            put("includeLocalConcertsField", false)
            put("includePodcastAudiobooks", false)
            put("includeShows", false)
            put("includeAlbumPreReleases", false)
        }
        val data = gql("searchDesktop", HASH_SEARCH, variable)
        val page = SpotifyJson.parseSearch(data, filter, offset)
        searchCache[key] = now() to page
        if (searchCache.size > 32) searchCache.keys.firstOrNull()?.let(searchCache::remove)
        return page
    }

    private suspend fun playlistData(uri: String, offset: Int, limit: Int): JsonObject = gql(
        "fetchPlaylist",
        HASH_PLAYLIST,
        buildJsonObject {
            put("uri", uri)
            put("offset", offset)
            put("limit", limit)
            put("enableWatchFeedEntrypoint", false)
        },
    )

    /** Resolves a public Spotify playlist's display title without modifying caches. */
    suspend fun playlistTitle(uri: String): String? = try {
        SpotifyJson.playlistCollection(playlistData(uri, 0, 1))?.title
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    private suspend fun discovery(): Page {
        discovered?.takeIf { now() - it.first < DISCOVERY_TTL_MS }?.let { return it.second }
        var firstError: Throwable? = null
        val loaded = coroutineScope {
            DISCOVERY_PLAYLISTS.map { id ->
                async(Dispatchers.IO) {
                    try {
                        playlistData("spotify:playlist:$id", 0, 30) to id
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        synchronized(this@SpotifyProvider) { if (firstError == null) firstError = error }
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (loaded.isEmpty()) throw firstError ?: ProviderFailureException(StreamFailure.Busy)
        val collections = loaded.mapNotNull { (data, _) -> SpotifyJson.playlistCollection(data) }
        val lists: List<List<Track>> = loaded.map { (data, _) -> SpotifyJson.parsePlaylist(data, 0).tracks }
        val tracks: List<Track> = buildList<Track> {
            for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) {
                for (list in lists) {
                    val candidate = list.getOrNull(i) ?: continue
                    if (none { existing -> existing.id == candidate.id }) add(candidate)
                }
            }
        }.take(24)
        val page = Page(tracks = tracks, collections = collections)
        discovered = now() to page
        return page
    }

    /**
     * Fetches both `topTracks` (up to 10 verified tracks) and `relatedArtists` (up to 8)
     * in a single Pathfinder `queryArtistOverview` round-trip. Never infers stream URLs.
     */
    suspend fun artistNeighborhood(artistName: String): ArtistNeighborhood? {
        val clean = artistName.trim()
        val targetKey = RecommendationEngine.primaryArtistKey(clean)
        if (targetKey.isEmpty()) return null
        return try {
            withTimeoutOrNull(6_000L) {
                val found = search(clean, 0, SearchFilter.Artists)
                val artist = found.collections
                    .filter { it.kind == CollectionKind.Artist }
                    .maxByOrNull { item ->
                        val key = RecommendationEngine.primaryArtistKey(item.title)
                        val canSubstring = minOf(key.length, targetKey.length) >= 4
                        when {
                            key == targetKey -> 4
                            canSubstring && key.startsWith(targetKey) -> 2
                            canSubstring && key.contains(targetKey) -> 1
                            else -> 0
                        }
                    }
                    ?.takeIf {
                        val k = RecommendationEngine.primaryArtistKey(it.title)
                        k == targetKey || (minOf(k.length, targetKey.length) >= 4 && (k.contains(targetKey) || targetKey.contains(k)))
                    } ?: return@withTimeoutOrNull null
                val overview = collection(artist, 0)
                ArtistNeighborhood(
                    artistUri = artist.url,
                    name = artist.title,
                    topTracks = overview.tracks.take(10),
                    relatedArtists = overview.collections
                        .filter { it.kind == CollectionKind.Artist }
                        .map { it.title }
                        .distinctBy { RecommendationEngine.primaryArtistKey(it) }
                        .take(8),
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun browse(query: String, offset: Int, filter: SearchFilter): Page {
        if (query.isBlank()) {
            if (filter != SearchFilter.Songs || offset > 0) return Page()
            return discovery()
        }
        return search(query.trim(), offset, filter)
    }

    override suspend fun collection(item: MusicCollection, offset: Int): Page {
        if (item.provider != name) return Page()
        return when {
            item.kind == CollectionKind.Artist -> gql(
                "queryArtistOverview",
                HASH_ARTIST,
                buildJsonObject {
                    put("uri", item.url)
                    put("locale", "en")
                    put("includePrerelease", true)
                },
            ).let(SpotifyJson::parseArtist)
            item.url.startsWith("spotify:album:") -> gql(
                "getAlbum",
                HASH_ALBUM,
                buildJsonObject {
                    put("uri", item.url)
                    put("locale", "en")
                    put("offset", offset)
                    put("limit", 25)
                },
            ).let { SpotifyJson.parseAlbum(it, offset) }
            item.url.startsWith("spotify:playlist:") -> SpotifyJson.parsePlaylist(playlistData(item.url, offset, 25), offset)
            else -> Page()
        }
    }

    /** Read-only accessor returning the matched YouTube video ID if [track] was already resolved. */
    fun matchedYouTubeId(track: Track): String? =
        if (track.provider == name) matches[track.id] else null

    private suspend fun findVideo(track: Track): String? {
        val yt = youtube ?: return null
        val primaryArtist = track.artist.name.split(ARTIST_SPLIT_REGEX).firstOrNull()?.trim().orEmpty()
        val cleanTitle = stripTitleSuffix(track.title)
        val primaryQuery = listOf(cleanTitle, primaryArtist).filter(String::isNotBlank).joinToString(" ")
        val candidates = try {
            yt.browse(primaryQuery, 0, SearchFilter.Songs).tracks
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            failures[track.id] = classifyFailure(error)
            return null
        }
        selectBestVideoId(track, candidates)?.let { return it }

        val normalizedQuery = listOf(normalizeTitle(track.title), primaryArtist).filter(String::isNotBlank).joinToString(" ")
        if (normalizedQuery.isNotBlank() && !normalizedQuery.equals(primaryQuery, ignoreCase = true)) {
            val retryCandidates = try {
                yt.browse(normalizedQuery, 0, SearchFilter.Songs).tracks
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            selectBestVideoId(track, retryCandidates)?.let { return it }
        }
        failures[track.id] = StreamFailure.NoMatch
        return null
    }

    suspend fun resolveStream(track: Track): ResolvedStream? {
        val yt = youtube ?: return null
        if (track.provider != name) return null
        val video = matches[track.id] ?: matchLock.withLock {
            matches[track.id] ?: findVideo(track)?.also { matches[track.id] = it }
        }
        if (video == null) {
            if (failures[track.id] == null) failures[track.id] = StreamFailure.NoMatch
            return null
        }
        val stream = yt.resolveStream(video)
        if (stream == null) {
            failures[track.id] = yt.failure(video) ?: StreamFailure.Missing
            return null
        }
        failures.remove(track.id)
        return stream
    }

    suspend fun resolveMusicVideo(track: Track, supported: (String, Int, Int, Int) -> Boolean): MusicVideo? {
        val yt = youtube ?: return null
        if (track.provider != name) return null
        val id = matches[track.id] ?: return null
        return yt.resolveMusicVideo(track.copy(provider = YouTubeProvider.NAME, id = id), supported)
    }

    override suspend fun resolve(track: Track): String? = resolveStream(track)?.url

    override fun invalidate(track: Track) {
        val yt = youtube ?: return
        if (track.provider != name) return
        matches[track.id]?.let { video ->
            yt.invalidate(
                track.copy(provider = YouTubeProvider.NAME, id = video, availability = Availability.Stream)
            )
        }
        failures.remove(track.id)
    }

    /** Delegates a Media3 HTTP failure to the matched YouTube recording so fallback clients are used on retry. */
    fun onStreamHttpError(track: Track, httpStatus: Int, urlExpired: Boolean) {
        val yt = youtube ?: return
        if (track.provider != name) return
        matches[track.id]?.let { video -> yt.onStreamHttpError(video, httpStatus, urlExpired) }
        failures.remove(track.id)
    }

    fun failure(trackId: String): StreamFailure? = failures[trackId]

    override fun notice(error: Throwable): String = when (error) {
        is ProviderFailureException -> "$name: ${error.failure.message}"
        else -> "$name is unavailable. Check your connection and retry."
    }

    companion object {
        const val NAME = "Spotify"
        val DISCOVERY_PLAYLISTS = listOf(
            "37i9dQZF1DXcBWIGoYBM5M", // Today's Top Hits
            "37i9dQZEVXbMDoHDwVN2tF", // Top 50 - Global
            "37i9dQZEVXbLiRSasKsNU9", // Viral 50 - Global
            "37i9dQZF1DX0XUsuxWHRQd", // RapCaviar
        )
    }
}
