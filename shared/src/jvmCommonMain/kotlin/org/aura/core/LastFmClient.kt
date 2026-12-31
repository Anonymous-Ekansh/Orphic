package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.http.Parameters
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import io.ktor.client.statement.bodyAsText
import java.io.File
import java.security.MessageDigest

/** User-provided Last.fm API credentials (never bundled or hardcoded in Orphic). */
@Serializable
data class LastFmCredentials(
    val apiKey: String,
    val apiSecret: String,
    val sessionKey: String,
) {
    val isValid: Boolean get() = apiKey.isNotBlank() && apiSecret.isNotBlank() && sessionKey.isNotBlank()
}

/** Stores optional user-supplied Last.fm credentials separately from backups via Keystore encryption. */
class LastFmAuthStore(
    private val file: File,
    private val cipher: SecretCipher,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): LastFmCredentials? {
        if (!file.exists()) return null
        return try {
            val plain = cipher.decrypt(file.readBytes())
            json.decodeFromString(LastFmCredentials.serializer(), plain.decodeToString())
                .takeIf(LastFmCredentials::isValid)
        } catch (_: Exception) {
            clear()
            null
        }
    }

    fun save(creds: LastFmCredentials) {
        val encoded = json.encodeToString(LastFmCredentials.serializer(), creds).encodeToByteArray()
        writeAtomic(file, cipher.encrypt(encoded))
    }

    fun clear() {
        runCatching { file.delete() }
        runCatching { File(file.parentFile, "${file.name}.tmp").delete() }
    }
}

/** Minimal Last.fm scrobbling client following the official MD5 `api_sig` spec. */
class LastFmClient(private val http: HttpClient) {
    suspend fun validate(creds: LastFmCredentials): Boolean = creds.isValid && post(
        mapOf("method" to "user.getInfo", "sk" to creds.sessionKey, "api_key" to creds.apiKey), creds.apiSecret,
    )

    suspend fun updateNowPlaying(creds: LastFmCredentials, track: Track): Boolean {
        if (!creds.isValid || track.title.isBlank() || track.artist.name.isBlank()) return false
        val params = buildMap {
            put("method", "track.updateNowPlaying")
            put("api_key", creds.apiKey.trim())
            put("sk", creds.sessionKey.trim())
            put("artist", track.artist.name.trim())
            put("track", track.title.trim())
            track.album?.title?.trim()?.takeIf(String::isNotBlank)?.let { put("album", it) }
            if (track.durationMs > 0L) put("duration", (track.durationMs / 1000L).toString())
        }
        return post(params, creds.apiSecret.trim())
    }

    suspend fun scrobble(creds: LastFmCredentials, track: Track, timestampSec: Long): Boolean {
        if (!creds.isValid || timestampSec <= 0L || track.title.isBlank() || track.artist.name.isBlank()) return false
        val params = buildMap {
            put("method", "track.scrobble")
            put("api_key", creds.apiKey.trim())
            put("sk", creds.sessionKey.trim())
            put("artist", track.artist.name.trim())
            put("track", track.title.trim())
            put("timestamp", timestampSec.toString())
            track.album?.title?.trim()?.takeIf(String::isNotBlank)?.let { put("album", it) }
            if (track.durationMs > 0L) put("duration", (track.durationMs / 1000L).toString())
        }
        return post(params, creds.apiSecret.trim())
    }

    private suspend fun post(params: Map<String, String>, secret: String): Boolean = runCatching {
        val sig = apiSignature(params, secret)
        val response = http.submitForm(
            url = ENDPOINT,
            formParameters = Parameters.build {
                params.forEach { (k, v) -> append(k, v) }
                append("api_sig", sig)
                append("format", "json")
            },
        )
        if (!response.status.isSuccess()) return false
        val result = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        if ("error" in result) return false
        when (params["method"]) {
            "user.getInfo" -> !result["user"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.isNullOrBlank()
            "track.scrobble" -> result["scrobbles"]?.jsonObject?.get("@attr")?.jsonObject
                ?.get("accepted")?.jsonPrimitive?.intOrNull == 1
            else -> result["nowplaying"]?.jsonObject?.get("ignoredMessage")?.jsonObject
                ?.get("code")?.jsonPrimitive?.intOrNull == 0
        }
    }.getOrElse {
        if (it is kotlinx.coroutines.CancellationException) throw it
        false
    }

    companion object {
        const val ENDPOINT = "https://ws.audioscrobbler.com/2.0/"

        fun apiSignature(params: Map<String, String>, secret: String): String {
            val payload = params.entries
                .filter { it.key != "format" && it.key != "callback" }
                .sortedBy { it.key }
                .joinToString("") { "${it.key}${it.value}" } + secret
            val digest = MessageDigest.getInstance("MD5").digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
