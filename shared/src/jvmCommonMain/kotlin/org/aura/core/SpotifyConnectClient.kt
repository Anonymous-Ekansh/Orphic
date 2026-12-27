package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private const val SPOTIFY_ACCOUNTS_BASE = "https://accounts.spotify.com"
private const val SPOTIFY_API_BASE = "https://api.spotify.com/v1"
const val SPOTIFY_REDIRECT_URI = "orphic://spotify/callback"
private const val SPOTIFY_SCOPES = "playlist-read-private playlist-read-collaborative user-read-private"

/** RFC 7636 PKCE generator for official Spotify OAuth 2.0 (zero bundled client secret). */
object SpotifyPkce {
    private val random = SecureRandom()

    fun generateVerifier(): String {
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun generateState(): String {
        val bytes = ByteArray(24)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun authorizeUrl(clientId: String, state: String, challenge: String): String {
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        return "$SPOTIFY_ACCOUNTS_BASE/authorize" +
            "?response_type=code" +
            "&client_id=${enc(clientId.trim())}" +
            "&scope=${enc(SPOTIFY_SCOPES)}" +
            "&redirect_uri=${enc(SPOTIFY_REDIRECT_URI)}" +
            "&state=${enc(state)}" +
            "&code_challenge_method=S256" +
            "&code_challenge=${enc(challenge)}"
    }

    fun validClientId(raw: String): Boolean = Regex("^[a-fA-F0-9]{32}$").matches(raw.trim())
}

/**
 * Dedicated encrypted credential storage for optional Spotify OAuth 2.0 sessions.
 * Stored in `spotify_session.bin`, completely separate from `listening.json` and backups.
 */
class SpotifyAuthStore(
    private val file: File,
    private val cipher: SecretCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): SpotifySession? {
        if (!file.exists()) return null
        return try {
            val sealed = file.readBytes()
            if (sealed.isEmpty()) return null
            val plain = cipher.decrypt(sealed)
            val session = json.decodeFromString(SpotifySession.serializer(), plain.toString(Charsets.UTF_8))
            if (session.accessToken.isBlank() || session.clientId.isBlank()) {
                clear()
                null
            } else {
                session
            }
        } catch (_: Exception) {
            clear()
            null
        }
    }

    fun save(session: SpotifySession) {
        val encoded = json.encodeToString(SpotifySession.serializer(), session).toByteArray(Charsets.UTF_8)
        val sealed = cipher.encrypt(encoded)
        file.parentFile?.mkdirs()
        val pending = File(file.parentFile, "${file.name}.tmp")
        pending.writeBytes(sealed)
        try {
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(pending.toPath(), file.toPath(), REPLACE_EXISTING)
        }
    }

    fun clear() {
        runCatching { file.delete() }
        runCatching { File(file.parentFile, "${file.name}.tmp").delete() }
    }
}

/** Pure-JSON parsers for official Spotify Web API `/v1` responses. */
internal object SpotifyWebApiParser {
    private fun JsonObject.str(key: String): String? =
        (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = get(key) as? JsonArray
    private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (get(key) as? JsonPrimitive)?.longOrNull

    private fun largestImage(images: JsonArray?): String? =
        images.orEmpty()
            .mapNotNull { it as? JsonObject }
            .mapNotNull { img -> img.str("url")?.takeIf { it.startsWith("https://") }?.let { it to (img.int("width") ?: 0) } }
            .maxByOrNull { it.second }?.first

    fun parseProfile(root: JsonObject, connectedAtMs: Long): SpotifyAccountProfile? {
        val id = root.str("id") ?: return null
        val name = root.str("display_name") ?: id
        return SpotifyAccountProfile(displayName = name, userId = id, connectedAtMs = connectedAtMs)
    }

    fun parsePlaylists(root: JsonObject): Pair<List<RemotePlaylistSummary>, Boolean> {
        val items = root.arr("items").orEmpty()
        val parsed = items.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id") ?: return@mapNotNull null
            val name = obj.str("name") ?: return@mapNotNull null
            val owner = obj.obj("owner")?.str("display_name").orEmpty()
            val total = obj.obj("tracks")?.int("total")
            RemotePlaylistSummary(
                id = id,
                source = RemotePlaylistSource.Spotify,
                title = name,
                subtitle = owner,
                artwork = largestImage(obj.arr("images")),
                trackCount = total,
            )
        }
        val hasNext = root.str("next") != null
        return parsed to hasNext
    }

    fun parsePlaylistTracks(root: JsonObject): Pair<List<Track>, Boolean> {
        val items = root.arr("items").orEmpty()
        val parsed = items.mapNotNull { element ->
            val trackObj = (element as? JsonObject)?.obj("track") ?: return@mapNotNull null
            if ((trackObj["is_local"] as? JsonPrimitive)?.booleanOrNull == true) return@mapNotNull null
            val type = trackObj.str("type")
            if (type != null && type != "track") return@mapNotNull null
            val id = trackObj.str("id") ?: return@mapNotNull null
            val title = trackObj.str("name") ?: return@mapNotNull null
            val artists = trackObj.arr("artists").orEmpty()
                .mapNotNull { (it as? JsonObject)?.str("name") }
                .distinct()
                .joinToString(", ")
                .ifBlank { "Spotify" }
            val albumObj = trackObj.obj("album")
            val artwork = largestImage(albumObj?.arr("images"))
            val albumName = albumObj?.str("name")
            val durationMs = trackObj.long("duration_ms") ?: 0L
            Track(
                id = id,
                provider = SpotifyProvider.NAME,
                title = title,
                artist = Artist(artists),
                album = albumName?.let { Album(it, artwork) },
                durationMs = durationMs,
                artwork = artwork,
                availability = Availability.Stream,
                credit = Credit("https://open.spotify.com/track/$id", "via YouTube"),
            )
        }
        val hasNext = root.str("next") != null
        return parsed to hasNext
    }
}

/**
 * Official Spotify Web API OAuth 2.0 + PKCE client.
 * Requires zero bundled secret and zero private binary protocols.
 * Imported tracks retain `Spotify · via YouTube` provenance; playback still resolves through YouTube.
 */
class SpotifyConnectClient(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
) {
    suspend fun exchangeCode(
        clientId: String,
        code: String,
        verifier: String,
    ): SpotifySession {
        val tokenJson = postFormToken(
            Parameters.build {
                append("grant_type", "authorization_code")
                append("client_id", clientId.trim())
                append("code", code)
                append("redirect_uri", SPOTIFY_REDIRECT_URI)
                append("code_verifier", verifier)
            },
        )
        val accessToken = (tokenJson["access_token"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify didn’t return an access token.")
        val refreshToken = (tokenJson["refresh_token"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
        val expiresSec = (tokenJson["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600L
        val profileJson = getJson("$SPOTIFY_API_BASE/me", accessToken)
        val profile = SpotifyWebApiParser.parseProfile(profileJson, now())
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Couldn’t read Spotify profile.")
        diagnostics?.invoke("stage=spotify_oauth result=ok")
        return SpotifySession(
            clientId = clientId.trim(),
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtMs = now() + expiresSec.coerceAtLeast(60L) * 1000L,
            profile = profile,
        )
    }

    suspend fun ensureFresh(session: SpotifySession): SpotifySession {
        if (now() < session.expiresAtMs - 60_000L) return session
        val refresh = session.refreshToken
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify session expired. Please reconnect.")
        val tokenJson = postFormToken(
            Parameters.build {
                append("grant_type", "refresh_token")
                append("client_id", session.clientId)
                append("refresh_token", refresh)
            },
        )
        val accessToken = (tokenJson["access_token"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify session expired. Please reconnect.")
        val nextRefresh = (tokenJson["refresh_token"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: refresh
        val expiresSec = (tokenJson["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600L
        return session.copy(
            accessToken = accessToken,
            refreshToken = nextRefresh,
            expiresAtMs = now() + expiresSec.coerceAtLeast(60L) * 1000L,
        )
    }

    suspend fun listPlaylists(session: SpotifySession): Pair<SpotifySession, List<RemotePlaylistSummary>> {
        val active = ensureFresh(session)
        val all = LinkedHashMap<String, RemotePlaylistSummary>()
        var offset = 0
        for (pageIndex in 0 until 4) {
            val root = getJson("$SPOTIFY_API_BASE/me/playlists?limit=50&offset=$offset", active.accessToken)
            val (items, hasNext) = SpotifyWebApiParser.parsePlaylists(root)
            items.forEach { all.putIfAbsent(it.id, it) }
            if (!hasNext || items.isEmpty()) break
            offset += items.size
        }
        diagnostics?.invoke("stage=spotify_playlists count=${all.size}")
        return active to all.values.toList()
    }

    suspend fun fetchPlaylistTracks(session: SpotifySession, playlistId: String): Pair<SpotifySession, List<Track>> {
        val cleanId = playlistId.trim()
        require(Regex("^[A-Za-z0-9]{15,32}$").matches(cleanId)) { "Invalid Spotify playlist ID" }
        val active = ensureFresh(session)
        val collected = LinkedHashMap<String, Track>()
        var offset = 0
        for (pageIndex in 0 until 6) {
            if (collected.size >= PlaylistImportMerger.MAX_IMPORT_TRACKS) break
            val root = getJson("$SPOTIFY_API_BASE/playlists/$cleanId/tracks?limit=100&offset=$offset", active.accessToken)
            val (tracks, hasNext) = SpotifyWebApiParser.parsePlaylistTracks(root)
            tracks.forEach { if (collected.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) collected.putIfAbsent(it.id, it) }
            if (!hasNext) break
            offset += 100
        }
        diagnostics?.invoke("stage=spotify_playlist_tracks count=${collected.size}")
        return active to collected.values.toList()
    }

    private suspend fun postFormToken(params: Parameters): JsonObject {
        val response = try {
            http.submitForm(url = "$SPOTIFY_ACCOUNTS_BASE/api/token", formParameters = params) {
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 15_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=spotify_token http=$status")
            throw ProviderFailureException(
                failure = if (status == 400 || status == 401) StreamFailure.SignIn else httpFailure(status),
                httpStatus = status,
            )
        }
        return runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify token response was unreadable.")
    }

    private suspend fun getJson(url: String, accessToken: String): JsonObject {
        val response = try {
            http.get(url) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 15_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=spotify_api http=$status")
            throw ProviderFailureException(
                failure = if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status),
                httpStatus = status,
            )
        }
        return runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify response was unreadable.")
    }
}
