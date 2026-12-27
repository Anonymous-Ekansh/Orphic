package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.ByteArrayContent
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.io.File
import java.math.BigInteger
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Base64
import java.util.UUID

private const val CLIENT_TOKEN_ENDPOINT = "https://clienttoken.spotify.com/v1/clienttoken"
private const val LOGIN5_BASE = "https://login5.spotify.com"
private const val SPCLIENT_BASE = "https://spclient.wg.spotify.com/"
private const val PROTO_MIME = "application/x-protobuf"
private val PROTO_TYPE = ContentType.parse(PROTO_MIME)

private const val METHOD_STORED = 100
private const val METHOD_EMAIL = 111
private const val ROOTLIST_DECORATE = "revision,attributes,length,owner,capabilities,status_code"
private const val METADATA_KIND_TRACK = 10
private const val METADATA_BATCH_SIZE = 40
private const val PLAYLIST_PAGE_SIZE = 100

/**
 * Dedicated encrypted persistence for optional Spotify native login credentials.
 * Stored in `spotify_session.bin`, completely decoupled from `listening.json` backups.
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
            if (session.username.isBlank() || session.storedCredentialBase64.isBlank()) {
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
        require(session.username.isNotBlank() && session.storedCredentialBase64.isNotBlank()) {
            "Incomplete Spotify session"
        }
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

/** Parses Spotify rootlist protobuf responses into lightweight playlist summaries. */
internal object SpotifyRootlistParser {
    private fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(out)
    }

    private fun imageFromAttrs(attrs: WireDecoder?): String? {
        if (attrs == null) return null
        val sized = attrs.messages(13).firstNotNullOfOrNull { entry ->
            val raw = entry.text(2)?.trim()?.takeIf { it.isNotEmpty() } ?: return@firstNotNullOfOrNull null
            when {
                raw.startsWith("https://") -> raw
                raw.startsWith("spotify:image:") -> "https://i.scdn.co/image/${raw.removePrefix("spotify:image:").lowercase()}"
                else -> null
            }
        }
        if (sized != null) return sized
        val picture = attrs.bytes(3) ?: return null
        return if (picture.size == 20) "https://i.scdn.co/image/${hex(picture)}" else null
    }

    fun parse(bytes: ByteArray): List<RemotePlaylistSummary> {
        val root = WireDecoder(bytes)
        val contents = root.message(5) ?: return emptyList()
        val items = contents.messages(3)
        val metadata = contents.messages(4)
        val result = ArrayList<RemotePlaylistSummary>(items.size)
        items.forEachIndexed { index, item ->
            val rawUri = item.text(1)?.trim() ?: return@forEachIndexed
            val uri = when {
                rawUri.startsWith("spotify:playlist:") -> rawUri
                rawUri.contains(":playlist:") -> "spotify:playlist:${rawUri.substringAfter(":playlist:")}"
                else -> return@forEachIndexed
            }
            val id = uri.substringAfterLast(':').takeIf { Regex("^[A-Za-z0-9]{15,32}$").matches(it) }
                ?: return@forEachIndexed
            val info = metadata.getOrNull(index)
            val statusCode = info?.sint(9) ?: 0
            if (statusCode in 400..599) return@forEachIndexed
            val attrs = info?.message(2)
            val title = attrs?.text(1)?.trim()?.takeIf { it.isNotEmpty() } ?: "Playlist"
            val owner = info?.text(5)?.trim().orEmpty()
            val count = info?.int(3)
            result += RemotePlaylistSummary(
                id = id,
                source = RemotePlaylistSource.Spotify,
                title = title,
                subtitle = owner,
                artwork = imageFromAttrs(attrs),
                trackCount = count,
            )
        }
        return result
    }
}

/** Parses `spclient` playlist items and `extended-metadata` track protobuf payloads. */
internal object SpotifyTrackMetadataParser {
    private const val BASE62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    private fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        val digits = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(out)
    }

    fun canonicalTrackUri(raw: String): String? {
        val parts = raw.trim().split(':')
        if (parts.size != 3 || parts[0] != "spotify" || parts[1] != "track") return null
        val id = parts[2]
        if (id.length !in 21..22 || id.any { it !in BASE62 }) return null
        return "spotify:track:$id"
    }

    fun trackIdFromGid(gid: ByteArray?): String? {
        if (gid == null || gid.size != 16) return null
        var value = BigInteger(1, gid)
        val sixtyTwo = BigInteger.valueOf(62)
        val buf = StringBuilder(22)
        while (value.signum() != 0) {
            val (quot, rem) = value.divideAndRemainder(sixtyTwo)
            buf.append(BASE62[rem.toInt()])
            value = quot
        }
        return buf.reverse().toString().padStart(22, '0')
    }

    /** Returns ordered canonical `spotify:track:<id>` URIs and total reported length. */
    fun parsePlaylistTrackUris(bytes: ByteArray): Pair<List<String>, Int> {
        val list = WireDecoder(bytes)
        val contents = list.message(5)
        val rawItems = contents?.messages(3).orEmpty()
        val uris = rawItems.mapNotNull { row ->
            val rawUri = row.text(1) ?: return@mapNotNull null
            if (rawUri.startsWith("spotify:local:")) return@mapNotNull null
            canonicalTrackUri(rawUri)
        }
        val total = list.int(2) ?: rawItems.size
        return uris to total
    }

    fun buildMetadataRequest(uris: List<String>): ByteArray = wireMessage {
        uris.forEach { uri ->
            bytes(2, wireMessage {
                text(1, uri)
                bytes(2, wireMessage { int32(1, METADATA_KIND_TRACK) })
            })
        }
    }

    private fun largestImageUrl(album: WireDecoder): String? {
        val entries = album.message(17)?.messages(1).orEmpty() + album.messages(9)
        return entries
            .sortedByDescending { it.sint(3) ?: 0 }
            .firstNotNullOfOrNull { entry ->
                entry.bytes(1)?.takeIf { it.size == 20 }?.let { "https://i.scdn.co/image/${hex(it)}" }
            }
    }

    fun parseExtendedMetadataTracks(bytes: ByteArray): Map<String, Track> {
        val result = LinkedHashMap<String, Track>()
        val root = WireDecoder(bytes)
        root.messages(2).forEach { bucket ->
            val bucketStatus = bucket.message(1)?.int(1) ?: 0
            if (bucketStatus != 0 && bucketStatus != 200) return@forEach
            bucket.messages(3).forEach entry@{ item ->
                val status = item.message(1)?.int(1) ?: 0
                if (status != 0 && status != 200) return@entry
                val uri = item.text(2)?.let(::canonicalTrackUri) ?: return@entry
                val payload = item.message(3)?.bytes(2) ?: return@entry
                decodeTrack(payload)?.let { result[uri] = it }
            }
        }
        return result
    }

    internal fun decodeTrack(payload: ByteArray): Track? {
        val msg = WireDecoder(payload)
        val id = trackIdFromGid(msg.bytes(1)) ?: return null
        val title = msg.text(2)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val albumMsg = msg.message(3)
        val albumName = albumMsg?.text(2)?.trim()?.takeIf { it.isNotEmpty() }
        val artwork = albumMsg?.let(::largestImageUrl)
        val artists = msg.messages(4)
            .mapNotNull { it.text(2)?.trim()?.takeIf { name -> name.isNotEmpty() } }
            .distinct()
            .joinToString(", ")
            .ifBlank { "Spotify" }
        val durationMs = (msg.sint(7) ?: 0).coerceAtLeast(0).toLong()
        return Track(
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
}

/**
 * Native Spotify email one-time-code authentication & `spclient` playlist library client.
 *
 * Uses `clienttoken`, `login5`, `spclient` rootlist, `playlist/v2/playlist`, and
 * `extended-metadata` with matching Android identity headers so public and private
 * playlists import reliably without hitting Web API `v1` rate limits or Pathfinder 403s.
 * Never logs emails, OTP codes, credentials, tokens, or raw payloads.
 */
class SpotifyConnectClient(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
    private val deviceProfile: SpotifyDeviceProfile = SpotifyDeviceProfile(),
) {
    @Volatile private var cachedClientToken: Pair<String, Long>? = null

    private fun decodeHex(text: String): ByteArray? {
        if (text.length % 2 != 0 || text.any { it.digitToIntOrNull(16) == null }) return null
        return ByteArray(text.length / 2) { i ->
            (text[i * 2].digitToInt(16) * 16 + text[i * 2 + 1].digitToInt(16)).toByte()
        }
    }

    private fun encodeHexUpper(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        val digits = "0123456789ABCDEF"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = digits[v ushr 4]
            out[i * 2 + 1] = digits[v and 0x0F]
        }
        return String(out)
    }

    private suspend fun clientToken(deviceId: String): String {
        cachedClientToken?.takeIf { now() < it.second }?.let { return it.first }
        var body = wireMessage {
            int32(1, 1) // CLIENT_DATA
            bytes(2, wireMessage {
                text(1, SpotifyDeviceProfile.SPOTIFY_ANDROID_VERSION)
                text(2, SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
                bytes(3, wireMessage {
                    bytes(1, wireMessage { bytes(1, deviceProfile.encode()) })
                    text(2, deviceId)
                })
            })
        }
        for (round in 0 until 3) {
            val raw = postProto(CLIENT_TOKEN_ENDPOINT, body, clientToken = null, stage = "spotify_client_token")
            val msg = WireDecoder(raw)
            msg.message(2)?.let { grant ->
                val token = grant.text(1)?.takeIf { it.isNotBlank() && it.all { ch -> ch in '!'..'~' } }
                    ?: throw ProviderFailureException(StreamFailure.Busy, "Invalid Spotify client token.")
                val ttlSec = listOfNotNull(grant.int(2), grant.int(3)?.takeIf { it > 0 }).minOrNull() ?: 3600
                val expiry = now() + ttlSec * 1000L - minOf(30_000L, ttlSec * 100L)
                cachedClientToken = token to expiry
                return token
            }
            val challenges = msg.message(3)
                ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify didn’t issue a verification challenge.")
            val state = challenges.text(1)?.takeIf { it.isNotBlank() }
                ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify verification state missing.")
            val answers = challenges.messages(2).map { ch ->
                val type = ch.int(1)
                val hc = ch.message(4)?.takeIf { type == 3 }
                    ?: throw ProviderFailureException(StreamFailure.Unsupported, "Unsupported Spotify verification step.")
                val bits = hc.int(1) ?: 0
                val prefixHex = hc.text(2) ?: throw ProviderFailureException(StreamFailure.Busy)
                val prefix = decodeHex(prefixHex) ?: throw ProviderFailureException(StreamFailure.Busy)
                val answer = ProofOfWork.solve(ByteArray(0), prefix, bits)
                wireMessage {
                    int32(1, 3)
                    bytes(4, wireMessage { text(1, encodeHexUpper(answer)) })
                }
            }
            if (answers.isEmpty()) throw ProviderFailureException(StreamFailure.Busy)
            body = wireMessage {
                int32(1, 2) // CHALLENGE_ANSWERS
                bytes(3, wireMessage {
                    text(1, state)
                    answers.forEach { bytes(2, it) }
                })
            }
        }
        throw ProviderFailureException(StreamFailure.Busy, "Spotify verification took too many rounds.")
    }

    /**
     * Authenticates a Spotify account via email one-time code (`login5/v4/login`).
     * Suspends on [onCodeRequested] with the expected code length while waiting for user input.
     */
    suspend fun signInWithEmail(
        email: String,
        onCodeRequested: suspend (codeLength: Int) -> String,
    ): SpotifySession {
        val cleanEmail = email.trim()
        require(cleanEmail.contains('@') && cleanEmail.contains('.')) { "Enter a valid email address." }
        val deviceId = UUID.randomUUID().toString()
        val cToken = clientToken(deviceId)
        val credential = wireMessage { text(1, cleanEmail) }
        val grant = try {
            runLogin5(
                version = 4,
                clientToken = cToken,
                deviceId = deviceId,
                method = METHOD_EMAIL,
                credentialBytes = credential,
                flowId = UUID.randomUUID().toString(),
                onCodeRequested = onCodeRequested,
            )
        } finally {
            credential.fill(0)
        }
        val displayName = fetchDisplayName(grant.username, grant.accessToken, cToken) ?: grant.username
        val storedB64 = Base64.getEncoder().encodeToString(
            grant.credentialBytes ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify didn’t return a reusable session."),
        )
        diagnostics?.invoke("stage=spotify_login result=ok")
        return SpotifySession(
            username = grant.username,
            storedCredentialBase64 = storedB64,
            accessToken = grant.accessToken,
            expiresAtMs = grant.expiresAtMs,
            deviceId = deviceId,
            profile = SpotifyAccountProfile(displayName = displayName, userId = grant.username, connectedAtMs = now()),
        )
    }

    suspend fun ensureFresh(session: SpotifySession): SpotifySession {
        if (now() < session.expiresAtMs - 60_000L) return session
        val cToken = clientToken(session.deviceId)
        val rawCred = runCatching { Base64.getDecoder().decode(session.storedCredentialBase64) }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify session invalid. Please sign in again.")
        val credMsg = wireMessage {
            text(1, session.username)
            bytes(2, rawCred)
        }
        val grant = try {
            runLogin5(
                version = 3,
                clientToken = cToken,
                deviceId = session.deviceId,
                method = METHOD_STORED,
                credentialBytes = credMsg,
                flowId = null,
                onCodeRequested = {
                    throw ProviderFailureException(StreamFailure.SignIn, "Spotify session expired. Please sign in again.")
                },
            )
        } finally {
            credMsg.fill(0)
            rawCred.fill(0)
        }
        val nextCred = grant.credentialBytes?.let { Base64.getEncoder().encodeToString(it) } ?: session.storedCredentialBase64
        return session.copy(
            username = grant.username,
            storedCredentialBase64 = nextCred,
            accessToken = grant.accessToken,
            expiresAtMs = grant.expiresAtMs,
        )
    }

    private data class LoginGrant(
        val username: String,
        val accessToken: String,
        val expiresAtMs: Long,
        val credentialBytes: ByteArray?,
    )

    private suspend fun runLogin5(
        version: Int,
        clientToken: String,
        deviceId: String,
        method: Int,
        credentialBytes: ByteArray,
        flowId: String?,
        onCodeRequested: suspend (Int) -> String,
    ): LoginGrant {
        var context: ByteArray? = null
        var solutions = emptyList<ByteArray>()
        var submittedCode = false

        for (round in 0 until 4) {
            val body = wireMessage {
                bytes(1, wireMessage {
                    text(1, SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
                    text(2, deviceId)
                })
                context?.let { bytes(2, it) }
                if (solutions.isNotEmpty()) {
                    bytes(3, wireMessage { solutions.forEach { bytes(1, it) } })
                }
                if (version == 4 && flowId != null) text(6, flowId)
                bytes(method, credentialBytes)
            }
            val raw = try {
                postProto("$LOGIN5_BASE/v$version/login", body, clientToken = clientToken, stage = "spotify_login5")
            } finally {
                body.fill(0)
            }
            val msg = WireDecoder(raw)
            msg.message(1)?.let { ok ->
                val user = ok.text(1)?.takeIf { it.isNotBlank() }
                    ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify response missing username.")
                val token = ok.text(2)?.takeIf { it.isNotBlank() && it.all { ch -> ch in '!'..'~' } }
                    ?: throw ProviderFailureException(StreamFailure.SignIn, "Spotify response missing access token.")
                val expiresSec = ok.int(4)?.takeIf { it > 0 } ?: 3600
                val expiry = now() + expiresSec * 1000L - minOf(30_000L, expiresSec * 100L)
                return LoginGrant(user, token, expiry, ok.bytes(3)?.takeIf { it.isNotEmpty() })
            }
            msg.int(2)?.let { errCode ->
                diagnostics?.invoke("stage=spotify_login5 error_code=$errCode")
                val message = when (errCode) {
                    1 -> if (submittedCode) "Invalid or expired verification code." else "Email sign-in was declined."
                    5 -> "No Spotify account found for this email."
                    6, 8 -> "Too many login attempts. Please wait and try again."
                    else -> "Spotify sign-in failed (code $errCode)."
                }
                val failure = if (errCode == 6 || errCode == 8) StreamFailure.Busy else StreamFailure.SignIn
                throw ProviderFailureException(failure, message)
            }
            val nextContext = msg.bytes(5)
                ?: throw ProviderFailureException(StreamFailure.Busy, "Spotify login response missing context.")
            val challenges = msg.message(3)?.messages(1).orEmpty()
            if (challenges.isEmpty() || challenges.size > 4) {
                throw ProviderFailureException(StreamFailure.Busy, "Unexpected Spotify challenge count.")
            }
            context = nextContext
            solutions = challenges.map { ch ->
                val hc = ch.message(1)
                if (hc != null) {
                    val prefix = hc.bytes(1) ?: throw ProviderFailureException(StreamFailure.Busy)
                    val bits = hc.int(2) ?: 0
                    val startedNs = System.nanoTime()
                    val suffix = ProofOfWork.solve(nextContext, prefix, bits)
                    val elapsedNs = System.nanoTime() - startedNs
                    wireMessage {
                        bytes(1, wireMessage {
                            bytes(1, suffix)
                            bytes(2, wireMessage {
                                int64(1, elapsedNs / 1_000_000_000L)
                                int32(2, (elapsedNs % 1_000_000_000L).toInt())
                            })
                        })
                    }
                } else {
                    val codeCh = ch.message(2)
                        ?: throw ProviderFailureException(StreamFailure.Unsupported, "Spotify asked for an unsupported verification step.")
                    val length = codeCh.int(2)?.takeIf { it in 1..12 } ?: 6
                    val code = onCodeRequested(length).trim()
                    submittedCode = true
                    wireMessage { bytes(2, wireMessage { text(1, code) }) }
                }
            }
        }
        throw ProviderFailureException(StreamFailure.Busy, "Spotify sign-in exceeded challenge limit.")
    }

    private suspend fun fetchDisplayName(username: String, accessToken: String, cToken: String): String? = try {
        val enc = URLEncoder.encode(username, "UTF-8")
        val response = http.get("${SPCLIENT_BASE}user-profile-view/v3/profile/$enc?playlist_limit=0&artist_limit=0") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("client-token", cToken)
            header(HttpHeaders.UserAgent, deviceProfile.userAgent)
            header("App-Platform", SpotifyDeviceProfile.SPOTIFY_ANDROID_PLATFORM)
            header("Spotify-App-Version", SpotifyDeviceProfile.SPOTIFY_ANDROID_VERSION)
            header("X-Client-Id", SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
            header(HttpHeaders.Accept, "application/json")
            timeout { connectTimeoutMillis = 8_000; requestTimeoutMillis = 12_000 }
        }
        if (response.status.value !in 200..299) null
        else {
            val obj = Json.parseToJsonElement(response.bodyAsText()) as? JsonObject
            listOf("display_name", "displayName", "name").firstNotNullOfOrNull { key ->
                (obj?.get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    suspend fun listPlaylists(session: SpotifySession): Pair<SpotifySession, List<RemotePlaylistSummary>> {
        val active = ensureFresh(session)
        val cToken = clientToken(active.deviceId)
        val encUser = URLEncoder.encode(active.username, "UTF-8")
        val url = "${SPCLIENT_BASE}playlist/v2/user/$encUser/rootlist?decorate=$ROOTLIST_DECORATE&from=0&length=300"
        val response = try {
            http.get(url) {
                header(HttpHeaders.Authorization, "Bearer ${active.accessToken}")
                header("client-token", cToken)
                header(HttpHeaders.UserAgent, deviceProfile.userAgent)
                header("App-Platform", SpotifyDeviceProfile.SPOTIFY_ANDROID_PLATFORM)
                header("Spotify-App-Version", SpotifyDeviceProfile.SPOTIFY_ANDROID_VERSION)
                header("X-Client-Id", SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
                header("x-accept-list-items", "audio-track")
                header(HttpHeaders.Accept, PROTO_MIME)
                timeout { connectTimeoutMillis = 8_000; requestTimeoutMillis = 15_000 }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=spotify_rootlist http=$status")
            throw ProviderFailureException(if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status), httpStatus = status)
        }
        val parsed = SpotifyRootlistParser.parse(response.readRawBytes())
        diagnostics?.invoke("stage=spotify_rootlist count=${parsed.size}")
        return active to parsed
    }

    /** Loads tracks for a public or private playlist using `spclient` + `extended-metadata`. */
    suspend fun fetchPlaylistTracks(session: SpotifySession, playlistId: String): Pair<SpotifySession, List<Track>> {
        val cleanId = playlistId.trim()
        require(Regex("^[A-Za-z0-9]{15,32}$").matches(cleanId)) { "Invalid Spotify playlist ID" }
        val active = ensureFresh(session)
        val cToken = clientToken(active.deviceId)

        val orderedUris = LinkedHashSet<String>()
        var offset = 0
        for (pageIndex in 0 until 6) {
            if (orderedUris.size >= PlaylistImportMerger.MAX_IMPORT_TRACKS) break
            val url = "${SPCLIENT_BASE}playlist/v2/playlist/$cleanId" +
                "?decorate=$ROOTLIST_DECORATE&from=$offset&length=$PLAYLIST_PAGE_SIZE"
            val response = try {
                http.get(url) {
                    header(HttpHeaders.Authorization, "Bearer ${active.accessToken}")
                    header("client-token", cToken)
                    header(HttpHeaders.UserAgent, deviceProfile.userAgent)
                    header("App-Platform", SpotifyDeviceProfile.SPOTIFY_ANDROID_PLATFORM)
                    header("Spotify-App-Version", SpotifyDeviceProfile.SPOTIFY_ANDROID_VERSION)
                    header("X-Client-Id", SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
                    header("x-accept-list-items", "audio-track")
                    header(HttpHeaders.Accept, PROTO_MIME)
                    timeout { connectTimeoutMillis = 8_000; requestTimeoutMillis = 15_000 }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                throw ProviderFailureException(classifyFailure(error))
            }
            val status = response.status.value
            if (status !in 200..299) {
                diagnostics?.invoke("stage=spotify_playlist_proto http=$status")
                throw ProviderFailureException(if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status), httpStatus = status)
            }
            val rawBytes = response.readRawBytes()
            val rawCount = WireDecoder(rawBytes).message(5)?.messages(3)?.size ?: 0
            val (uris, total) = SpotifyTrackMetadataParser.parsePlaylistTrackUris(rawBytes)
            uris.forEach { if (orderedUris.size < PlaylistImportMerger.MAX_IMPORT_TRACKS) orderedUris.add(it) }
            offset += rawCount
            if (rawCount == 0 || offset >= total) break
        }

        if (orderedUris.isEmpty()) {
            diagnostics?.invoke("stage=spotify_playlist_tracks count=0")
            return active to emptyList()
        }

        val hydrated = HashMap<String, Track>(orderedUris.size)
        orderedUris.chunked(METADATA_BATCH_SIZE).forEach { batch ->
            val requestBody = SpotifyTrackMetadataParser.buildMetadataRequest(batch)
            val response = try {
                http.post("${SPCLIENT_BASE}extended-metadata/v0/extended-metadata") {
                    header(HttpHeaders.Authorization, "Bearer ${active.accessToken}")
                    header("client-token", cToken)
                    header(HttpHeaders.UserAgent, deviceProfile.userAgent)
                    header("App-Platform", SpotifyDeviceProfile.SPOTIFY_ANDROID_PLATFORM)
                    header("Spotify-App-Version", SpotifyDeviceProfile.SPOTIFY_ANDROID_VERSION)
                    header("X-Client-Id", SpotifyDeviceProfile.SPOTIFY_ANDROID_CLIENT_ID)
                    header(HttpHeaders.Accept, PROTO_MIME)
                    setBody(ByteArrayContent(requestBody, PROTO_TYPE))
                    timeout { connectTimeoutMillis = 8_000; requestTimeoutMillis = 15_000 }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                throw ProviderFailureException(classifyFailure(error))
            }
            val status = response.status.value
            if (status !in 200..299) {
                diagnostics?.invoke("stage=spotify_metadata http=$status")
                throw ProviderFailureException(if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status), httpStatus = status)
            }
            hydrated.putAll(SpotifyTrackMetadataParser.parseExtendedMetadataTracks(response.readRawBytes()))
        }

        val tracks = orderedUris.mapNotNull { hydrated[it] }
        diagnostics?.invoke("stage=spotify_playlist_tracks count=${tracks.size}")
        return active to tracks
    }

    private suspend fun postProto(url: String, body: ByteArray, clientToken: String?, stage: String): ByteArray {
        val response = try {
            http.post(url) {
                header(HttpHeaders.UserAgent, deviceProfile.userAgent)
                header(HttpHeaders.Accept, PROTO_MIME)
                if (clientToken != null) header("client-token", clientToken)
                setBody(ByteArrayContent(body, PROTO_TYPE))
                timeout { connectTimeoutMillis = 10_000; requestTimeoutMillis = 15_000 }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=$stage http=$status")
            throw ProviderFailureException(
                failure = if (status == 401 || status == 403) StreamFailure.SignIn else httpFailure(status),
                httpStatus = status,
            )
        }
        return response.readRawBytes()
    }
}
