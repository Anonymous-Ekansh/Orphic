package org.aura.core

import kotlinx.serialization.json.*
import org.aura.core.InnerTubeJson.columnText
import org.aura.core.InnerTubeJson.str

data class VideoIndex(
    val initialization: LongRange,
    val index: LongRange,
    val durationMs: Long,
    val codec: String,
    val width: Int,
    val height: Int,
    val fps: Int,
)

class MusicVideo internal constructor(val stream: ResolvedStream, private val link: VideoLink) {
    fun positionMs(audioMs: Long): Long = link.positionMs(audioMs)
}

internal data class VideoLink(val id: String, val offsets: Map<Long, Long> = emptyMap()) {
    // Apply the most recent edit, extrapolating the first offset before the first segment.
    fun positionMs(audioMs: Long): Long {
        val start = offsets.keys.lastOrNull { it <= audioMs } ?: offsets.keys.firstOrNull()
        return (audioMs + (start?.let { offsets.getValue(it) } ?: 0L)).coerceAtLeast(0)
    }
}

private const val OFFICIAL = "MUSIC_VIDEO_TYPE_OMV"
private const val UPLOAD = "MUSIC_VIDEO_TYPE_UGC"

private fun JsonElement.objects(): Sequence<JsonObject> = sequence {
    when (val node = this@objects) {
        is JsonObject -> {
            yield(node)
            node.values.forEach { yieldAll(it.objects()) }
        }
        is JsonArray -> node.forEach { yieldAll(it.objects()) }
        else -> Unit
    }
}

private fun JsonObject.child(name: String) = this[name] as? JsonObject
private fun JsonObject.videoType() = objects().firstNotNullOfOrNull { str(it, "musicVideoType") }

internal fun linkedVideo(root: JsonObject, id: String): VideoLink? {
    for (node in root.objects()) {
        val direct = node.child("playlistPanelVideoRenderer")
        if (direct != null && str(direct, "videoId") == id && direct.videoType() == OFFICIAL) return VideoLink(id)
        val wrapper = node.child("playlistPanelVideoWrapperRenderer") ?: continue
        val primary = wrapper.child("primaryRenderer")?.child("playlistPanelVideoRenderer") ?: continue
        val primaryId = str(primary, "videoId") ?: continue
        for (pair in (wrapper["counterpart"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
            val other = pair.child("counterpartRenderer")?.child("playlistPanelVideoRenderer") ?: continue
            val otherId = str(other, "videoId") ?: continue
            val forward = id == primaryId
            if (!forward && id != otherId) continue
            val target = if (forward) otherId else primaryId
            if (target == id || !VIDEO_ID.matches(target)) continue
            if ((if (forward) pair else primary).videoType() != OFFICIAL) continue
            val offsets = sortedMapOf<Long, Long>()
            val edits = pair.child("segmentMap")?.get("segment") as? JsonArray
            for (edit in edits.orEmpty().filterIsInstance<JsonObject>()) {
                val a = str(edit, "primaryVideoStartTimeMilliseconds")?.toLongOrNull() ?: continue
                val b = str(edit, "counterpartVideoStartTimeMilliseconds")?.toLongOrNull() ?: continue
                if (a < 0 || b < 0) continue
                if (forward) offsets[a] = b - a else offsets[b] = a - b
            }
            return VideoLink(target, offsets)
        }
    }
    return null
}

internal data class MusicVideoItem(val track: Track, val type: String, val views: Long)

private val viewPattern = Regex("""([\d,.]+)\s*([kmb]?)\s+views?\b""", RegexOption.IGNORE_CASE)
private fun viewCount(text: String): Long {
    val match = viewPattern.find(text) ?: return 0
    val scale = when (match.groupValues[2].lowercase()) {
        "k" -> 1_000L
        "m" -> 1_000_000L
        "b" -> 1_000_000_000L
        else -> 1L
    }
    return ((match.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0) * scale).toLong()
}

internal fun musicVideos(root: JsonObject): List<MusicVideoItem> = root.objects().mapNotNull { node ->
    val row = node.child("musicResponsiveListItemRenderer") ?: return@mapNotNull null
    if (str(row, "musicItemRendererDisplayPolicy")?.contains("GREY_OUT") == true ||
        str(row, "isPlayable") == "false" || str(row, "isDisabled") == "true") return@mapNotNull null
    val endpoint = sequenceOf(row.child("navigationEndpoint"), row.child("overlay")).filterNotNull()
        .flatMap { it.objects() }.mapNotNull { it.child("watchEndpoint") }
        .firstOrNull { it.videoType() != null }
        ?: return@mapNotNull null
    val id = str(endpoint, "videoId")?.takeIf(VIDEO_ID::matches) ?: return@mapNotNull null
    val type = endpoint.videoType() ?: return@mapNotNull null
    if (type != OFFICIAL && type != UPLOAD) return@mapNotNull null
    val title = columnText(row, 0).joinToString("").trim().ifEmpty { return@mapNotNull null }
    val parts = (1 until (row["flexColumns"] as? JsonArray).orEmpty().size)
        .flatMap { columnText(row, it).joinToString("").split('•', '·') }.map { it.trim() }
    val artist = parts.firstOrNull {
        it.isNotBlank() && !it.equals("Video", true) && !viewPattern.containsMatchIn(it) && InnerTubeJson.durationMs(it) == 0L
    } ?: return@mapNotNull null
    val duration = parts.maxOfOrNull(InnerTubeJson::durationMs) ?: 0L
    val track = Track(id, YouTubeProvider.NAME, title, Artist(artist), durationMs = duration,
        artwork = youtubeThumbnail(id), availability = Availability.Stream,
        credit = Credit("https://music.youtube.com/watch?v=$id"))
    MusicVideoItem(track, type, parts.maxOf(::viewCount))
}.distinctBy { it.track.id }.toList()

internal fun matchOfficialVideo(source: Track, items: List<MusicVideoItem>): VideoLink? {
    if (source.durationMs <= 0) return null
    val artists = splitArtists(source.artist.name)
    return items.filter { it.type == OFFICIAL }.mapNotNull { item ->
        val t = item.track
        if (t.durationMs <= 0 || splitArtists(t.artist.name).none { it in artists }) return@mapNotNull null
        val score = matchScore(source.title, source.artist.name, source.durationMs,
            t.title, t.artist.name, t.durationMs) ?: return@mapNotNull null
        if (score < 0.78) return@mapNotNull null
        t.id to score
    }.maxByOrNull { it.second }?.let { VideoLink(it.first) }
}

private val mixTag = Regex("""\b(?:mash[\s-]?up|remix)\b""", RegexOption.IGNORE_CASE)
private val punctuation = Regex("""[^\p{L}\p{N}]+""")
private val spam = Regex(
    """\b(?:slow(?:ed)?|reverb\w*|sped\s*up|speed\s*up|lo\s*fi|8d|bass\s*boost\w*|status|shorts?|whatsapp|ringtone|tiktok|reels?|loop|hour|nonstop|jukebox|reaction|karaoke|nightcore|chipmunk|tutorial|teaser|promo|trailer|clips?|preview|cover|lyrics?|deleted|private|unavailable|unofficial)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun qualityRemixes(items: List<MusicVideoItem>): List<Track> = items.asSequence()
    .filter { it.type == OFFICIAL || (it.type == UPLOAD && it.views >= 1_000_000) }
    .filter { (t) ->
        t.availability == Availability.Stream && !t.artwork.isNullOrBlank() &&
            t.durationMs in 90_000L..480_000L && mixTag.containsMatchIn(t.title) &&
            !spam.containsMatchIn((t.title + " " + t.artist.name).replace(punctuation, " "))
    }
    .sortedByDescending { it.views }
    .map { it.track }
    .distinctBy { it.id }
    .toList()
