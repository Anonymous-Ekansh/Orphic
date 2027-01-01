package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal const val LYRICS_TRANSLATION_CACHE_VERSION = 3

enum class TranslationProvider { Google, DeepL }

/** Local choice only. No tokens in the UI model, library, backups or cache. */
data class TranslationOptions(
    val provider: TranslationProvider = TranslationProvider.Google,
    val source: String = "auto",
    val hasKey: Boolean = false,
)

data class LyricsTranslationLanguage(
    val code: String,
    val name: String,
    val nativeName: String,
)

/** Languages offered in the lyrics reader. Codes match the translation provider. */
object LyricsTranslationLanguages {
    val all: List<LyricsTranslationLanguage> = listOf(
        LyricsTranslationLanguage("en", "English", "English"),
        LyricsTranslationLanguage("hi", "Hindi", "हिन्दी"),
        LyricsTranslationLanguage("bn", "Bengali", "বাংলা"),
        LyricsTranslationLanguage("mr", "Marathi", "मराठी"),
        LyricsTranslationLanguage("te", "Telugu", "తెలుగు"),
        LyricsTranslationLanguage("ta", "Tamil", "தமிழ்"),
        LyricsTranslationLanguage("gu", "Gujarati", "ગુજરાતી"),
        LyricsTranslationLanguage("kn", "Kannada", "ಕನ್ನಡ"),
        LyricsTranslationLanguage("ml", "Malayalam", "മലയാളം"),
        LyricsTranslationLanguage("pa", "Punjabi", "ਪੰਜਾਬੀ"),
        LyricsTranslationLanguage("or", "Odia", "ଓଡ଼ିଆ"),
        LyricsTranslationLanguage("as", "Assamese", "অসমীয়া"),
        LyricsTranslationLanguage("ur", "Urdu", "اردو"),
        LyricsTranslationLanguage("ne", "Nepali", "नेपाली"),
        LyricsTranslationLanguage("si", "Sinhala", "සිංහල"),
        LyricsTranslationLanguage("sa", "Sanskrit", "संस्कृतम्"),
        LyricsTranslationLanguage("sd", "Sindhi", "سنڌي"),
        LyricsTranslationLanguage("ar", "Arabic", "العربية"),
        LyricsTranslationLanguage("zh-CN", "Chinese (Simplified)", "简体中文"),
        LyricsTranslationLanguage("zh-TW", "Chinese (Traditional)", "繁體中文"),
        LyricsTranslationLanguage("ja", "Japanese", "日本語"),
        LyricsTranslationLanguage("ko", "Korean", "한국어"),
        LyricsTranslationLanguage("es", "Spanish", "Español"),
        LyricsTranslationLanguage("fr", "French", "Français"),
        LyricsTranslationLanguage("de", "German", "Deutsch"),
        LyricsTranslationLanguage("it", "Italian", "Italiano"),
        LyricsTranslationLanguage("pt", "Portuguese", "Português"),
        LyricsTranslationLanguage("nl", "Dutch", "Nederlands"),
        LyricsTranslationLanguage("ru", "Russian", "Русский"),
        LyricsTranslationLanguage("uk", "Ukrainian", "Українська"),
        LyricsTranslationLanguage("pl", "Polish", "Polski"),
        LyricsTranslationLanguage("tr", "Turkish", "Türkçe"),
        LyricsTranslationLanguage("id", "Indonesian", "Bahasa Indonesia"),
        LyricsTranslationLanguage("ms", "Malay", "Bahasa Melayu"),
        LyricsTranslationLanguage("th", "Thai", "ไทย"),
        LyricsTranslationLanguage("vi", "Vietnamese", "Tiếng Việt"),
        LyricsTranslationLanguage("fa", "Persian", "فارسی"),
        LyricsTranslationLanguage("he", "Hebrew", "עברית"),
        LyricsTranslationLanguage("el", "Greek", "Ελληνικά"),
        LyricsTranslationLanguage("sv", "Swedish", "Svenska"),
        LyricsTranslationLanguage("da", "Danish", "Dansk"),
        LyricsTranslationLanguage("no", "Norwegian", "Norsk"),
        LyricsTranslationLanguage("fi", "Finnish", "Suomi"),
        LyricsTranslationLanguage("cs", "Czech", "Čeština"),
        LyricsTranslationLanguage("ro", "Romanian", "Română"),
        LyricsTranslationLanguage("hu", "Hungarian", "Magyar"),
        LyricsTranslationLanguage("sw", "Swahili", "Kiswahili"),
        LyricsTranslationLanguage("tl", "Filipino", "Filipino"),
    )

    fun find(code: String?): LyricsTranslationLanguage? {
        val wanted = code?.trim()?.lowercase()?.replace('_', '-') ?: return null
        if (wanted.isEmpty()) return null
        all.firstOrNull { it.code.lowercase() == wanted }?.let { return it }
        return when (wanted) {
            "zh", "zh-hans", "zh-cn", "zh-sg" -> all.firstOrNull { it.code == "zh-CN" }
            "zh-hant", "zh-tw", "zh-hk", "zh-mo" -> all.firstOrNull { it.code == "zh-TW" }
            "iw" -> all.firstOrNull { it.code == "he" }
            "in" -> all.firstOrNull { it.code == "id" }
            "ji" -> all.firstOrNull { it.code == "yi" }
            "fil" -> all.firstOrNull { it.code == "tl" }
            else -> null
        }
    }

    fun label(code: String?): String = find(code)?.name ?: code?.takeIf { it.isNotBlank() } ?: "Translate"
}

/** Uses the device language when it is supported; otherwise English. */
fun defaultLyricsTranslationLanguage(localeTag: String?): String {
    val tag = localeTag?.trim()?.lowercase()?.replace('_', '-').orEmpty()
    if (tag.isBlank()) return "en"
    if (tag.startsWith("zh")) {
        return when {
            "hant" in tag || "tw" in tag || "hk" in tag || "mo" in tag -> "zh-TW"
            else -> "zh-CN"
        }
    }
    val base = tag.substringBefore('-')
    val language = when (base) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        "jw" -> "jv"
        "mo" -> "ro"
        "fil" -> "tl"
        else -> base
    }
    return LyricsTranslationLanguages.all
        .firstOrNull { it.code.substringBefore('-').lowercase() == language }
        ?.code ?: "en"
}

@Serializable
data class CachedLyricsTranslation(
    val version: Int = LYRICS_TRANSLATION_CACHE_VERSION,
    val sourceLanguage: String,
    val targetLanguage: String,
    val lines: List<String> = emptyList(),
    val sameLanguage: Boolean = false,
)

interface LyricsTranslationCache {
    fun get(key: String): CachedLyricsTranslation?
    fun put(key: String, value: CachedLyricsTranslation)
    fun clear()
}

sealed interface LyricsTranslationResult {
    data class Translated(
        val lines: List<String>,
        val sourceLanguage: String,
        val targetLanguage: String,
        val fromCache: Boolean = false,
    ) : LyricsTranslationResult

    data class SameLanguage(val language: String) : LyricsTranslationResult
    data object PermissionRequired : LyricsTranslationResult
    data class ProviderError(val message: String) : LyricsTranslationResult
    data object RateLimited : LyricsTranslationResult
    data object Unavailable : LyricsTranslationResult
}

/**
 * Translates lyric lines with explicit, isolated provider selection.
 *
 * Strategy:
 * - Primary: `translate.googleapis.com/translate_a/single` with private-use markers.
 * - Failover (no markers, immune to delimiter loss): `clients5.google.com/translate_a/t`
 *   with repeated `q=` form parameters returning `[translation, detectedLang]` pairs.
 * - Per-endpoint exponential backoff on server failures. Access and rate limits pause all routes.
 * - Romanized/Hinglish retry via `inputtools.google.com/request` when a predominantly Latin-script
 *   non-English song comes back mostly unchanged, kept only if strictly more text translates.
 * - Bounded memory + disk cache; `clearCache()` invalidates in-flight writes.
 */
class LyricsTranslator(
    private val client: HttpClient,
    private val diskCache: LyricsTranslationCache? = null,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private data class Slot(val lineIndex: Int, val text: String)
    private data class Batch(val slots: List<Slot>, val payload: String)
    private data class BatchAnswer(val translations: List<String>, val sourceLanguage: String, val weight: Int)
    private data class RawAnswer(val text: String, val sourceLanguage: String)

    private class Endpoint {
        private data class Rest(val until: Long = 0L, val delay: Long = FIRST_REST_MS)
        private val rest = MutableStateFlow(Rest())

        fun isResting(nowMs: Long): Boolean = nowMs < rest.value.until
        fun wake() = rest.update { it.copy(until = 0L) }
        // A slower, successful parallel batch must never cancel a newer refusal.
        fun answered(nowMs: Long) = rest.update { if (nowMs < it.until) it else Rest() }
        fun refused(nowMs: Long) = rest.update {
            if (nowMs < it.until) it else Rest(nowMs + it.delay, (it.delay * 2L).coerceAtMost(MAX_REST_MS))
        }
    }

    // Explicit provider refusals apply across translation routes, including manual retries.
    private val blockedUntil = MutableStateFlow(0L)
    private fun blocked() = now() < blockedUntil.value

    private fun refused(response: HttpResponse): Boolean {
        val code = response.status.value
        if (code != 401 && code != 403 && code != 429) return false
        val seconds = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()?.coerceIn(0L, 86_400L)
        val until = now() + maxOf(FIRST_REST_MS, (seconds ?: 0L) * 1000L)
        blockedUntil.update { maxOf(it, until) }
        return true
    }

    private val deepL by lazy { DeepLLyrics(client, now) }
    private val primaryEndpoint = Endpoint()
    private val fallbackEndpoint = Endpoint()
    private val memoryLock = Mutex()
    private val requests = Semaphore(MAX_PARALLEL_REQUESTS)
    private var generation = 0L
    private val memory = linkedMapOf<String, CachedLyricsTranslation>()

    suspend fun translate(
        lines: List<String>,
        targetLanguage: String,
        force: Boolean = false,
        options: TranslationOptions = TranslationOptions(),
        deepLKey: String? = null,
        cacheOnly: Boolean = false,
    ): LyricsTranslationResult {
        if (options.source != "auto" && LyricsTranslationLanguages.find(options.source) == null)
            return LyricsTranslationResult.Unavailable
        val target = targetLanguage.trim()
        if (!validTarget(target) || lines.isEmpty() || lines.size > 1500 ||
            lines.any { it.length > MAX_BATCH_CHARS || '\u0000' in it } ||
            lines.sumOf { it.length } > 64_000) return LyricsTranslationResult.Unavailable
        val before = memoryLock.withLock {
            if (force && !cacheOnly) {
                primaryEndpoint.wake()
                fallbackEndpoint.wake()
            }
            generation
        }
        val slots = buildList {
            lines.forEachIndexed { index, text ->
                if (text.isNotBlank() && text.any { it.isLetterOrDigit() }) {
                    add(Slot(index, text.trim()))
                }
            }
        }
        if (slots.isEmpty()) {
            // Instrumental markers and punctuation need no translation.
            return LyricsTranslationResult.Translated(lines, "", target)
        }

        val key = cacheKey(options.provider.name + "/" + options.source + "/" + target, lines)
        if (force && !cacheOnly) {
            memoryLock.withLock { memory.remove(key) }
        } else {
            val cached = memoryLock.withLock {
                val hit = memory.remove(key) ?: diskGet(key)
                hit?.also { remember(key, it) }
            }
            if (cached != null &&
                cached.version == LYRICS_TRANSLATION_CACHE_VERSION &&
                cached.targetLanguage.equals(target, ignoreCase = true)
            ) {
                if (cached.sameLanguage) return LyricsTranslationResult.SameLanguage(cached.sourceLanguage)
                if (cached.lines.size == lines.size) {
                    return LyricsTranslationResult.Translated(
                        lines = cached.lines,
                        sourceLanguage = cached.sourceLanguage,
                        targetLanguage = cached.targetLanguage,
                        fromCache = true,
                    )
                }
            }
        }

        if (cacheOnly) return LyricsTranslationResult.ProviderError("This translation hasn’t been saved offline yet.")
        if (options.provider == TranslationProvider.DeepL) {
            val response = withTimeoutOrNull(40_000L) {
                deepL.translate(slots.map { it.text }, options.source, target, deepLKey)
            } ?: return LyricsTranslationResult.Unavailable
            if (response is LyricsTranslationResult.SameLanguage) {
                store(before, key, CachedLyricsTranslation(sourceLanguage = response.language, targetLanguage = target, sameLanguage = true))
                return response
            }
            if (response !is LyricsTranslationResult.Translated) return response
            val aligned = lines.toMutableList()
            slots.forEachIndexed { index, slot -> aligned[slot.lineIndex] = response.lines[index] }
            store(before, key, CachedLyricsTranslation(sourceLanguage = response.sourceLanguage, targetLanguage = target, lines = aligned))
            return response.copy(lines = aligned)
        }
        val nowMs = now()
        if (blocked() || primaryEndpoint.isResting(nowMs) && fallbackEndpoint.isResting(nowMs)) {
            return LyricsTranslationResult.RateLimited
        }

        val batches = batches(slots)
        val complete = withTimeoutOrNull(30_000L) {
            val results = mutableListOf<BatchAnswer>()
            for (group in batches.chunked(MAX_PARALLEL_REQUESTS)) {
                val answers = group.map { batch -> async { requestBatch(batch, target, options.source) } }.awaitAll()
                if (answers.any { it == null }) return@withTimeoutOrNull null
                results += answers.filterNotNull()
            }
            results
        } ?: return if (blocked() || primaryEndpoint.isResting(now()) && fallbackEndpoint.isResting(now())) {
            LyricsTranslationResult.RateLimited
        } else {
            LyricsTranslationResult.Unavailable
        }
        val source = options.source.takeUnless { it == "auto" } ?: dominantSource(complete)
            ?: return LyricsTranslationResult.Unavailable
        val unchanged = unchangedWeight(slots, complete.flatMap { it.translations })
        // Mixed-language verses can have a different source than the dominant chorus.
        if (sameLanguage(source, target) && complete.all { sameLanguage(it.sourceLanguage, target) } &&
            unchanged == slots.sumOf { it.text.length }) {
            store(
                before, key,
                CachedLyricsTranslation(
                    sourceLanguage = source,
                    targetLanguage = target,
                    sameLanguage = true,
                ),
            )
            return LyricsTranslationResult.SameLanguage(source)
        }

        var translated = complete.flatMap { it.translations }
        if (translated.size != slots.size) return LyricsTranslationResult.Unavailable

        // Romanized/Hinglish retry: restore native script via Input Tools only when a
        // predominantly Latin non-English song survived mostly unchanged, and keep it
        // only if strictly fewer characters remain unchanged.
        val totalWeight = slots.sumOf { it.text.length }
        val baseUnchanged = unchangedWeight(slots, translated)
        if (source != "en" && predominantlyLatin(slots) && baseUnchanged * 3 >= totalWeight) {
            val retried = withTimeoutOrNull(10_000L) { retryRomanized(batches, source, target) }
            if (retried != null && retried.size == slots.size && unchangedWeight(slots, retried) < baseUnchanged) {
                translated = retried
            }
        }

        if (unchangedWeight(slots, translated) == totalWeight && !sameLanguage(source, target)) {
            return LyricsTranslationResult.ProviderError("No words changed. Choose the original language or another translator.")
        }
        val output = lines.toMutableList()
        slots.forEachIndexed { index, slot ->
            val text = translated[index].trim()
            if (text.isNotEmpty()) output[slot.lineIndex] = text
        }
        val record = CachedLyricsTranslation(
            sourceLanguage = source,
            targetLanguage = target,
            lines = output,
        )
        store(before, key, record)
        return LyricsTranslationResult.Translated(
            lines = output,
            sourceLanguage = source,
            targetLanguage = target,
            fromCache = false,
        )
    }

    suspend fun clearCache() {
        memoryLock.withLock {
            generation++
            memory.clear()
            diskCache?.clear()
        }
    }

    private fun validTarget(target: String): Boolean =
        target.isNotEmpty() && target.length <= 16 && TARGET_PATTERN.matches(target)

    private fun cacheKey(target: String, lines: List<String>): String = buildString {
        append(LYRICS_TRANSLATION_CACHE_VERSION).append('\u0000').append(target.lowercase())
        lines.forEach { append('\u0000').append(it) }
    }

    private fun batches(slots: List<Slot>): List<Batch> {
        val result = mutableListOf<Batch>()
        var current = mutableListOf<Slot>()
        var length = 0
        fun flush() {
            if (current.isEmpty()) return
            result += Batch(current.toList(), payload(current))
            current = mutableListOf()
            length = 0
        }
        slots.forEach { slot ->
            val added = slot.text.length + if (current.isEmpty()) 0 else 8
            if (current.isNotEmpty() && (length + added > MAX_BATCH_CHARS || current.size >= MAX_BATCH_LINES)) flush()
            current += slot
            length += added
        }
        flush()
        return result
    }

    private fun payload(slots: List<Slot>): String = buildString {
        slots.forEachIndexed { index, slot ->
            if (index > 0) append('\n').append(marker(index)).append('\n')
            append(slot.text.replace('\uE000', ' ').replace('\uE001', ' '))
        }
    }

    private fun marker(index: Int): String = "\uE000${index.toString().padStart(4, '0')}\uE001"

    private suspend fun requestBatch(batch: Batch, target: String, sourceLanguage: String = "auto"): BatchAnswer? {
        val nowMs = now()
        var primaryRefused = false
        if (!primaryEndpoint.isResting(nowMs)) {
            val answer = requestText(batch.payload, target, sourceLanguage)
            if (answer != null) {
                val parts = splitTranslatedMarkers(answer.text)
                val ordered = MARKER_REGEX.findAll(answer.text).map {
                    it.value.drop(1).dropLast(1).trim().toIntOrNull()
                }.toList()
                if (parts.size == batch.slots.size && parts.none { it.isBlank() } &&
                    ordered == (1 until batch.slots.size).toList()) {
                    return BatchAnswer(parts, answer.sourceLanguage, batch.payload.length)
                }
            } else {
                primaryRefused = primaryEndpoint.isResting(now())
            }
        } else {
            primaryRefused = true
        }

        if (blocked()) return null
        // Fail over to multi-q only when the primary service is unavailable
        // or when a large batch loses markers, keeping requests bounded to one round trip.
        if ((primaryRefused || batch.slots.size > 8) && !fallbackEndpoint.isResting(now())) {
            requestEach(batch.slots.map { it.text }, target, sourceLanguage)?.let { return it }
        }

        // Small batches still fall back to line-by-line instead of dropping the song.
        if (batch.slots.size !in 2..8 || primaryEndpoint.isResting(now())) return null
        val single = coroutineScope {
            batch.slots.chunked(MAX_PARALLEL_REQUESTS).flatMap { group ->
                group.map { slot ->
                    async {
                        val line = requestText(slot.text, target, sourceLanguage) ?: return@async null
                        val text = line.text.trim()
                        if (text.isBlank()) null
                        else BatchAnswer(listOf(text), line.sourceLanguage, slot.text.length)
                    }
                }.awaitAll()
            }
        }
        if (single.any { it == null }) return null
        val complete = single.filterNotNull()
        val source = dominantSource(complete) ?: return null
        return BatchAnswer(complete.flatMap { it.translations }, source, batch.payload.length)
    }

    private suspend fun requestText(text: String, target: String, sourceLanguage: String = "auto"): RawAnswer? =
        requests.withPermit { if (blocked() || primaryEndpoint.isResting(now())) null else sendRequest(text, target, sourceLanguage) }

    private suspend fun sendRequest(text: String, target: String, sourceLanguage: String = "auto"): RawAnswer? {
        val form = Parameters.build {
            append("client", "dict-chrome-ex")
            append("sl", sourceLanguage)
            append("tl", target)
            append("dt", "t")
            append("q", text)
        }.formUrlEncode()
        val response = try {
            client.post(ENDPOINT) {
                header(HttpHeaders.UserAgent, "Orphic/0.4 (personal Android music player)")
                header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                setBody(TextContent(form, ContentType.Application.FormUrlEncoded))
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 12_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return null
        }
        val code = response.status.value
        if (refused(response) || code in 500..599) {
            primaryEndpoint.refused(now())
            return null
        }
        if (code != 200) return null
        primaryEndpoint.answered(now())
        val body = try {
            response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return null
        }
        if (body.length > 256_000) return null
        return parseResponse(body)
    }

    /** Multi-q fallback endpoint: each line is its own form parameter, eliminating marker loss. */
    private suspend fun requestEach(
        texts: List<String>,
        target: String,
        sourceLanguage: String = "auto",
    ): BatchAnswer? = requests.withPermit {
        if (blocked() || fallbackEndpoint.isResting(now())) return@withPermit null
        val form = Parameters.build {
            append("client", "dict-chrome-ex")
            append("sl", sourceLanguage)
            append("tl", target)
            texts.forEach { append("q", it) }
        }.formUrlEncode()
        val response = try {
            client.post(FALLBACK_ENDPOINT) {
                header(HttpHeaders.UserAgent, "Orphic/0.7 (personal Android music player)")
                header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                setBody(TextContent(form, ContentType.Application.FormUrlEncoded))
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 12_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withPermit null
        }
        val code = response.status.value
        if (refused(response) || code in 500..599) {
            fallbackEndpoint.refused(now())
            return@withPermit null
        }
        if (code != 200) return@withPermit null
        fallbackEndpoint.answered(now())
        val body = try {
            response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withPermit null
        }
        if (body.length > 256_000) return@withPermit null
        parseMultiResponse(body, texts, sourceLanguage)
    }

    private fun parseMultiResponse(body: String, inputs: List<String>, fallbackSource: String): BatchAnswer? = runCatching {
        val root = Json.parseToJsonElement(body) as? JsonArray ?: return@runCatching null
        if (root.size != inputs.size) return@runCatching null
        val out = ArrayList<String>(inputs.size)
        var detected: String? = null
        for (item in root) {
            when (item) {
                is JsonArray -> {
                    val text = (item.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                    if (text.isBlank()) return@runCatching null
                    out += text
                    if (detected == null) {
                        detected = (item.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(::validTarget)
                    }
                }
                is JsonPrimitive -> {
                    val text = item.contentOrNull?.trim().orEmpty()
                    if (text.isBlank()) return@runCatching null
                    out += text
                }
                else -> return@runCatching null
            }
        }
        val source = detected ?: fallbackSource.takeIf { it != "auto" && validTarget(it) } ?: return@runCatching null
        BatchAnswer(out, source, inputs.sumOf { it.length })
    }.getOrNull()

    private suspend fun retryRomanized(batches: List<Batch>, source: String, target: String): List<String>? =
        coroutineScope {
            val lang = normalizeTag(source)
            if (lang.isBlank() || lang == "en" || lang !in TRANSLITERABLE_LANGS) return@coroutineScope null
            val answers = batches.chunked(MAX_PARALLEL_REQUESTS).flatMap { group ->
                group.map { batch ->
                    async {
                        val nativePayload = requestNativeScript(batch.payload, lang) ?: return@async null
                        val parts = nativePayload.split(MARKER_REGEX).map(String::trim)
                        val order = MARKER_REGEX.findAll(nativePayload).map {
                            it.value.drop(1).dropLast(1).trim().toIntOrNull()
                        }.toList()
                        if (parts.size != batch.slots.size || parts.any { it.isBlank() } ||
                            order != (1 until batch.slots.size).toList()) return@async null
                        val rebuiltSlots = batch.slots.mapIndexed { idx, slot -> slot.copy(text = parts[idx]) }
                        requestBatch(Batch(rebuiltSlots, nativePayload), target, lang)
                    }
                }.awaitAll()
            }
            if (answers.any { it == null }) null else answers.filterNotNull().flatMap { it.translations }
        }

    private suspend fun requestNativeScript(text: String, sourceLang: String): String? = requests.withPermit {
        if (blocked()) return@withPermit null
        val form = Parameters.build {
            append("text", text)
            append("itc", "$sourceLang-t-i0-und")
            append("num", "1")
            append("cp", "0")
            append("cs", "1")
            append("ie", "utf-8")
            append("oe", "utf-8")
        }.formUrlEncode()
        val response = try {
            client.post(INPUT_TOOLS_ENDPOINT) {
                header(HttpHeaders.UserAgent, "Orphic/0.7 (personal Android music player)")
                header(HttpHeaders.Accept, ContentType.Application.Json.toString())
                setBody(TextContent(form, ContentType.Application.FormUrlEncoded))
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 8_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withPermit null
        }
        if (refused(response) || response.status.value != 200) return@withPermit null
        val body = try {
            response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withPermit null
        }
        runCatching {
            val root = Json.parseToJsonElement(body) as? JsonArray ?: return@runCatching null
            if ((root.getOrNull(0) as? JsonPrimitive)?.contentOrNull != "SUCCESS") return@runCatching null
            val first = (root.getOrNull(1) as? JsonArray)?.getOrNull(0) as? JsonArray ?: return@runCatching null
            val choices = first.getOrNull(1) as? JsonArray ?: return@runCatching null
            (choices.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun predominantlyLatin(slots: List<Slot>): Boolean {
        var latin = 0
        var other = 0
        for (slot in slots) {
            for (ch in slot.text) {
                if (!ch.isLetter()) continue
                if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '\u00C0'..'\u024F') latin++ else other++
            }
        }
        return latin > 0 && latin >= other * 4
    }

    private fun unchangedWeight(slots: List<Slot>, translated: List<String>): Int =
        slots.zip(translated).sumOf { (slot, out) ->
            val a = slot.text.lowercase().filter { it.isLetterOrDigit() }
            val b = out.lowercase().filter { it.isLetterOrDigit() }
            if (a.isNotEmpty() && a == b) slot.text.length else 0
        }

    private fun parseResponse(body: String): RawAnswer? = runCatching {
        val root = Json.parseToJsonElement(body) as? JsonArray ?: return@runCatching null
        val segments = root.getOrNull(0) as? JsonArray ?: return@runCatching null
        val translated = buildString {
            for (segment in segments) {
                val row = segment as? JsonArray ?: return@runCatching null
                val part = row.getOrNull(0) as? JsonPrimitive ?: return@runCatching null
                if (!part.isString) return@runCatching null
                append(part.content)
            }
        }
        val source = (root.getOrNull(2) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (!validTarget(source) || translated.isBlank()) null else RawAnswer(translated, source)
    }.getOrNull()

    private fun dominantSource(answers: List<BatchAnswer>): String? =
        answers.groupBy { normalizeTag(it.sourceLanguage) }
            .filterKeys { it.isNotBlank() }
            .maxByOrNull { (_, group) -> group.sumOf { it.weight } }
            ?.key

    private fun normalizeTag(raw: String): String {
        val parts = raw.trim().lowercase().replace('_', '-').split('-').filter { it.isNotBlank() }
        if (parts.isEmpty()) return ""
        val primary = when (parts[0]) {
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            "jw" -> "jv"
            "mo" -> "ro"
            "fil" -> "tl"
            else -> parts[0]
        }
        if (primary == "zh") {
            val rest = parts.drop(1)
            return when {
                "hans" in rest || "cn" in rest || "sg" in rest -> "zh-cn"
                "hant" in rest || "tw" in rest || "hk" in rest || "mo" in rest -> "zh-tw"
                else -> "zh"
            }
        }
        return primary
    }

    private fun sameLanguage(first: String, second: String): Boolean {
        val a = normalizeTag(first)
        val b = normalizeTag(second)
        return a.isNotBlank() && a == b
    }

    private fun remember(key: String, value: CachedLyricsTranslation) {
        memory.remove(key)
        memory[key] = value
        while (memory.size > MEMORY_ENTRIES) {
            val oldest = memory.keys.firstOrNull() ?: break
            memory.remove(oldest)
        }
    }

    private fun diskGet(key: String): CachedLyricsTranslation? =
        runCatching { diskCache?.get(key) }.getOrNull()

    private suspend fun store(before: Long, key: String, value: CachedLyricsTranslation) {
        memoryLock.withLock {
            currentCoroutineContext().ensureActive()
            if (generation != before) return
            remember(key, value)
            runCatching { diskCache?.put(key, value) }
        }
    }

    companion object {
        private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
        private const val FALLBACK_ENDPOINT = "https://clients5.google.com/translate_a/t"
        private const val INPUT_TOOLS_ENDPOINT = "https://inputtools.google.com/request"
        private const val FIRST_REST_MS = 60_000L
        private const val MAX_REST_MS = 30L * 60_000L
        private const val MAX_BATCH_CHARS = 3_500
        private const val MAX_BATCH_LINES = 50
        private const val MAX_PARALLEL_REQUESTS = 2
        private const val MEMORY_ENTRIES = 12
        private val TRANSLITERABLE_LANGS = setOf("hi", "ur", "pa", "bn", "mr", "gu", "ta", "te", "kn", "ml", "ne", "sa", "ar", "fa")
        private val TARGET_PATTERN = Regex("[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})?")
        // Either private-use character can close a marker: some destinations
        // (notably Chinese) replace U+E001 with a second U+E000.
        internal val MARKER_REGEX = Regex("\\uE000[^\\uE000\\uE001]*[\\uE000\\uE001]")
    }
}

/** Splits a translated batch at private-use delimiters. */
internal fun splitTranslatedMarkers(body: String): List<String> =
    body.split(LyricsTranslator.MARKER_REGEX).map(String::trim)
