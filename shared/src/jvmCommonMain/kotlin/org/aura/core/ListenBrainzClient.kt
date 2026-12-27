package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

@Serializable
data class ScrobbleSession(
    val username: String,
    val token: String,
)

/** Stores the optional ListenBrainz user token separately from listening.json via encrypted storage. */
class ScrobbleAuthStore(
    private val file: File,
    private val cipher: SecretCipher,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): ScrobbleSession? = runCatching {
        if (!file.exists()) return null
        val plain = cipher.decrypt(file.readBytes())
        json.decodeFromString(ScrobbleSession.serializer(), plain.decodeToString())
    }.getOrNull()

    fun save(session: ScrobbleSession) {
        file.parentFile?.mkdirs()
        val encoded = json.encodeToString(ScrobbleSession.serializer(), session).encodeToByteArray()
        val encrypted = cipher.encrypt(encoded)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(encrypted)
        if (!tmp.renameTo(file)) {
            file.writeBytes(encrypted)
            tmp.delete()
        }
    }

    fun clear() {
        runCatching { file.delete() }
    }
}

/**
 * Minimal opt-in ListenBrainz client (`api.listenbrainz.org`).
 * Never called unless the user supplies a token and explicitly enables scrobbling.
 */
class ListenBrainzClient(
    private val http: HttpClient,
    private val baseUrl: String = "https://api.listenbrainz.org",
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun validateToken(token: String): Result<String> = runCatching {
        val clean = token.trim()
        require(clean.length >= 8) { "Enter a valid ListenBrainz user token." }
        val res = http.get("$baseUrl/1/validate-token") {
            header(HttpHeaders.Authorization, "Token $clean")
        }
        if (res.status != HttpStatusCode.OK) error("ListenBrainz returned HTTP ${res.status.value}.")
        val root = json.parseToJsonElement(res.bodyAsText()).jsonObject
        val valid = root["valid"]?.jsonPrimitive?.booleanOrNull == true
        if (!valid) error("ListenBrainz rejected that token.")
        root["user_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "Connected"
    }

    suspend fun submitNowPlaying(token: String, track: Track): Boolean =
        submit(token, ListenSubmitPayload("playing_now", listOf(trackPayload(track, null))))

    suspend fun submitListen(token: String, track: Track, listenedAtEpochSec: Long): Boolean =
        submit(token, ListenSubmitPayload("single", listOf(trackPayload(track, listenedAtEpochSec))))

    private fun trackPayload(track: Track, listenedAtSec: Long?) = ListenEntry(
        listened_at = listenedAtSec,
        track_metadata = ListenMetadata(
            artist_name = track.artist.name,
            track_name = track.title,
            release_name = track.album?.title,
            additional_info = ListenAdditionalInfo(
                duration_ms = track.durationMs.takeIf { it > 0L },
                media_player = "Orphic",
            ),
        ),
    )

    private suspend fun submit(token: String, payload: ListenSubmitPayload): Boolean = runCatching {
        val res = http.post("$baseUrl/1/submit-listens") {
            header(HttpHeaders.Authorization, "Token ${token.trim()}")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(ListenSubmitPayload.serializer(), payload))
        }
        res.status.value in 200..299
    }.getOrDefault(false)
}

@Serializable
private data class ListenSubmitPayload(
    val listen_type: String,
    val payload: List<ListenEntry>,
)

@Serializable
private data class ListenEntry(
    val listened_at: Long? = null,
    val track_metadata: ListenMetadata,
)

@Serializable
private data class ListenMetadata(
    val artist_name: String,
    val track_name: String,
    val release_name: String? = null,
    val additional_info: ListenAdditionalInfo? = null,
)

@Serializable
private data class ListenAdditionalInfo(
    val duration_ms: Long? = null,
    val media_player: String? = null,
)
