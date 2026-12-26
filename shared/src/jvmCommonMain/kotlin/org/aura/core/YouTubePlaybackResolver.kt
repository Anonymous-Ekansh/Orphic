package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager

/** A validated audio stream URL with the request headers of the client that issued it. */
data class ResolvedStream(
    val url: String,
    val headers: Map<String, String>,
    val expiresAtMs: Long,
    val itag: Int,
    val client: String,
) {
    override fun toString() = "ResolvedStream(itag=$itag)"
}

/**
 * Resolves full-length audio through YouTube's InnerTube player, using a fresh visitor
 * session, a client fallback ladder and a Range probe before a URL is handed to Media3.
 * NewPipeExtractor is used only to decipher signed/n-throttled URLs when needed.
 */
class YouTubePlaybackResolver(
    private val http: HttpClient,
    private val session: InnerTubeSession,
    private val now: () -> Long,
) {
    suspend fun resolve(videoId: String): ResolvedStream {
        val visitor = session.visitorData()
        var signatureTimestamp: Int? = null
        // Only an affirmative player response with unusable format data permits fallback.
        // A refusal, challenge, missing recording or transport error ends this attempt.
        for (client in listOf(YtClients.VISIONOS) + YtClients.FALLBACK) {
            if (client.useSignatureTimestamp && signatureTimestamp == null) {
                signatureTimestamp = YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
            }
            val response = session.player(videoId, client, visitor, signatureTimestamp)
            val (status, reason) = InnerTubeJson.playabilityStatus(response)
            InnerTubeJson.classifyPlayability(status, reason)?.let { throw ProviderFailureException(it) }
            val returnedId = (response["videoDetails"] as? JsonObject)?.let { InnerTubeJson.str(it, "videoId") }
            if (returnedId != null && returnedId != videoId) throw ProviderFailureException(StreamFailure.Missing)
            val formats = InnerTubeJson.audioFormats(response)
            if (formats.isEmpty()) throw ProviderFailureException(StreamFailure.NoAudio)
            val headers = client.mediaHeaders()
            for (format in formats) {
                val url = formatUrl(videoId, format, client) ?: continue
                if (!url.startsWith("https://")) continue
                val expiry = expiryAt(response, url)
                if (expiry <= now() + 5_000L) continue
                probe(url, headers)
                return ResolvedStream(url, headers, expiry, format.itag, "${client.name}@${client.version}")
            }
        }
        throw ProviderFailureException(StreamFailure.NoAudio)
    }

    private fun formatUrl(videoId: String, format: InnerTubeJson.AudioFormat, client: YtClient): String? {
        val direct = format.url
        if (direct != null) {
            val patched = patchClientVersion(direct, client.version)
            if (!Regex("[?&]n=[^&]+").containsMatchIn(patched)) return patched
            return runCatching {
                YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, patched)
            }.getOrDefault(patched)
        }
        val cipher = format.cipher ?: return null
        return runCatching {
            val params = decodeQueryString(cipher)
            val rawUrl = params["url"] ?: error("No url in cipher")
            val signature = params["s"] ?: error("No signature in cipher")
            val paramName = params["sp"]?.takeIf { it.isNotBlank() } ?: "signature"
            val deobfuscated = YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, signature)
            val withSignature = patchClientVersion(rawUrl, client.version)
                .let { appendQueryParameter(it, paramName, deobfuscated) }
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, withSignature)
        }.getOrNull()
    }

    private fun expiryAt(root: JsonObject, url: String): Long {
        val fromUrl = Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)
        val fromApi = InnerTubeJson.expiresInSeconds(root)?.let { now() + it * 1000L }
        val expiry = listOfNotNull(fromUrl, fromApi).minOrNull() ?: (now() + 30 * 60_000L)
        return expiry - 60_000L
    }

    private suspend fun probe(url: String, headers: Map<String, String>) {
        try {
            http.prepareGet(url) {
                headers.forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Range, "bytes=0-1")
                timeout {
                    connectTimeoutMillis = 4_000
                    requestTimeoutMillis = 6_000
                    socketTimeoutMillis = 4_000
                }
            }.execute { response ->
                val code = response.status.value
                if (code != 200 && code != 206) throw ProviderFailureException(httpFailure(code))
                val type = response.headers[HttpHeaders.ContentType].orEmpty().lowercase()
                if (!type.startsWith("audio/") && type.substringBefore(';') != "application/octet-stream") {
                    throw ProviderFailureException(StreamFailure.NoAudio)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
    }
}
