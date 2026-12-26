package org.aura.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.aura.db.AuraDatabase

private const val COLLECTION = "MusopenCollectionAsFlac"
private const val LICENSE = "creativecommons.org/publicdomain/mark/1.0/"
private const val FRESH_MS = 6 * 60 * 60 * 1000L
private val safeFile = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
private val number = Regex(" - [0-9]{1,2} - ")
private fun JsonObject.text(field: String) = (get(field) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal class Restricted : Exception()
internal class SlowDown(val seconds: Long) : Exception()

/** An allowlisted collection, not a general resolver for arbitrary archive uploads. */
class Musopen(
    db: AuraDatabase,
    private val now: () -> Long,
    private val fetch: suspend () -> String,
) : MusicProvider {
    override val capabilities = setOf(Capability.Discover, Capability.Search, Capability.Playback)
    override val name = "Musopen"
    private val cache = db.catalogueQueries
    private val lock = Mutex()
    private var loaded: List<Track> = emptyList()
    private var fetched = 0L
    private var nextRequest = 0L
    private var failure: String? = null

    override suspend fun browse(query: String, offset: Int): Page = lock.withLock {
        if (loaded.isEmpty()) {
            cache.lookup(COLLECTION).executeAsOneOrNull()?.let { row ->
                try {
                    loaded = parse(row.manifest)
                    fetched = row.fetched
                } catch (_: Exception) {
                    cache.evict(COLLECTION)
                }
            }
        }
        if ((loaded.isEmpty() || now() - fetched !in 0 until FRESH_MS) && now() >= nextRequest) {
            nextRequest = now() + 5000
            try {
                val body = fetch()
                loaded = parse(body)
                fetched = now()
                cache.store(COLLECTION, fetched, body)
                failure = null
            } catch (cancelled: CancellationException) {
                nextRequest = 0
                throw cancelled
            } catch (_: Restricted) {
                cache.evict(COLLECTION)
                loaded = emptyList()
                failure = "Musopen playback permissions could not be confirmed."
            } catch (limit: SlowDown) {
                nextRequest = now() + limit.seconds.coerceAtLeast(5) * 1000
                failure = "The archive is busy. Try again in ${limit.seconds.coerceAtLeast(5)} seconds."
            } catch (_: Exception) {
                failure = "Can’t refresh Musopen. Check your connection and retry."
            }
        }
        val page = loaded.page(query, offset)
        if (failure == null) page else page.copy(
            tracks = page.tracks.map { it.copy(availability = Availability.MetadataOnly) },
            notice = failure
        )
    }

    override fun resolve(track: Track): String? {
        if (track.provider != name || track.availability != Availability.Stream ||
            failure != null || loaded.none { it.id == track.id && it.availability == Availability.Stream }) return null
        return "https://archive.org/download/$COLLECTION/${track.id}"
    }

    private fun parse(body: String): List<Track> {
        val root = Json.parseToJsonElement(body).jsonObject
        val info = root["metadata"] as? JsonObject ?: throw Restricted()
        if (info.text("identifier") != COLLECTION ||
            info.text("licenseurl") !in setOf("http://$LICENSE", "https://$LICENSE") ||
            info.text("access-restricted-item") == "true" || root.text("is_dark") == "true") throw Restricted()
        val files = root.getValue("files").jsonArray.map { it.jsonObject }
        val formats = listOf("VBR MP3", "Ogg Vorbis")
        val derivatives = files.filter {
            val path = it.text("name")
            it.text("source") == "derivative" && safeFile.matches(path) && ".." !in path &&
                it.text("private") != "true" && it.text("size").toLongOrNull()?.let { n -> n > 0 } == true &&
                when (it.text("format")) {
                    "VBR MP3" -> path.endsWith(".mp3")
                    "Ogg Vorbis" -> path.endsWith(".ogg")
                    else -> false
                }
        }.groupBy { it.text("original") }

        val tracks = files.filter { it.text("format") == "Flac" && it.text("source") == "original" }.mapNotNull { file ->
            val original = file.text("name")
            val full = file.text("title")
            if (full.isBlank() || original.isBlank()) return@mapNotNull null
            val stream = derivatives[original]?.minByOrNull { formats.indexOf(it.text("format")) }
                ?.takeUnless { file.text("private") == "true" }
            val composer = full.substringBefore(" - ")
            val title = full.substringAfter(" - ", full).removePrefix(file.text("track") + " - ")
                .replace(number, " · ")
            val performer = file.text("artist").ifBlank { stream?.text("creator").orEmpty() }
            Track(
                id = stream?.text("name") ?: original, provider = name, title = title,
                artist = Artist(listOf(composer, performer).filter(String::isNotBlank).joinToString(" · ")),
                album = Album(title.substringBefore(" · ").substringBefore(" - ")),
                durationMs = ((file.text("length").toDoubleOrNull() ?: 0.0) * 1000).toLong(),
                credit = Credit("https://archive.org/details/$COLLECTION", "Public Domain Mark 1.0", "https://$LICENSE"),
                availability = if (stream == null) Availability.MetadataOnly else Availability.Stream
            )
        }.distinctBy { it.id }
        require(tracks.isNotEmpty())
        // Rotate through works so the first page isn't all 32 Goldberg variations.
        val works = tracks.groupBy { it.album }.values
        return (0 until works.maxOf { it.size }).flatMap { i -> works.mapNotNull { it.getOrNull(i) } }
    }
}
