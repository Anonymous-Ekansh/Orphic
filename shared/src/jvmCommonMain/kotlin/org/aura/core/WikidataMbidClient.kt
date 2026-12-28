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

/** Combined Wikidata artist metadata (MusicBrainz MBID + English P136 genre labels). */
data class WikidataArtistInfo(
    val mbid: String? = null,
    val genreQids: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
)

/** Pure JSON parsing for Wikidata entity search & batch P434/P136 lookup. */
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
     * Returns the first candidate Q-entity carrying a valid `P434` (MusicBrainz artist ID) claim,
     * along with up to 6 `P136` genre QIDs. Requiring `P434` rejects non-music entities.
     */
    fun parseArtistInfo(body: String, orderedQids: List<String>): WikidataArtistInfo? {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val entities = root["entities"] as? JsonObject ?: return null
        for (qid in orderedQids) {
            val entity = entities[qid] as? JsonObject ?: continue
            val claims = entity["claims"] as? JsonObject ?: continue
            val p434 = claims["P434"] as? JsonArray ?: continue
            val mbid = p434.firstNotNullOfOrNull { claim ->
                val value = (((claim as? JsonObject)?.get("mainsnak") as? JsonObject)
                    ?.get("datavalue") as? JsonObject)
                    ?.get("value") as? JsonPrimitive
                value?.contentOrNull?.trim()?.takeIf { MBID_REGEX.matches(it) }?.lowercase()
            } ?: continue

            val genreQids = (claims["P136"] as? JsonArray).orEmpty().mapNotNull { claim ->
                val valueObj = (((claim as? JsonObject)?.get("mainsnak") as? JsonObject)
                    ?.get("datavalue") as? JsonObject)
                    ?.get("value") as? JsonObject
                (valueObj?.get("id") as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("Q") }
            }.distinct().take(6)

            return WikidataArtistInfo(mbid = mbid, genreQids = genreQids)
        }
        return null
    }

    fun parseArtistMbid(body: String, orderedQids: List<String>): String? =
        parseArtistInfo(body, orderedQids)?.mbid

    fun parseEntityLabels(body: String, orderedQids: List<String>): List<String> {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val entities = root["entities"] as? JsonObject ?: return emptyList()
        return orderedQids.mapNotNull { qid ->
            val labels = (entities[qid] as? JsonObject)?.get("labels") as? JsonObject
            val en = (labels?.get("en") as? JsonObject)?.get("value") as? JsonPrimitive
            en?.contentOrNull?.trim()?.takeIf { it.length >= 2 }?.let(TasteProfileV3::normalizeGenre)
        }.distinct()
    }
}

/**
 * Unauthenticated CC0 Wikidata client resolving artist names to:
 * - MusicBrainz Artist MBID (`P434`) for ListenBrainz Labs CF
 * - Genre tags (`P136`) for taste clustering, Steck Calibration, MMR, and Mood verification
 */
class WikidataMbidClient(
    private val http: HttpClient,
    private val baseUrl: String = "https://www.wikidata.org/w/api.php",
    private val userAgent: String = "Orphic/0.7.0 (https://github.com/Anonymous-Ekansh/Orphic)",
) {
    suspend fun resolveArtistInfo(artistName: String): WikidataArtistInfo? {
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
            val entRes = http.get("$baseUrl?action=wbgetentities&ids=$idsParam&props=claims&format=json") {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 6_000
                    requestTimeoutMillis = 8_000
                }
            }
            if (entRes.status != HttpStatusCode.OK) return null
            val info = WikidataJson.parseArtistInfo(entRes.bodyAsText(), qids) ?: return null
            if (info.genreQids.isEmpty()) return info

            val gParam = URLEncoder.encode(info.genreQids.joinToString("|"), "UTF-8")
            val labelsRes = http.get("$baseUrl?action=wbgetentities&ids=$gParam&props=labels&languages=en&format=json") {
                header(HttpHeaders.UserAgent, userAgent)
                header(HttpHeaders.Accept, "application/json")
                timeout {
                    connectTimeoutMillis = 6_000
                    requestTimeoutMillis = 8_000
                }
            }
            val labels = if (labelsRes.status == HttpStatusCode.OK) {
                WikidataJson.parseEntityLabels(labelsRes.bodyAsText(), info.genreQids)
            } else emptyList()
            info.copy(genres = labels)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    suspend fun resolveArtistMbid(artistName: String): String? = resolveArtistInfo(artistName)?.mbid
}
