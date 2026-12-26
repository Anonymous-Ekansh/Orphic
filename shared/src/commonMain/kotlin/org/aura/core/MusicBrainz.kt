package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.http.*
import kotlinx.serialization.json.*

private const val API = "https://musicbrainz.org/ws/2/recording"
private const val PAGE_SIZE = 12
private val mbid = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}")
private val videoId = Regex("[A-Za-z0-9_-]{11}")
private val words = Regex("""[\p{L}\p{N}\p{M}]+""")

/** Only identifiers from an active free-streaming relationship may enter the visible player. */
class YouTubeVideo private constructor(val id: String) {
    val watchUrl get() = "https://www.youtube.com/watch?v=$id"
    val embedUrl get() = "https://www.youtube.com/embed/$id"

    companion object {
        fun fromId(id: String) = if (videoId.matches(id)) YouTubeVideo(id) else null

        internal fun fromLink(link: String): YouTubeVideo? {
            if (!link.startsWith("https://")) return null
            val url = runCatching { Url(link) }.getOrNull() ?: return null
            if (url.port != 443 || url.user != null || url.password != null) return null
            val id = when (url.host) {
                "youtube.com", "www.youtube.com", "music.youtube.com", "m.youtube.com" ->
                    if (url.encodedPath == "/watch") url.parameters["v"] else null
                "youtu.be" -> url.encodedPath.removePrefix("/")
                else -> null
            }
            return id?.let(::fromId)
        }
    }
}

class MusicBrainz(client: HttpClient, now: () -> Long, contact: String) : RemoteProvider(
    name = "MusicBrainz", client = client, now = now, intervalMs = 1200,
    capabilities = setOf(Capability.Search), agent = "Aura/0.3.0 ($contact)"
) {
    init { require(contact.isNotBlank() && contact.none(Char::isISOControl)) }

    override fun accepts(query: String) = words.containsMatchIn(query)

    override fun endpoint(query: String, offset: Int): Url {
        // Quote individual words, never accept Lucene operators or unbounded wildcards.
        val terms = words.findAll(query).take(10).map { it.value.take(48) }.toList()
        val match = terms.joinToString(" AND ") { """(recording:"$it" OR artist:"$it")""" }
        val phrase = terms.joinToString(" ")
        // A recording can have no video flag or release status in the search index.
        // Keep the metadata query broad; playback permission is checked on its exact relation.
        val search = """($match) OR artist:"$phrase"^3"""
        return URLBuilder(API).apply {
            parameters.append("query", search)
            parameters.append("fmt", "json")
            parameters.append("limit", PAGE_SIZE.toString())
            parameters.append("offset", offset.toString())
        }.build()
    }

    override suspend fun parse(body: JsonElement, offset: Int): Page {
        val rows = body.jsonObject.getValue("recordings").jsonArray
        val recordings = rows.mapNotNull { row ->
            val item = row as? JsonObject ?: return@mapNotNull null
            val id = item.string("id").takeIf(mbid::matches) ?: return@mapNotNull null
            val title = item.string("title").ifBlank { return@mapNotNull null }
            val credits = item["artist-credit"] as? JsonArray ?: return@mapNotNull null
            val artist = credits.filterIsInstance<JsonObject>().joinToString("") {
                it.string("name").ifBlank { it.obj("artist")?.string("name").orEmpty() } +
                    ((it["joinphrase"] as? JsonPrimitive)?.contentOrNull ?: "")
            }.trim().ifBlank { return@mapNotNull null }
            val release = (item["releases"] as? JsonArray)?.filterIsInstance<JsonObject>()
                ?.firstOrNull { it.string("status") == "Official" && it.string("title").isNotBlank() }
            Track(id, name, title, Artist(artist), release?.let { Album(it.string("title")) },
                durationMs = item.string("length").toLongOrNull()?.coerceAtLeast(0) ?: 0,
                credit = Credit("https://musicbrainz.org/recording/$id"),
                recording = Recording(item.flag("video") == true, item.string("disambiguation").ifBlank { null }))
        }
        val total = body.jsonObject.string("count").toIntOrNull() ?: 0
        return Page(recordings, (offset + rows.size).takeIf { rows.isNotEmpty() && it < total })
    }

    /** On demand only. No per-result fan-out and no guessing by title or artist. */
    suspend fun videoFor(track: Track): YouTubeVideo? {
        if (track.provider != name || track.recording == null || !mbid.matches(track.id)) return null
        val body = detail(Url("$API/${track.id}?inc=url-rels&fmt=json")).jsonObject
        if (body.string("id") != track.id) return null
        return (body["relations"] as? JsonArray)?.filterIsInstance<JsonObject>()
            // MusicBrainz represents an active relation as either ended=false or ended=null.
            ?.filter { it.string("type") == "free streaming" && it.flag("ended") != true }
            ?.firstNotNullOfOrNull { YouTubeVideo.fromLink(it.obj("url")?.string("resource").orEmpty()) }
    }
}
