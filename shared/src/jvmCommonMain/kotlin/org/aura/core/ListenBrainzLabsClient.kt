package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.net.URLEncoder
import kotlin.math.ln

/**
 * Pure parser for ListenBrainz Labs `GET /similar-artists/json`, which returns a
 * top-level JSON array of session-based collaborative-filtering artist neighbors.
 */
internal object ListenBrainzLabsJson {
    fun parseSimilarArtists(body: String, seedArtist: String, limit: Int = 20): List<ArtistEdge> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return emptyList()
        val seedKey = RecommendationEngine.primaryArtistKey(seedArtist)
        val raw = root.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (name.length < 2) return@mapNotNull null
            if (!RecommendationEngine.isHideableArtist(name)) return@mapNotNull null
            if (RecommendationEngine.primaryArtistKey(name) == seedKey) return@mapNotNull null
            val score = (obj["score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            if (score <= 0.0) return@mapNotNull null
            name to score
        }.distinctBy { RecommendationEngine.primaryArtistKey(it.first) }
            .sortedByDescending { it.second }
            .take(limit)

        if (raw.isEmpty()) return emptyList()
        val maxLog = ln(1.0 + raw.maxOf { it.second }).coerceAtLeast(1e-6)
        return raw.map { (name, score) ->
            ArtistEdge(
                targetName = name,
                source = RecommendationSource.ListenBrainzSimilar,
                weight = (ln(1.0 + score) / maxLog).coerceIn(0.0, 1.0),
                seedArtist = seedArtist,
            )
        }
    }
}

/**
 * Unauthenticated CC0 ListenBrainz Labs collaborative-filtering client.
 * Never called on the UI thread; results are cached for 14 days in [GraphCache].
 */
class ListenBrainzLabsClient(
    private val http: HttpClient,
    private val baseUrl: String = "https://labs.api.listenbrainz.org",
    private val algorithm: String = DEFAULT_ALGORITHM,
    private val userAgent: String = "Orphic/0.7.0 (https://github.com/Anonymous-Ekansh/Orphic)",
) {
    suspend fun similarArtists(artistMbid: String, seedArtistName: String, limit: Int = 20): List<ArtistEdge> {
        val cleanMbid = artistMbid.trim()
        if (cleanMbid.length < 32) return emptyList()
        return try {
            val encMbid = URLEncoder.encode(cleanMbid, "UTF-8")
            val encAlgo = URLEncoder.encode(algorithm, "UTF-8")
            val res = http.get("$baseUrl/similar-artists/json?artist_mbids=$encMbid&algorithm=$encAlgo") {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 6_000
                    requestTimeoutMillis = 10_000
                }
            }
            if (res.status != HttpStatusCode.OK) return emptyList()
            ListenBrainzLabsJson.parseSimilarArtists(res.bodyAsText(), seedArtistName, limit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        const val DEFAULT_ALGORITHM =
            "session_based_days_7500_session_300_contribution_5_threshold_10_limit_100_filter_True_skip_30"
    }
}
