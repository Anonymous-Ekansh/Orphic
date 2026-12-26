package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

private val licensePattern = Regex(
    "https?://creativecommons[.]org/licenses/(by(?:-nc)?(?:-sa|-nd)?)/(2[.]0|2[.]5|3[.]0|4[.]0)(/[a-z]{2})?/?"
)

internal fun creativeCommons(page: String, url: String): Credit? {
    val (type, version, region) = licensePattern.matchEntire(url)?.destructured ?: return null
    return Credit(page, "CC ${type.uppercase()} $version${region.uppercase()}",
        "https://creativecommons.org/licenses/$type/$version$region/")
}

private const val RELEASES = 2
private val identifier = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
private fun JsonObject.restricted(key: String) = string(key).lowercase() in setOf("1", "true", "yes")

/** The search index describes releases. Only individual files from the current manifest can play. */
class Netlabels(client: HttpClient, now: () -> Long) : RemoteProvider("Netlabels", client, now, 1000) {
    override fun endpoint(query: String, offset: Int): Url {
        val term = query.replace('\\', ' ').replace('"', ' ').trim()
        val filter = """collection:netlabels AND mediatype:audio AND licenseurl:* AND format:"VBR MP3" """
        val match = if (term.isEmpty()) "" else
            """AND (title:"$term" OR creator:"$term" OR subject:"$term")"""
        return URLBuilder("https://archive.org/advancedsearch.php").apply {
            parameters.append("q", (filter + match).trim())
            parameters.append("fl[]", "identifier,title,creator,licenseurl")
            parameters.append("sort[]", "downloads desc")
            parameters.append("rows", RELEASES.toString())
            parameters.append("page", (offset / RELEASES + 1).toString())
            parameters.append("output", "json")
        }.build()
    }

    override suspend fun parse(body: JsonElement, offset: Int): Page {
        val result = body.jsonObject.getValue("response").jsonObject
        val docs = result.getValue("docs").jsonArray
        val releases = mutableListOf<List<Track>>()
        var missing = false
        for (doc in docs.filterIsInstance<JsonObject>()) {
            val id = doc.string("identifier").takeIf(identifier::matches) ?: continue
            val page = "https://archive.org/details/$id"
            val tracks = try {
                val manifest = fetch(Url("https://archive.org/metadata/$id")).jsonObject
                files(id, page, manifest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SlowDown) {
                throw e
            } catch (_: Exception) {
                missing = true
                emptyList()
            }
            if (tracks.isNotEmpty()) releases.add(tracks)
            else if (doc.string("title").isNotEmpty()) releases.add(listOf(
                Track(id, name, doc.string("title"), Artist(doc.string("creator").ifBlank { "Unknown artist" }),
                    credit = Credit(page))
            ))
        }
        val tracks = buildList {
            for (i in 0 until (releases.maxOfOrNull { it.size } ?: 0))
                for (release in releases) release.getOrNull(i)?.let { add(it) }
        }
        val next = (offset + RELEASES).takeIf { docs.size == RELEASES && it < (result.string("numFound").toIntOrNull() ?: 0) }
        return Page(tracks, next, if (missing) "Some Netlabels releases could not be loaded." else null)
    }

    private fun files(id: String, page: String, root: JsonObject): List<Track> {
        val info = root.obj("metadata") ?: return emptyList()
        val collections = info["collection"]
        val member = if (collections is JsonArray) JsonPrimitive("netlabels") in collections
            else info.string("collection") == "netlabels"
        if (!member || info.string("identifier") != id || info.string("mediatype") != "audio" ||
            root.restricted("is_dark") || info.restricted("access-restricted-item") ||
            info.restricted("noindex") || info.restricted("nodownload")) return emptyList()
        val credit = creativeCommons(page, info.string("licenseurl")) ?: return emptyList()
        val art = "https://archive.org/services/img/$id"
        val files = root.getValue("files").jsonArray.filterIsInstance<JsonObject>()
        val originals = files.filter { it.string("source") == "original" }.associateBy { it.string("name") }
        return files.asSequence().filter { it.string("format") == "VBR MP3" }.mapNotNull { file ->
            val path = file.string("name")
            val original = if (file.string("source") == "original") file else originals[file.string("original")]
            if (original == null || file.restricted("private") || original.restricted("private") ||
                !path.endsWith(".mp3", true) || path.contains('\\') || path.contains('%') ||
                path.split('/').any { it.isBlank() || it == "." || it == ".." } ||
                (file.string("size").toLongOrNull() ?: 0) <= 0) return@mapNotNull null
            val url = URLBuilder("https://archive.org/download/$id").apply {
                appendPathSegments(path.split('/'))
            }.buildString()
            val key = "$id/$path"
            val artist = sequenceOf(file, original, info).flatMap { sequenceOf(it.string("artist"), it.string("creator")) }
                .firstOrNull { it.isNotBlank() } ?: return@mapNotNull null
            val title = file.string("title").ifBlank { original.string("title") }
                .ifBlank { path.substringAfterLast('/').dropLast(4) }
            val album = file.string("album").ifBlank { info.string("title") }
            val seconds = original.string("length").toDoubleOrNull() ?: file.string("length").toDoubleOrNull() ?: 0.0
            Track(key, name, title, Artist(artist), Album(album, art), (seconds * 1000).toLong(),
                availability = Availability.Stream, credit = credit, stream = StreamRef(name, key, url))
        }.distinctBy { it.id }.take(60).toList()
    }
}
