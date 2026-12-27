package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import java.util.concurrent.ConcurrentHashMap

/** CDN statuses that indicate a client/token/edge failure rather than a player API refusal. */
val RETRYABLE_CDN_STATUSES = setOf(403, 404, 410, 416)

private const val FAILED_CLIENT_BACKOFF_MS = 10 * 60_000L
private const val GLOBAL_CLIENT_WINDOW_MS = 60_000L
private const val GLOBAL_CLIENT_COOLDOWN_MS = 2 * 60_000L
private const val GLOBAL_CLIENT_THRESHOLD = 2
private const val MAX_CLIENT_ATTEMPTS = 3
private const val MAX_VISITOR_400_REFRESHES = 2
private const val STALE_VISITOR_REFRESH_MS = 5 * 60_000L

/** Extracts the `expire` timestamp in epoch milliseconds from a YouTube stream URL, if present. */
fun extractStreamExpireMs(url: String): Long? =
    Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000L)

/** Returns true if the URL carries an `expire` timestamp that has passed or is within [marginMs]. */
fun isStreamUrlExpired(url: String, nowMs: Long, marginMs: Long = 60_000L): Boolean {
    val exp = extractStreamExpireMs(url) ?: return false
    return exp <= nowMs + marginMs
}

/**
 * Tracks temporary per-(videoId, client) and short global client cooldowns after CDN errors
 * (e.g. 403/404/410/416) so retries and subsequent songs skip a failing client cleanly.
 */
class PlaybackClientHealth(private val now: () -> Long) {
    private val failedPerVideo = ConcurrentHashMap<String, Long>()
    private val recentByClient = ConcurrentHashMap<String, MutableMap<String, Long>>()
    private val globalCooldownUntil = ConcurrentHashMap<String, Long>()

    private fun key(videoId: String, clientKey: String) = "$videoId\u0000$clientKey"

    fun markFailed(videoId: String, clientKey: String, httpStatus: Int) {
        if (httpStatus !in RETRYABLE_CDN_STATUSES || clientKey.isBlank()) return
        val current = now()
        failedPerVideo[key(videoId, clientKey)] = current + FAILED_CLIENT_BACKOFF_MS
        if (failedPerVideo.size > 128) {
            failedPerVideo.entries.removeIf { it.value <= current }
            while (failedPerVideo.size > 128) {
                val oldest = failedPerVideo.entries.minByOrNull { it.value }?.key ?: break
                failedPerVideo.remove(oldest)
            }
        }
        val bucket = recentByClient.computeIfAbsent(clientKey) { ConcurrentHashMap() }
        bucket.entries.removeIf { current - it.value > GLOBAL_CLIENT_WINDOW_MS }
        bucket[videoId] = current
        if (bucket.size >= GLOBAL_CLIENT_THRESHOLD) {
            globalCooldownUntil[clientKey] = current + GLOBAL_CLIENT_COOLDOWN_MS
            bucket.clear()
        }
    }

    fun isBlocked(videoId: String, clientKey: String): Boolean {
        val current = now()
        val globalUntil = globalCooldownUntil[clientKey]
        if (globalUntil != null) {
            if (globalUntil > current) return true
            globalCooldownUntil.remove(clientKey)
        }
        val entryKey = key(videoId, clientKey)
        val until = failedPerVideo[entryKey] ?: return false
        if (until > current) return true
        failedPerVideo.remove(entryKey)
        return false
    }

    fun clear() {
        failedPerVideo.clear()
        recentByClient.clear()
        globalCooldownUntil.clear()
    }
}

/** A validated audio stream URL with the request headers of the client that issued it. */
data class ResolvedStream(
    val url: String,
    val headers: Map<String, String>,
    val expiresAtMs: Long,
    val itag: Int,
    val client: String,
    val bitrateBps: Long = 0L,
    val mimeType: String? = null,
    val loudnessDb: Float? = null,
) {
    override fun toString() = "ResolvedStream(itag=$itag, client=$client)"
}

/**
 * Resolves full-length audio through YouTube's InnerTube player, using a fresh visitor
 * session, a bounded client fallback ladder with per-client failure backoff, and a Range
 * probe before a URL is handed to Media3.
 * NewPipeExtractor is used only to decipher signed/n-throttled URLs when needed.
 */
class YouTubePlaybackResolver(
    private val http: HttpClient,
    private val session: InnerTubeSession,
    private val now: () -> Long,
    val clientHealth: PlaybackClientHealth = PlaybackClientHealth(now),
    private val diagnostics: ((String) -> Unit)? = null,
) {
    private fun log(stage: String, videoId: String, client: String = "-", status: Int? = null, itag: Int? = null, failure: StreamFailure? = null) {
        val sink = diagnostics ?: return
        val ref = videoId.takeLast(4)
        sink("stage=$stage ref=*$ref client=$client status=${status ?: "-"} itag=${itag ?: "-"} failure=${failure?.name ?: "-"}")
    }

    suspend fun resolve(videoId: String, quality: AudioQuality = AudioQuality.High): ResolvedStream {
        val initialVisitorAgeStale = session.isVisitorOlderThan(STALE_VISITOR_REFRESH_MS)
        var visitor = session.visitorData()
        var visitorRefreshedForBot = false
        var visitorRefreshes400 = 0
        var signatureTimestamp: Int? = null
        var sigTimestampChecked = false

        val allClients = listOf(YtClients.VISIONOS) + YtClients.FALLBACK
        val orderedClients = allClients.filterNot { clientHealth.isBlocked(videoId, clientKey(it)) }
            .ifEmpty { throw ProviderFailureException(StreamFailure.Denied) }

        var attempts = 0
        var lastFailure: StreamFailure? = null

        for (client in orderedClients) {
            if (attempts >= MAX_CLIENT_ATTEMPTS) break
            val label = clientKey(client)
            if (client.useSignatureTimestamp && !sigTimestampChecked) {
                sigTimestampChecked = true
                signatureTimestamp = runCatching {
                    YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
                }.onFailure {
                    log("sig_ts", videoId, label, failure = classifyFailure(it))
                }.getOrNull()
            }

            // YouTube's /sw.js_data intermittently returns visitorData tokens (~10-30%) that
            // cause VISIONOS /player to reject with HTTP 400 ("Precondition check failed.").
            // Refresh visitorData and retry the SAME client first (up to 2 times), because
            // VISIONOS supports full open-ended streaming whereas IOS rejects open-ended reads.
            var response: JsonObject? = null
            while (response == null) {
                try {
                    response = session.player(videoId, client, visitor, signatureTimestamp)
                } catch (error: ProviderFailureException) {
                    if (error.httpStatus == 400) {
                        lastFailure = error.failure
                        log("player_400", videoId, label, status = 400, failure = error.failure)
                        if (client == YtClients.VISIONOS && visitorRefreshes400 < MAX_VISITOR_400_REFRESHES) {
                            visitorRefreshes400++
                            session.invalidateVisitor(visitor)
                            val refreshed = runCatching { session.visitorData(forceRefresh = true) }.getOrNull()
                            if (refreshed != null && refreshed != visitor) {
                                visitor = refreshed
                                continue
                            }
                        }
                        attempts++
                        break
                    }
                    throw error
                }
            }
            if (response == null) continue
            var (status, reason) = InnerTubeJson.playabilityStatus(response)
            var playabilityFailure = InnerTubeJson.classifyPlayability(status, reason)

            // Only refresh a bot-challenged visitorData token ONCE when it was already stale
            // (>5 min old). A fresh-session bot challenge remains terminal.
            if (
                playabilityFailure != null &&
                InnerTubeJson.isBotCheck(status, reason) &&
                initialVisitorAgeStale &&
                !visitorRefreshedForBot
            ) {
                visitorRefreshedForBot = true
                session.invalidateVisitor(visitor)
                visitor = session.visitorData(forceRefresh = true)
                log("visitor_refresh", videoId, label, failure = playabilityFailure)
                response = session.player(videoId, client, visitor, signatureTimestamp)
                val retryStatus = InnerTubeJson.playabilityStatus(response)
                status = retryStatus.first
                reason = retryStatus.second
                playabilityFailure = InnerTubeJson.classifyPlayability(status, reason)
            }

            if (playabilityFailure != null) {
                log("player", videoId, label, failure = playabilityFailure)
                throw ProviderFailureException(playabilityFailure)
            }
            val returnedId = (response["videoDetails"] as? JsonObject)?.let { InnerTubeJson.str(it, "videoId") }
            if (returnedId != null && returnedId != videoId) {
                log("player_mismatch", videoId, label, failure = StreamFailure.Missing)
                throw ProviderFailureException(StreamFailure.Missing)
            }
            val formats = InnerTubeJson.audioFormats(response, quality)
            val loudness = InnerTubeJson.loudnessDb(response)
            if (formats.isEmpty()) {
                log("formats_empty", videoId, label, failure = StreamFailure.NoAudio)
                throw ProviderFailureException(StreamFailure.NoAudio)
            }

            val headers = client.mediaHeaders()
            var candidateUrlFound = false
            for (format in formats) {
                val url = formatUrl(videoId, format, client) ?: continue
                if (!url.startsWith("https://")) continue
                val expiry = expiryAt(response, url)
                if (expiry <= now() + 5_000L) continue
                candidateUrlFound = true
                attempts++
                // IOS clients accept bytes=0-1/0-65535 yet return HTTP 403 on ExoPlayer's open-ended
                // reads, so probe fallback clients with a larger range (closing after reading headers).
                val probeRange = if (client == YtClients.VISIONOS) "bytes=0-1" else "bytes=0-1048575"
                val probeResult = probe(url, headers, videoId, label, format.itag, probeRange, allowVideo = true)
                if (probeResult == null) {
                    log("probe_ok", videoId, label, status = 206, itag = format.itag)
                    return ResolvedStream(
                        url = url,
                        headers = headers,
                        expiresAtMs = expiry,
                        itag = format.itag,
                        client = label,
                        bitrateBps = format.bitrate,
                        mimeType = format.mimeType,
                        loudnessDb = loudness,
                    )
                }
                val (httpStatus, failure) = probeResult
                if (httpStatus != null && httpStatus in RETRYABLE_CDN_STATUSES) {
                    clientHealth.markFailed(videoId, label, httpStatus)
                    lastFailure = failure
                    // Do not probe more formats on the same rejected client; try next healthy client.
                    break
                }
                throw ProviderFailureException(failure)
            }
            if (!candidateUrlFound && lastFailure == null) {
                lastFailure = StreamFailure.NoAudio
            }
        }
        throw ProviderFailureException(lastFailure ?: StreamFailure.NoAudio)
    }

    /**
     * Resolves an H.264/MP4 video stream for the exact video ID, preferring adaptive `avc1`
     * (paired with our reliable audio track via Media3 `MergingMediaSource`) and falling back
     * to progressive muxed MP4 if present.
     */
    suspend fun resolveVideo(videoId: String): ResolvedStream {
        var visitor = session.visitorData()
        var visitorRefreshes400 = 0
        var signatureTimestamp: Int? = null
        var sigTimestampChecked = false
        val allClients = listOf(YtClients.VISIONOS) + YtClients.FALLBACK
        var attempts = 0
        var lastFailure: StreamFailure? = null

        for (client in allClients) {
            if (attempts >= MAX_CLIENT_ATTEMPTS) break
            val label = clientKey(client)
            if (client.useSignatureTimestamp && !sigTimestampChecked) {
                sigTimestampChecked = true
                signatureTimestamp = runCatching {
                    YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId)
                }.getOrNull()
            }
            var response: JsonObject? = null
            while (response == null) {
                try {
                    response = session.player(videoId, client, visitor, signatureTimestamp)
                } catch (error: ProviderFailureException) {
                    if (error.httpStatus == 400) {
                        lastFailure = error.failure
                        log("video_400", videoId, label, status = 400, failure = error.failure)
                        if (client == YtClients.VISIONOS && visitorRefreshes400 < MAX_VISITOR_400_REFRESHES) {
                            visitorRefreshes400++
                            session.invalidateVisitor(visitor)
                            val refreshed = runCatching { session.visitorData(forceRefresh = true) }.getOrNull()
                            if (refreshed != null && refreshed != visitor) {
                                visitor = refreshed
                                continue
                            }
                        }
                        attempts++
                        break
                    }
                    throw error
                }
            }
            if (response == null) continue
            val (status, reason) = InnerTubeJson.playabilityStatus(response)
            val playabilityFailure = InnerTubeJson.classifyPlayability(status, reason)
            if (playabilityFailure != null) {
                log("video_player", videoId, label, failure = playabilityFailure)
                throw ProviderFailureException(playabilityFailure)
            }
            val returnedId = (response["videoDetails"] as? JsonObject)?.let { InnerTubeJson.str(it, "videoId") }
            if (returnedId != null && returnedId != videoId) {
                throw ProviderFailureException(StreamFailure.Missing)
            }
            val adaptive = InnerTubeJson.adaptiveVideoFormats(response)
            val progressive = InnerTubeJson.videoFormats(response)
            val candidates = adaptive + progressive
            val loudness = InnerTubeJson.loudnessDb(response)
            if (candidates.isEmpty()) {
                log("video_empty", videoId, label, failure = StreamFailure.Unsupported)
                lastFailure = StreamFailure.Unsupported
                continue
            }
            val headers = client.mediaHeaders()
            for (format in candidates) {
                val url = formatUrl(videoId, format, client) ?: continue
                if (!url.startsWith("https://")) continue
                val expiry = expiryAt(response, url)
                if (expiry <= now() + 5_000L) continue
                attempts++
                val probeRange = if (client == YtClients.VISIONOS) "bytes=0-1" else "bytes=0-262143"
                val probeResult = probe(url, headers, videoId, label, format.itag, probeRange, allowVideo = true)
                if (probeResult == null) {
                    log("video_probe_ok", videoId, label, status = 206, itag = format.itag)
                    return ResolvedStream(
                        url = url,
                        headers = headers,
                        expiresAtMs = expiry,
                        itag = format.itag,
                        client = label,
                        bitrateBps = format.bitrate,
                        mimeType = format.mimeType,
                        loudnessDb = loudness,
                    )
                }
                val (httpStatus, failure) = probeResult
                if (httpStatus != null && httpStatus in RETRYABLE_CDN_STATUSES) {
                    lastFailure = failure
                    break
                }
                throw ProviderFailureException(failure)
            }
        }
        throw ProviderFailureException(lastFailure ?: StreamFailure.Unsupported)
    }

    private fun clientKey(client: YtClient) = "${client.name}@${client.version}"

    private fun formatUrl(videoId: String, format: InnerTubeJson.AudioFormat, client: YtClient): String? {
        val direct = format.url
        if (direct != null) {
            val patched = patchClientVersion(direct, client.version)
            if (!Regex("[?&]n=[^&]+").containsMatchIn(patched)) return patched
            // Never return an un-deobfuscated `n` parameter URL; googlevideo rejects it with HTTP 403.
            return runCatching {
                YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, patched)
            }.onFailure {
                log("cipher_n", videoId, clientKey(client), itag = format.itag, failure = classifyFailure(it))
            }.getOrNull()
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
        }.onFailure {
            log("cipher", videoId, clientKey(client), itag = format.itag, failure = classifyFailure(it))
        }.getOrNull()
    }

    private fun expiryAt(root: JsonObject, url: String): Long {
        val fromUrl = extractStreamExpireMs(url)
        val fromApi = InnerTubeJson.expiresInSeconds(root)?.let { now() + it * 1000L }
        val expiry = listOfNotNull(fromUrl, fromApi).minOrNull() ?: (now() + 30 * 60_000L)
        return expiry - 60_000L
    }

    /** Returns null when playable, or (httpStatus?, failure) when probe rejected the stream. */
    private suspend fun probe(
        url: String,
        headers: Map<String, String>,
        videoId: String,
        clientLabel: String,
        itag: Int,
        rangeHeader: String = "bytes=0-1",
        allowVideo: Boolean = false,
    ): Pair<Int?, StreamFailure>? {
        return try {
            http.prepareGet(url) {
                headers.forEach { (key, value) -> header(key, value) }
                header(HttpHeaders.Range, rangeHeader)
                timeout {
                    connectTimeoutMillis = 4_000
                    requestTimeoutMillis = 6_000
                    socketTimeoutMillis = 4_000
                }
            }.execute { response ->
                val code = response.status.value
                if (code != 200 && code != 206) {
                    val failure = httpFailure(code)
                    log("probe", videoId, clientLabel, status = code, itag = itag, failure = failure)
                    return@execute code to failure
                }
                val type = response.headers[HttpHeaders.ContentType].orEmpty().lowercase()
                val mime = type.substringBefore(';')
                val validAudio = type.startsWith("audio/") || mime == "application/octet-stream"
                val validVideo = allowVideo && (type.startsWith("video/") || mime == "application/octet-stream")
                if (!validAudio && !validVideo) {
                    val err = if (allowVideo) StreamFailure.Unsupported else StreamFailure.NoAudio
                    log("probe_type", videoId, clientLabel, status = code, itag = itag, failure = err)
                    return@execute null to err
                }
                null
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            val failure = classifyFailure(error)
            log("probe_err", videoId, clientLabel, itag = itag, failure = failure)
            null to failure
        }
    }
}
