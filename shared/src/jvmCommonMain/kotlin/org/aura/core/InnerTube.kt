package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.net.URLEncoder

/**
 * Direct YouTube InnerTube client configuration. The public player API is called with
 * the same per-client headers/context that the official clients send.
 */
internal data class YtClient(
    val name: String,
    val version: String,
    val clientId: String,
    val userAgent: String,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val androidSdkVersion: String? = null,
    val useSignatureTimestamp: Boolean = false,
    val webLike: Boolean = false,
) {
    fun context(visitor: String): JsonObject = buildJsonObject {
        put("clientName", name)
        put("clientVersion", version)
        put("hl", "en")
        put("gl", "US")
        put("visitorData", visitor)
        osName?.let { put("osName", it) }
        osVersion?.let { put("osVersion", it) }
        deviceMake?.let { put("deviceMake", it) }
        deviceModel?.let { put("deviceModel", it) }
        androidSdkVersion?.let { put("androidSdkVersion", it) }
    }

    fun requestHeaders(visitor: String): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("Accept-Language", "en-US,en;q=0.9")
        put("X-Goog-Api-Format-Version", "1")
        put("X-YouTube-Client-Name", clientId)
        put("X-YouTube-Client-Version", version)
        put("X-Goog-Visitor-Id", visitor)
        put("Origin", MUSIC_ORIGIN)
        put("X-Origin", MUSIC_ORIGIN)
        put("Referer", "$MUSIC_ORIGIN/")
        put("User-Agent", userAgent)
    }

    fun mediaHeaders(): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        if (webLike) {
            put("Origin", MUSIC_ORIGIN)
            put("Referer", "$MUSIC_ORIGIN/")
        }
    }
}

private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val SW_DATA_URL = "https://www.youtube.com/sw.js_data"
private const val VISITOR_TTL_MS = 30 * 60_000L
private const val SONG_SEARCH_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"
private const val WEB_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

internal object YtClients {
    val VISIONOS = YtClient(
        name = "VISIONOS",
        version = "0.1",
        clientId = "101",
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15",
        osName = "visionOS",
        osVersion = "1.3.21O771",
        deviceMake = "Apple",
        deviceModel = "RealityDevice14,1",
    )

    val IOS = YtClient(
        name = "IOS",
        version = "21.03.1",
        clientId = "5",
        userAgent = "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        osName = "iOS",
        osVersion = "18.3.2.22D82",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
    )

    val IOS_20 = YtClient(
        name = "IOS",
        version = "20.10.4",
        clientId = "5",
        userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        osName = "iOS",
        osVersion = "18.3.2.22D82",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
    )

    val MOBILE = YtClient(
        name = "ANDROID",
        version = "21.10.38",
        clientId = "3",
        userAgent = "com.google.android.youtube/21.10.38 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        osName = "Android",
        osVersion = "15",
        deviceMake = "Google",
        deviceModel = "Pixel 9 Pro",
        androidSdkVersion = "35",
        useSignatureTimestamp = true,
    )

    val ANDROID_MUSIC = YtClient(
        name = "ANDROID_MUSIC",
        version = "7.27.52",
        clientId = "21",
        userAgent = "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        osName = "Android",
        osVersion = "15",
        deviceMake = "Google",
        deviceModel = "Pixel 9 Pro",
        androidSdkVersion = "35",
        useSignatureTimestamp = true,
    )

    val IOS_MUSIC = YtClient(
        name = "IOS_MUSIC",
        version = "7.27.0",
        clientId = "26",
        userAgent = "com.google.ios.youtubemusic/7.27.0 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)",
        osName = "iOS",
        osVersion = "17.5.1.21F90",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
    )

    val ANDROID_VR = YtClient(
        name = "ANDROID_VR",
        version = "1.37",
        clientId = "28",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.37 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)",
        osName = "Android",
        osVersion = "12",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        androidSdkVersion = "32",
    )

    val ANDROID_VR_1_61 = YtClient(
        name = "ANDROID_VR",
        version = "1.61.48",
        clientId = "28",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/132.0.6808.3)",
        osName = "Android",
        osVersion = "12",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        androidSdkVersion = "32",
    )

    val ANDROID_VR_1_43 = YtClient(
        name = "ANDROID_VR",
        version = "1.43.32",
        clientId = "28",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)",
        osName = "Android",
        osVersion = "12",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        androidSdkVersion = "32",
    )

    val ANDROID_TESTSUITE = YtClient(
        name = "ANDROID_TESTSUITE",
        version = "1.9",
        clientId = "30",
        userAgent = "com.google.android.youtube/1.9 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002) gzip",
        osName = "Android",
        osVersion = "15",
        deviceMake = "Google",
        deviceModel = "Pixel 9 Pro",
        androidSdkVersion = "35",
    )

    val ANDROID_UNPLUGGED = YtClient(
        name = "ANDROID_UNPLUGGED",
        version = "8.49.0",
        clientId = "29",
        userAgent = "com.google.android.apps.youtube.unplugged/8.49.0 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        osName = "Android",
        osVersion = "15",
        deviceMake = "Google",
        deviceModel = "Pixel 9 Pro",
        androidSdkVersion = "35",
        useSignatureTimestamp = true,
    )

    val WEB_REMIX = YtClient(
        name = "WEB_REMIX",
        version = "1.20261213.16.00",
        clientId = "67",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0",
        osName = "Windows",
        osVersion = "10.0",
        useSignatureTimestamp = true,
        webLike = true,
    )

    val FALLBACK = listOf(
        IOS,
        IOS_20,
        MOBILE,
        ANDROID_MUSIC,
        IOS_MUSIC,
        ANDROID_VR,
        ANDROID_VR_1_61,
        ANDROID_VR_1_43,
        ANDROID_UNPLUGGED,
        ANDROID_TESTSUITE,
        WEB_REMIX,
    )
}

internal object InnerTubeJson {
    fun str(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    fun playabilityStatus(root: JsonObject): Pair<String, String> {
        val play = root["playabilityStatus"] as? JsonObject ?: return "" to ""
        return (str(play, "status") ?: "") to (str(play, "reason") ?: "")
    }

    fun isBotCheck(status: String, reason: String): Boolean {
        val text = reason.lowercase().replace('’', '\'')
        return text.contains("not a bot") || text.contains("confirm you're not") || text.contains("unusual traffic") ||
            text.contains("automated") || text.contains("not a robot") || text.contains("verify you're human")
    }

    /**
     * Null means playable. Bot checks are a technical/rate-limit block (Busy), not a real
     * account sign-in requirement. Only explicit account/age/region/availability answers
     * map to SignIn, Denied or Missing.
     */
    fun classifyPlayability(status: String, reason: String): StreamFailure? {
        if (status == "OK") return null
        val text = reason.lowercase()
        return when {
            isBotCheck(status, reason) -> StreamFailure.Busy
            status in setOf("AGE_CHECK_REQUIRED", "AGE_VERIFICATION_REQUIRED", "CONTENT_CHECK_REQUIRED") ||
                Regex("(restricted|forbidden|access denied|not allowed|members.only|premium.only)").containsMatchIn(text) ->
                StreamFailure.Denied
            text.contains("sign in") || text.contains("login") || status == "LOGIN_REQUIRED" -> StreamFailure.SignIn
            Regex("(age[- ]?restrict|age[- ]?gate|age verification|inappropriate for some users)").containsMatchIn(text) ->
                StreamFailure.Denied
            text.contains("country") || text.contains("region") || text.contains("not available in your") ||
                text.contains("geo") -> StreamFailure.Denied
            text.contains("private") || text.contains("removed") || text.contains("no longer available") ||
                text.contains("does not exist") || text.contains("unavailable") || text.contains("not available") ||
                text.contains("copyright") ->
                StreamFailure.Missing
            else -> StreamFailure.Busy
        }
    }

    data class AudioFormat(
        val itag: Int,
        val mimeType: String,
        val bitrate: Long,
        val url: String?,
        val cipher: String?,
        val contentLength: Long?,
        val approxDurationMs: Long?,
        val dash: VideoIndex? = null,
    )

    fun audioFormats(root: JsonObject, quality: AudioQuality = AudioQuality.High): List<AudioFormat> {
        val streaming = root["streamingData"] as? JsonObject ?: return emptyList()
        val formats = streaming["adaptiveFormats"] as? JsonArray ?: return emptyList()
        val parsed = formats.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val mime = str(obj, "mimeType") ?: return@mapNotNull null
            if (!mime.startsWith("audio/", ignoreCase = true)) return@mapNotNull null
            val url = str(obj, "url")
            val cipher = str(obj, "signatureCipher") ?: str(obj, "cipher")
            if (url == null && cipher == null) return@mapNotNull null
            AudioFormat(
                itag = str(obj, "itag")?.toIntOrNull() ?: (obj["itag"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
                mimeType = mime,
                bitrate = str(obj, "bitrate")?.toLongOrNull() ?: 0L,
                url = url,
                cipher = cipher,
                contentLength = str(obj, "contentLength")?.toLongOrNull(),
                approxDurationMs = str(obj, "approxDurationMs")?.toLongOrNull(),
            )
        }
        val high = compareByDescending<AudioFormat> { it.url != null }
            .thenByDescending { it.bitrate }
            .thenByDescending { it.mimeType.contains("opus", ignoreCase = true) }
            .thenBy { it.itag }
        val comparator = when (quality) {
            AudioQuality.High -> high
            AudioQuality.PreferLossless -> compareByDescending<AudioFormat> {
                it.mimeType.substringBefore(';').trim().lowercase() in setOf("audio/flac", "audio/x-flac") ||
                    (it.mimeType.startsWith("audio/mp4;", true) && it.mimeType.contains("flac", true))
            }.then(high)
            AudioQuality.PreferAac -> compareByDescending<AudioFormat> {
                it.mimeType.substringBefore(';').trim().lowercase() in setOf("audio/aac", "audio/mp4a-latm") ||
                    it.mimeType.contains("mp4a.40.", true)
            }.then(high)
            AudioQuality.Balanced -> compareByDescending<AudioFormat> { it.url != null }
                .thenByDescending { it.bitrate in 70_000L..140_000L }
                .thenBy { kotlin.math.abs(it.bitrate - 110_000L) }
                .thenBy { it.itag }
            AudioQuality.DataSaver -> compareByDescending<AudioFormat> { it.url != null }
                .thenBy { it.bitrate }
                .thenBy { it.itag }
        }
        return parsed.sortedWith(comparator)
    }

    // Both standalone video MP4 and muxed MP4 are rendered by the muted follower.
    fun videoFormats(root: JsonObject, supported: (String, Int, Int, Int) -> Boolean): List<AudioFormat> {
        val streaming = root["streamingData"] as? JsonObject ?: return emptyList()
        return listOf("adaptiveFormats", "formats").flatMap { key ->
            (streaming[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        }.mapNotNull { obj ->
            val mime = str(obj, "mimeType") ?: return@mapNotNull null
            if (!mime.startsWith("video/mp4", true)) return@mapNotNull null
            val codec = Regex("""avc1\.[0-9a-f]{6}""", RegexOption.IGNORE_CASE).find(mime)?.value ?: return@mapNotNull null
            val width = str(obj, "width")?.toIntOrNull() ?: return@mapNotNull null
            val height = str(obj, "height")?.toIntOrNull() ?: return@mapNotNull null
            val fps = str(obj, "fps")?.toIntOrNull() ?: 30
            if (width !in 1..1280 || height !in 1..720 || fps !in 1..60 ||
                !supported(codec, width, height, fps)) return@mapNotNull null
            val url = str(obj, "url")
            val cipher = str(obj, "signatureCipher") ?: str(obj, "cipher")
            if (url == null && cipher == null) return@mapNotNull null
            fun range(key: String): LongRange? {
                val objRange = obj[key] as? JsonObject ?: return null
                val start = str(objRange, "start")?.toLongOrNull() ?: return null
                val end = str(objRange, "end")?.toLongOrNull() ?: return null
                return (start..end).takeIf { start >= 0 && end >= start }
            }
            val init = range("initRange")
            val index = range("indexRange")
            val duration = str(obj, "approxDurationMs")?.toLongOrNull()
                ?: (root["videoDetails"] as? JsonObject)?.let { str(it, "lengthSeconds")?.toLongOrNull()?.times(1000) }
            val dash = if (init != null && index != null && duration != null && duration > 0) {
                VideoIndex(init, index, duration, codec, width, height, fps)
            } else null
            height to AudioFormat(
                dash = dash,
                itag = str(obj, "itag")?.toIntOrNull() ?: 0,
                mimeType = mime,
                bitrate = str(obj, "bitrate")?.toLongOrNull() ?: 0L,
                url = url,
                cipher = cipher,
                contentLength = str(obj, "contentLength")?.toLongOrNull(),
                approxDurationMs = str(obj, "approxDurationMs")?.toLongOrNull(),
            )
        }.sortedByDescending { it.first }.map { it.second }
    }

    /** Extracts YouTube's reported loudness offset in dB (`playerConfig.audioConfig.loudnessDb`). */
    fun loudnessDb(root: JsonObject): Float? {
        val config = (root["playerConfig"] as? JsonObject)?.get("audioConfig") as? JsonObject ?: return null
        return (config["loudnessDb"] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull()
    }

    fun expiresInSeconds(root: JsonObject): Long? =
        (root["streamingData"] as? JsonObject)?.let { str(it, "expiresInSeconds")?.toLongOrNull() }

    private fun textOf(element: JsonElement?): String? = when (element) {
        is JsonObject -> {
            str(element, "simpleText") ?: (element["runs"] as? JsonArray)?.mapNotNull { run ->
                (run as? JsonObject)?.let { str(it, "text") }
            }?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
        }
        is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        else -> null
    }

    private val durationRegex = Regex("^(\\d+):(\\d{1,2})(?::(\\d{1,2}))?$")

    internal fun durationMs(text: String?): Long {
        val value = text?.trim() ?: return 0L
        val match = durationRegex.matchEntire(value) ?: return 0L
        val a = match.groupValues[1].toLongOrNull() ?: return 0L
        val b = match.groupValues[2].toLongOrNull() ?: return 0L
        val c = match.groupValues[3].toLongOrNull()
        val seconds = if (c == null) a * 60 + b else a * 3600 + b * 60 + c
        return seconds * 1000L
    }

    private fun trackFromRenderer(obj: JsonObject): Track? {
        val id = str(obj, "videoId") ?: return null
        if (!Regex("[A-Za-z0-9_-]{11}").matches(id)) return null
        val title = textOf(obj["title"]) ?: return null
        val artist = (textOf(obj["longBylineText"]) ?: textOf(obj["shortBylineText"]) ?: textOf(obj["ownerText"]) ?: "YouTube")
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .ifBlank { "YouTube" }
        val duration = durationMs(textOf(obj["lengthText"]))
        return Track(
            id = id,
            provider = YouTubeProvider.NAME,
            title = title,
            artist = Artist(artist),
            durationMs = duration,
            artwork = youtubeThumbnail(id),
            availability = Availability.Stream,
            credit = Credit("https://music.youtube.com/watch?v=$id"),
        )
    }

    private fun firstVideoId(element: JsonElement): String? = when (element) {
        is JsonObject -> {
            (element["videoId"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { Regex("[A-Za-z0-9_-]{11}").matches(it) }
                ?: element.values.firstNotNullOfOrNull(::firstVideoId)
        }
        is JsonArray -> element.firstNotNullOfOrNull(::firstVideoId)
        else -> null
    }

    private val DURATION_PART = Regex("""^\d{1,2}:\d{2}(?::\d{2})?$""")
    private val YEAR_PART = Regex("""^\d{4}$""")

    internal fun columnText(renderer: JsonObject, index: Int): List<String> {
        val columns = renderer["flexColumns"] as? JsonArray ?: return emptyList()
        val column = columns.getOrNull(index) as? JsonObject ?: return emptyList()
        val text = column["musicResponsiveListItemFlexColumnRenderer"] as? JsonObject ?: return emptyList()
        val runs = (text["text"] as? JsonObject)?.get("runs") as? JsonArray ?: return emptyList()
        return runs.mapNotNull { run -> (run as? JsonObject)?.let { str(it, "text") } }
    }

    private fun trackFromMusicItem(obj: JsonObject): Track? {
        val id = firstVideoId(obj) ?: return null
        val title = columnText(obj, 0).joinToString("").trim().ifBlank { return null }
        val second = columnText(obj, 1)
        val joined = second.joinToString("").trim()
        val parts = joined.split("•").map { it.trim() }.filter { it.isNotEmpty() }
        val artist = parts.firstOrNull()?.ifBlank { "YouTube" } ?: "YouTube"
        val durationText = Regex("\\d{1,2}:\\d{2}(?::\\d{2})?").findAll(joined).lastOrNull()?.value
        val albumTitle = parts.drop(1).firstOrNull { part ->
            !DURATION_PART.matches(part) && !YEAR_PART.matches(part)
        }
        val artwork = youtubeThumbnail(id)
        return Track(
            id = id,
            provider = YouTubeProvider.NAME,
            title = title,
            artist = Artist(artist),
            album = albumTitle?.let { Album(it, artwork) },
            durationMs = durationMs(durationText),
            artwork = artwork,
            availability = Availability.Stream,
            credit = Credit("https://music.youtube.com/watch?v=$id"),
        )
    }

    private fun continuationIn(element: JsonElement): String? = when (element) {
        is JsonObject -> {
            val next = (element["nextContinuationData"] ?: element["nextRadioContinuationData"]) as? JsonObject
            str(next ?: JsonObject(emptyMap()), "continuation")
                ?: str(element, "token")
                ?: element.values.firstNotNullOfOrNull(::continuationIn)
        }
        is JsonArray -> element.firstNotNullOfOrNull(::continuationIn)
        else -> null
    }

    /** Parses a YouTube Music `/next` automix radio panel (`RDAMVM<id>`) into playable tracks + continuation. */
    fun parseRadioPage(root: JsonObject, excludeId: String? = null, limit: Int = 24): RadioPage {
        val found = LinkedHashMap<String, Track>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    val panelItem = element["playlistPanelVideoRenderer"] as? JsonObject
                    if (panelItem != null) {
                        val id = str(panelItem, "videoId")
                        if (id != null && id != excludeId && Regex("[A-Za-z0-9_-]{11}").matches(id)) {
                            val title = textOf(panelItem["title"])?.trim().orEmpty()
                            val rawByline = (textOf(panelItem["shortBylineText"]) ?: textOf(panelItem["longBylineText"]) ?: "YouTube")
                            val artist = rawByline
                                .substringBefore("•")
                                .substringBefore("·")
                                .trim()
                                .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
                                .trim()
                                .ifBlank { "YouTube" }
                            val duration = durationMs(textOf(panelItem["lengthText"]))
                            if (title.isNotBlank()) {
                                found.putIfAbsent(
                                    id,
                                    Track(
                                        id = id,
                                        provider = YouTubeProvider.NAME,
                                        title = title,
                                        artist = Artist(artist),
                                        durationMs = duration,
                                        artwork = youtubeThumbnail(id),
                                        availability = Availability.Stream,
                                        credit = Credit("https://music.youtube.com/watch?v=$id"),
                                    )
                                )
                            }
                        }
                    }
                    element.values.forEach(::visit)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        val all = found.values.toList()
        val songs = all.filter { it.durationMs == 0L || it.durationMs in 30_000L..900_000L }
        val continuation = (root["contents"] ?: root["continuationContents"])?.let(::continuationIn)
        return RadioPage((songs.ifEmpty { all }).take(limit), continuation)
    }

    /** Parses song results returned by the WEB_REMIX search endpoint, plus a continuation token. */
    fun searchPage(root: JsonObject): SearchPage {
        val found = LinkedHashMap<String, Track>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    val musicItem = element["musicResponsiveListItemRenderer"] as? JsonObject
                    val compact = (element["compactVideoRenderer"] ?: element["videoRenderer"]) as? JsonObject
                    if (musicItem != null) {
                        trackFromMusicItem(musicItem)?.let { found.putIfAbsent(it.id, it) }
                    } else if (compact != null) {
                        trackFromRenderer(compact)?.let { found.putIfAbsent(it.id, it) }
                    }
                    element.values.forEach(::visit)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        val continuation = ((root["contents"] ?: root["continuationContents"])?.let(::continuationIn))
        return SearchPage(found.values.take(20).toList(), continuation)
    }

    fun searchTracks(root: JsonObject): List<Track> = searchPage(root).tracks
}

data class SearchPage(val tracks: List<Track>, val continuation: String?)
data class RadioPage(val tracks: List<Track>, val continuation: String? = null)

/** Anonymous InnerTube session. Fetches fresh visitorData, which YouTube now requires to avoid bot checks. */
class InnerTubeSession(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
) {
    private val lock = Mutex()
    @Volatile private var cachedVisitor: Pair<String, Long>? = null

    /**
     * Clears the cached visitorData only if it still matches [failedToken] (or unconditionally
     * when [failedToken] is null) so concurrent callers don't discard a freshly fetched token.
     */
    fun invalidateVisitor(failedToken: String? = null) {
        val current = cachedVisitor ?: return
        if (failedToken == null || current.first == failedToken) {
            cachedVisitor = null
        }
    }

    /** True when the currently cached visitor token has exceeded [maxAgeMs]. */
    fun isVisitorOlderThan(maxAgeMs: Long): Boolean {
        val current = cachedVisitor ?: return false
        return now() - current.second >= maxAgeMs
    }

    suspend fun visitorData(forceRefresh: Boolean = false): String {
        if (!forceRefresh) cachedVisitor?.takeIf { now() - it.second < VISITOR_TTL_MS }?.let { return it.first }
        return lock.withLock {
            if (!forceRefresh) cachedVisitor?.takeIf { now() - it.second < VISITOR_TTL_MS }?.let { return@withLock it.first }
            val fetched = try {
                fetchVisitorData()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                throw ProviderFailureException(classifyFailure(error))
            }
            cachedVisitor = fetched to now()
            fetched
        }
    }

    private suspend fun fetchVisitorData(): String {
        val response = http.get(SW_DATA_URL) {
            header(HttpHeaders.UserAgent, WEB_UA)
            header(HttpHeaders.Accept, "*/*")
            timeout {
                connectTimeoutMillis = 8_000
                requestTimeoutMillis = 12_000
                socketTimeoutMillis = 12_000
            }
        }
        checkStatus(response.status.value, "sw_data")
        val body = response.bodyAsText()
        val start = body.indexOf('[')
        if (start < 0) error("No visitor data in sw.js_data")
        val root = Json.parseToJsonElement(body.substring(start))
        val visitorRegex = Regex("^Cg[ts][A-Za-z0-9_%-]{20,}")
        fun find(element: JsonElement): String? = when (element) {
            is JsonPrimitive -> element.contentOrNull?.takeIf { visitorRegex.containsMatchIn(it) }
            is JsonArray -> element.firstNotNullOfOrNull(::find)
            is JsonObject -> element.values.firstNotNullOfOrNull(::find)
        }
        // Keep the value exactly as sw.js_data returns it; YouTube expects the raw encoded form.
        return find(root) ?: error("visitorData not found in sw.js_data")
    }

    internal suspend fun player(
        videoId: String,
        client: YtClient,
        visitor: String,
        signatureTimestamp: Int?,
    ): JsonObject {
        val body = buildJsonObject {
            putJsonObject("context") {
                put("client", client.context(visitor))
            }
            put("videoId", videoId)
            if (signatureTimestamp != null) {
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") {
                        put("signatureTimestamp", signatureTimestamp)
                    }
                }
            }
        }
        return post("player", client, visitor, body)
    }

    internal suspend fun videoPanel(id: String): JsonObject {
        val visitor = visitorData()
        return post("next", YtClients.WEB_REMIX, visitor, buildJsonObject {
            putJsonObject("context") { put("client", YtClients.WEB_REMIX.context(visitor)) }
            put("videoId", id)
            put("enablePersistentPlaylistPanel", true)
            put("isAudioOnly", false)
        })
    }

    /** Fetches YouTube Music's audio-only automix radio queue (`RDAMVM<videoId>`) via InnerTube `/next`. */
    suspend fun nextRadio(videoId: String, continuation: String? = null, limit: Int = 24): RadioPage {
        val visitor = visitorData()
        val body = buildJsonObject {
            putJsonObject("context") { put("client", YtClients.WEB_REMIX.context(visitor)) }
            if (continuation == null) {
                put("videoId", videoId)
                put("playlistId", "RDAMVM$videoId")
                put("enablePersistentPlaylistPanel", true)
                put("isAudioOnly", true)
            }
        }
        val root = post("next", YtClients.WEB_REMIX, visitor, body, continuation)
        return InnerTubeJson.parseRadioPage(root, excludeId = videoId, limit = limit)
    }

    internal suspend fun searchVideos(query: String): List<MusicVideoItem> {
        val visitor = visitorData()
        val body = buildJsonObject {
            putJsonObject("context") { put("client", YtClients.WEB_REMIX.context(visitor)) }
            put("query", query)
            put("params", "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D")
        }
        return musicVideos(post("search", YtClients.WEB_REMIX, visitor, body))
    }

    suspend fun searchSongs(query: String): List<Track> = searchSongsPage(query).tracks

    suspend fun searchSongsPage(query: String, continuation: String? = null): SearchPage {
        val visitor = visitorData()
        val body = buildJsonObject {
            putJsonObject("context") { put("client", YtClients.WEB_REMIX.context(visitor)) }
            if (continuation == null) {
                put("query", query)
                put("params", SONG_SEARCH_PARAMS)
            }
        }
        return InnerTubeJson.searchPage(post("search", YtClients.WEB_REMIX, visitor, body, continuation))
    }

    private fun checkStatus(code: Int, stage: String = "api") {
        if (code !in 200..299) {
            diagnostics?.invoke("stage=$stage http=$code")
            throw ProviderFailureException(
                failure = if (code == 401) StreamFailure.SignIn else httpFailure(code),
                httpStatus = code,
            )
        }
    }

    private suspend fun post(
        endpoint: String,
        client: YtClient,
        visitor: String,
        body: JsonObject,
        continuation: String? = null,
    ): JsonObject {
        val tokenQuery = continuation?.let {
            "&continuation=${URLEncoder.encode(it, "UTF-8")}&ctoken=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        val response = try {
            http.post("$MUSIC_ORIGIN/youtubei/v1/$endpoint?prettyPrint=false$tokenQuery") {
                contentType(ContentType.Application.Json)
                headers {
                    client.requestHeaders(visitor)
                        .filterKeys { !it.equals(HttpHeaders.ContentType, ignoreCase = true) }
                        .forEach { (key, value) -> append(key, value) }
                }
                setBody(body.toString())
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 15_000
                    socketTimeoutMillis = 15_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            throw ProviderFailureException(classifyFailure(error))
        }
        checkStatus(response.status.value, "$endpoint:${client.name}@${client.version}")
        val text = response.bodyAsText()
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw ProviderFailureException(StreamFailure.Busy)
        if (root["error"] != null) {
            val code = ((root["error"] as? JsonObject)?.get("code") as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            code?.let { checkStatus(it, "${endpoint}_err:${client.name}@${client.version}") }
            throw ProviderFailureException(StreamFailure.Busy)
        }
        return root
    }
}

internal fun patchClientVersion(url: String, version: String): String =
    Regex("([?&]cver=)[^&]+").replace(url) { match -> match.groupValues[1] + version }

internal fun decodeQueryString(value: String): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for (part in value.split('&')) {
        if (part.isEmpty()) continue
        val rawKey = part.substringBefore('=')
        val rawValue = part.substringAfter('=', "")
        val key = runCatching { java.net.URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
        val decoded = runCatching { java.net.URLDecoder.decode(rawValue, "UTF-8") }.getOrDefault(rawValue)
        result[key] = decoded
    }
    return result
}

internal fun appendQueryParameter(url: String, name: String, value: String): String {
    val separator = if (url.contains('?')) "&" else "?"
    return url + separator + URLEncoder.encode(name, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
}
