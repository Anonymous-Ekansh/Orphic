package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

private const val SPOTIFY_API_BASE = "https://api.spotify.com/v1"
private const val SPOTIFY_WEB_ORIGIN = "https://open.spotify.com"

/**
 * Dedicated encrypted credential storage for optional Spotify web-player sessions.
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
            if (session.spDcCookie.isBlank() || session.accessToken.isBlank()) {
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
        require(session.spDcCookie.isNotBlank()) { "Missing Spotify session cookie" }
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

/** Pure-JSON parsers for Spotify Web API `/v1` responses. */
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

sealed interface SpotifyVerificationResult {
    data class Verified(val session: SpotifySession) : SpotifyVerificationResult
    data class Rejected(val message: String) : SpotifyVerificationResult
}

/**
 * Direct cookie-based Spotify web-player session client — mirrors Orphic's YouTube Music flow.
 *
 * Exchanges an encrypted `sp_dc` cookie captured from an isolated WebView login for a short-lived
 * user-scoped Bearer token using the existing [SpotifyTotp] nuance check, verifies the active account
 * via `/v1/me`, and never logs cookies, tokens, Authorization headers, or raw JSON responses.
 */
class SpotifyConnectClient(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
    private val totpProvider: (suspend () -> Pair<Int, String>)? = null,
) {
    @Volatile private var cachedNuance: Pair<Int, String>? = null

    private suspend fun nuance(): Pair<Int, String> {
        totpProvider?.let { return it() }
        cachedNuance?.let { return it }
        val response = try {
            http.get(SPOTIFY_NUANCE_URL) {
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 12_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        val array = runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonArray }.getOrNull()
        val best = array.orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val version = (obj["v"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: return@mapNotNull null
            val secret = (obj["s"] as? JsonPrimitive)?.contentOrNull?.trim() ?: return@mapNotNull null
            if (version > 0 && SpotifyTotp.validSecret(secret)) version to secret else null
        }.maxByOrNull { it.first }
            ?: throw ProviderFailureException(StreamFailure.Busy, "Couldn’t prepare Spotify sign-in right now.")
        cachedNuance = best
        return best
    }

    private suspend fun fetchServerTimeSec(): Long = try {
        val response = http.get(SPOTIFY_SERVER_TIME_URL) {
            header(HttpHeaders.Accept, "application/json")
            header(HttpHeaders.UserAgent, SPOTIFY_WEB_USER_AGENT)
            timeout {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 10_000
            }
        }
        val obj = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
        (obj?.get("serverTime") as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: (now() / 1000L)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        now() / 1000L
    }

    private suspend fun mintUserToken(spDcValue: String): Pair<String, Long> {
        val (version, secret) = nuance()
        val code = SpotifyTotp.code(secret, fetchServerTimeSec())
        val url = "$SPOTIFY_TOKEN_URL?reason=init&productType=web-player" +
            "&totp=$code&totpServer=$code&totpVer=$version"
        val response = try {
            http.get(url) {
                header(HttpHeaders.Accept, "application/json, text/plain, */*")
                header(HttpHeaders.UserAgent, SPOTIFY_WEB_USER_AGENT)
                header("Origin", SPOTIFY_WEB_ORIGIN)
                header("Referer", "$SPOTIFY_WEB_ORIGIN/")
                header("Cookie", SpotifyCookieTools.formatSpDcHeader(spDcValue))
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
            diagnostics?.invoke("stage=spotify_web_token http=$status")
            throw ProviderFailureException(
                failure = if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status),
                httpStatus = status,
            )
        }
        val obj = runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify returned an unreadable sign-in response.")
        // Reject anonymous tokens so a half-completed sign-in is never stored as an account session.
        if ((obj["isAnonymous"] as? JsonPrimitive)?.booleanOrNull == true) {
            diagnostics?.invoke("stage=spotify_web_token result=anonymous")
            throw ProviderFailureException(StreamFailure.SignIn, "Spotify sign-in didn’t finish. Please try again.")
        }
        val token = (obj["accessToken"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify didn’t issue a session token.")
        val expiresAtMs = (obj["accessTokenExpirationTimestampMs"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
            ?: (now() + 30 * 60_000L)
        return token to expiresAtMs
    }

    /** Exchanges a captured `sp_dc` cookie for a user token and verifies the active Spotify profile. */
    suspend fun verifySession(rawCookieOrSpDc: String): SpotifyVerificationResult {
        val spDc = if (rawCookieOrSpDc.contains('=')) {
            SpotifyCookieTools.extractSpDc(listOf(rawCookieOrSpDc))
        } else {
            rawCookieOrSpDc.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        }
        if (spDc == null) {
            return SpotifyVerificationResult.Rejected("Sign-in didn’t finish. Please try again.")
        }
        return try {
            val (accessToken, expiresAtMs) = mintUserToken(spDc)
            val profileJson = getJson("$SPOTIFY_API_BASE/me", accessToken)
            val profile = SpotifyWebApiParser.parseProfile(profileJson, now())
                ?: return SpotifyVerificationResult.Rejected("Signed in, but couldn’t read your Spotify profile.")
            diagnostics?.invoke("stage=spotify_verify result=ok")
            SpotifyVerificationResult.Verified(
                SpotifySession(
                    spDcCookie = spDc,
                    accessToken = accessToken,
                    expiresAtMs = expiresAtMs,
                    profile = profile,
                ),
            )
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: ProviderFailureException) {
            SpotifyVerificationResult.Rejected(error.message ?: "Couldn’t verify your Spotify account.")
        } catch (_: Exception) {
            diagnostics?.invoke("stage=spotify_verify error=unexpected")
            SpotifyVerificationResult.Rejected("Couldn’t verify your Spotify account.")
        }
    }

    suspend fun ensureFresh(session: SpotifySession): SpotifySession {
        if (now() < session.expiresAtMs - 60_000L) return session
        val (accessToken, expiresAtMs) = mintUserToken(session.spDcCookie)
        return session.copy(accessToken = accessToken, expiresAtMs = expiresAtMs)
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

    private suspend fun getJson(url: String, accessToken: String): JsonObject {
        val response = try {
            http.get(url) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.Accept, "application/json")
                header(HttpHeaders.UserAgent, SPOTIFY_WEB_USER_AGENT)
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
