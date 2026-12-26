package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.http.*
import kotlinx.serialization.json.*

private const val API = "https://api.audius.co/v1/tracks"
private const val LIMIT = 15
private val trackId = Regex("[a-zA-Z0-9]{1,32}")
private val permalink = Regex("/[a-zA-Z0-9_.-]+/[^/?#\\s]+")

class Audius(client: HttpClient, now: () -> Long) : RemoteProvider("Audius", client, now, 600) {
    override fun endpoint(query: String, offset: Int): Url {
        val route = if (query.isBlank()) "trending" else "search"
        return URLBuilder("$API/$route").apply {
            parameters.append("app_name", "Aura")
            parameters.append("limit", LIMIT.toString())
            parameters.append("offset", offset.toString())
            if (query.isNotBlank()) parameters.append("query", query)
        }.build()
    }

    override suspend fun parse(body: JsonElement, offset: Int): Page {
        val rows = body.jsonObject.getValue("data").jsonArray
        val tracks = rows.mapNotNull { (it as? JsonObject)?.track() }
        return Page(tracks, (offset + rows.size).takeIf { rows.size >= LIMIT })
    }

    private fun JsonObject.track(): Track? {
        val id = string("id").takeIf(trackId::matches) ?: return null
        val title = string("title").ifBlank { return null }
        val user = obj("user") ?: return null
        val artist = user.string("name").ifBlank { user.string("handle").ifBlank { return null } }
        if (flag("is_delete") == true || flag("is_unlisted") == true || user.flag("is_deactivated") == true)
            return null

        // The public stream endpoint rechecks access when Media3 opens each item.
        // Never queue temporary node signatures, previews, downloads or raw file IDs.
        val allowed = flag("is_available") == true && flag("is_streamable") == true &&
            flag("is_stream_gated") == false && obj("access")?.flag("stream") == true &&
            !present("stream_conditions") && !present("allowed_api_keys") &&
            flag("is_scheduled_release") != true && user.flag("is_available") != false
        val cover = obj("artwork")?.string("480x480")?.takeIf { it.startsWith("https://") }
        val album = obj("album_backlink")?.string("playlist_name")?.takeIf { it.isNotBlank() }
        val slug = string("permalink").takeIf(permalink::matches)
        return Track(
            id, name, title, Artist(artist), album?.let { Album(it, cover) },
            durationMs = (string("duration").toIntOrNull() ?: 0).coerceAtLeast(0) * 1000L,
            artwork = cover,
            availability = if (allowed) Availability.Stream else Availability.MetadataOnly,
            credit = slug?.let { Credit("https://audius.co$it") },
            stream = if (allowed) StreamRef(name, id, "$API/$id/stream?app_name=Aura") else null
        )
    }
}
