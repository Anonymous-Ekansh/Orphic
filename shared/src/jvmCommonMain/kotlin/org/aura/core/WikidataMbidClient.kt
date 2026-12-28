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
import java.net.URLEncoder

/** Pure JSON parsing for Wikidata entity search & batch P434 (MusicBrainz artist MBID) lookup. */
internal object WikidataJson {
    private val MBID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun parseSearchIds(body: String, limit: Int = 3): List<String> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val search = root["search"] as? JsonArray ?: return emptyList()
        return search.mapNotNull { item ->
            ((item as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("Q") }
        }.take(limit)
    }

    /**
     * Returns the first candidate Q-entity carrying a valid `P434` (MusicBrainz artist ID) claim.
     * Requiring `P434` rejects ambiguous non-music entities (cities, films, albums, etc.).
     */
    fun parseArtistMbid(body: String, orderedQids: List<String>): String? {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val entities = root["entities"] as? JsonObject ?: return null
        for (qid in orderedQids) {
            val entity = entities[qid] as? JsonObject ?: continue
            val claims = entity["claims"] as? JsonObject ?: continue
            val p434 = claims["P434"] as? JsonArray ?: continue
            for (claim in p434) {
                val mainsnak = (claim as? JsonObject)?.get("mainsnak") as? JsonObject ?: continue
                val datavalue = mainsnak["datavalue"] as? JsonObject ?: continue
                val value = (datavalue["value"] as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
                if (MBID_REGEX.matches(value)) return value.lowercase()
            }
        }
        return null
    }
}

/**
 * Unauthenticated CC0 Wikidata client that resolves artist names to MusicBrainz Artist MBIDs
 * via `P434`, bypassing MusicBrainz API 503 throttling without any API key or secret.
 */
class WikidataMbidClient(
    private val http: HttpClient,
    private val baseUrl: String = "https://www.wikidata.org/w/api.php",
    private val userAgent: String = "Orphic/0.7.0 (https://github.com/Anonymous-Ekansh/Orphic)",
) {
    suspend fun resolveArtistMbid(artistName: String): String? {
        val clean = artistName.trim()
        if (clean.length < 2) return null
        return try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val searchRes = http.get("$baseUrl?action=wbsearchentities&search=$encoded&language=en&format=json&limit=3") {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 6_000
                    requestTimeoutMillis = 8_000
                }
            }
            if (searchRes.status != HttpStatusCode.OK) return null
            val qids = WikidataJson.parseSearchIds(searchRes.bodyAsText(), limit = 3)
            if (qids.isEmpty()) return null

            val idsParam = URLEncoder.encode(qids.joinToString("|"), "UTF-8")
            val entRes = http.get("$baseUrl?action=wbgetentities&ids=$idsParam&props=labels|claims&format=json") {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 6_000
                    requestTimeoutMillis = 8_000
                }
            }
            if (entRes.status != HttpStatusCode.OK) return null
            WikidataJson.parseArtistMbid(entRes.bodyAsText(), qids)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }
}
