package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** DeepL Free uses ordered text arrays rather than markers. Keep a stanza of context for short lines. */
internal class DeepLLyrics(private val client: HttpClient, private val now: () -> Long) {
    private val resumeAt = MutableStateFlow(0L)

    suspend fun translate(texts: List<String>, source: String, target: String, key: String?): LyricsTranslationResult {
        if (key.isNullOrBlank() || key.any { it.isWhitespace() || it.isISOControl() })
            return LyricsTranslationResult.ProviderError("Enter a DeepL API Free key in the translation menu.")
        val output = ArrayList<String>(texts.size)
        val detected = mutableMapOf<String, Int>()
        // Keep repeats in their own verse context. Deduplicate only within one request.
        var start = 0
        while (start < texts.size) {
            if (now() < resumeAt.value) return LyricsTranslationResult.RateLimited
            var end = start
            var length = 0
            while (end < texts.size && end - start < 24 && length + texts[end].length <= 8_000) {
                length += texts[end++].length
            }
            if (end == start) return LyricsTranslationResult.Unavailable
            val verse = texts.subList(start, end)
            val group = verse.distinct()
            val context = texts.subList((start - 2).coerceAtLeast(0), (end + 2).coerceAtMost(texts.size))
            val answers = mutableMapOf<String, String>()
            val payload = buildJsonObject {
                putJsonArray("text") { group.forEach { add(it) } }
                put("target_lang", when (target.lowercase()) {
                    "zh-cn" -> "ZH-HANS"
                    "zh-tw" -> "ZH-HANT"
                    "pt" -> "PT-BR"
                    else -> target.uppercase()
                })
                if (source != "auto") put("source_lang", source.substringBefore('-').uppercase())
                put("context", context.joinToString("\n"))
                put("split_sentences", "0")
                put("preserve_formatting", true)
            }
            val rows = try {
                val response = client.post("https://api-free.deepl.com/v2/translate") {
                    header(HttpHeaders.Authorization, "DeepL-Auth-Key $key")
                    setBody(TextContent(payload.toString(), ContentType.Application.Json))
                    timeout { connectTimeoutMillis = 5000; requestTimeoutMillis = 15_000 }
                }
                when (response.status.value) {
                    200 -> Unit
                    401, 403 -> return LyricsTranslationResult.ProviderError("DeepL rejected the key. Check your API Free key.")
                    400, 422 -> return LyricsTranslationResult.ProviderError("DeepL rejected this language pair. Try auto-detection or a different language.")
                    456 -> return LyricsTranslationResult.ProviderError("DeepL translation quota exhausted.")
                    429 -> {
                        val seconds = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()?.coerceIn(60, 86400) ?: 60L
                        resumeAt.update { maxOf(it, now() + seconds * 1000) }
                        return LyricsTranslationResult.RateLimited
                    }
                    else -> return LyricsTranslationResult.Unavailable
                }
                val body = response.bodyAsText()
                if (body.length > 256_000) return LyricsTranslationResult.Unavailable
                Json.parseToJsonElement(body).jsonObject["translations"] as? JsonArray
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { null }
            if (rows == null || rows.size != group.size) return LyricsTranslationResult.Unavailable
            for ((index, row) in rows.withIndex()) {
                val item = row as? JsonObject ?: return LyricsTranslationResult.Unavailable
                val text = (item["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                val language = (item["detected_source_language"] as? JsonPrimitive)?.contentOrNull?.lowercase()
                if (text.isNullOrEmpty() || language.isNullOrBlank()) return LyricsTranslationResult.Unavailable
                answers[group[index]] = text
                detected[language] = (detected[language] ?: 0) + group[index].length
            }
            verse.mapTo(output) { answers.getValue(it) }
            start = end
        }
        val from = detected.maxByOrNull { it.value }?.key ?: return LyricsTranslationResult.Unavailable
        if (texts == output) {
            return if (detected.size == 1 && from == target.lowercase().substringBefore('-'))
                LyricsTranslationResult.SameLanguage(from)
            else LyricsTranslationResult.ProviderError("DeepL returned the original text. Check the source language.")
        }
        return LyricsTranslationResult.Translated(output, from, target)
    }
}
