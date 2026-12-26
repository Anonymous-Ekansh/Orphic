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
)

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
        var visitor = session.visitorData()
        var refreshed = false
        var signatureTimestamp: Int? = null
        var explicitFailure: StreamFailure? = null
        var loginSeen = false
        var botSeen = false
        var noAudioSeen = false
        var lastTechnical: Exception? = null

        val clients = buildList {
            add(YtClients.VISIONOS)
            addAll(YtClients.FALLBACK)
        }.distinctBy { it.name to it.version }

        for (client in clients) {
            var retriedSession = false
            while (true) {
                val response: JsonObject? = try {
                    if (client.useSignatureTimestamp && signatureTimestamp == null) {
                        signatureTimestamp = runCatching {
                            YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
                        }.getOrNull()
                    }
                    session.player(videoId, client, visitor, signatureTimestamp)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: ProviderFailureException) {
                    lastTechnical = error
                    if (error.failure == StreamFailure.Busy) botSeen = true
                    if (error.failure == StreamFailure.SignIn) loginSeen = true
                    if ((error.failure == StreamFailure.Busy || error.failure == StreamFailure.SignIn) && !refreshed && !retriedSession) {
                        refreshed = true
                        retriedSession = true
                        session.invalidateVisitor()
                        visitor = try {
                            session.visitorData(force = true)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (sessionError: Exception) {
                            lastTechnical = sessionError as? Exception
                            break
                        }
                        continue
                    }
                    break
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    lastTechnical = error
                    break
                }
                if (response == null) break

                val (status, reason) = InnerTubeJson.playabilityStatus(response)
                val failure = InnerTubeJson.classifyPlayability(status, reason)
                if (failure != null) {
                    if (failure == StreamFailure.Busy && InnerTubeJson.isBotCheck(status, reason)) {
                        botSeen = true
                        if (!refreshed && !retriedSession) {
                            refreshed = true
                            retriedSession = true
                            session.invalidateVisitor()
                            visitor = try {
                                session.visitorData(force = true)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (sessionError: Exception) {
                                lastTechnical = sessionError as? Exception
                                break
                            }
                            continue
                        }
                    } else if (failure == StreamFailure.SignIn) {
                        loginSeen = true
                    } else if (failure == StreamFailure.Denied || failure == StreamFailure.Missing) {
                        explicitFailure = explicitFailure ?: failure
                    } else if (failure == StreamFailure.NoAudio) {
                        noAudioSeen = true
                    }
                    break
                }

                val formats = InnerTubeJson.audioFormats(response)
                if (formats.isEmpty()) {
                    noAudioSeen = true
                    break
                }
                val headers = client.mediaHeaders()
                for (format in formats) {
                    val url = formatUrl(videoId, format, client) ?: continue
                    if (!probe(url, headers)) continue
                    val expiresAt = expiryAt(response, url)
                    if (expiresAt <= now() + 5_000L) continue
                    return ResolvedStream(
                        url = url,
                        headers = headers,
                        expiresAtMs = expiresAt,
                        itag = format.itag,
                        client = "${client.name}@${client.version}",
                    )
                }
                // This client answered, but none of its audio links survived the probe.
                break
            }
        }

        val failure = when {
            explicitFailure != null -> explicitFailure
            botSeen -> StreamFailure.Busy
            loginSeen -> StreamFailure.SignIn
            noAudioSeen -> StreamFailure.NoAudio
            lastTechnical != null -> classifyFailure(lastTechnical!!).let {
                if (it == StreamFailure.Denied || it == StreamFailure.Missing || it == StreamFailure.NoAudio) StreamFailure.Busy else it
            }
            else -> StreamFailure.Busy
        }
        throw ProviderFailureException(failure)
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

    private suspend fun probe(url: String, headers: Map<String, String>): Boolean {
        return try {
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
                if (code != 200 && code != 206) return@execute false
                val type = response.headers[HttpHeaders.ContentType].orEmpty().lowercase()
                !(type.startsWith("text/") || type.startsWith("application/json") ||
                    type.startsWith("application/xml") || type.contains("html"))
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }
}
