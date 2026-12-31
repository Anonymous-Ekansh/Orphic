package org.aura.core

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class LyricsTranslationTest {
    @Test fun offlineMissDoesNotSendTextToAnyProvider() = runBlocking<Unit> {
        val calls = AtomicInteger()
        val client = HttpClient(MockEngine { calls.incrementAndGet(); error("unexpected request") })
        try {
            val result = LyricsTranslator(client).translate(listOf("Fixture text"), "de", cacheOnly = true)
            assertIs<LyricsTranslationResult.ProviderError>(result)
            assertEquals(0, calls.get())
        } finally { client.close() }
    }

    @Test fun independentProviderKeepsRepeatedAndBlankLinesAndScopesItsCache() = runBlocking<Unit> {
        val calls = AtomicInteger()
        val client = HttpClient(MockEngine { req ->
            calls.incrementAndGet()
            assertEquals("api-free.deepl.com", req.url.host)
            assertEquals("DeepL-Auth-Key test-only", req.headers[HttpHeaders.Authorization])
            val body = Json.parseToJsonElement(formBody(req)).jsonObject
            assertEquals("EN", body["target_lang"]?.jsonPrimitive?.content)
            assertEquals("DE", body["source_lang"]?.jsonPrimitive?.content)
            assertEquals(2, body["text"]?.jsonArray?.size)
            assertTrue("Zwei" in body["context"]!!.jsonPrimitive.content)
            respond("""{"translations":[{"text":"One","detected_source_language":"DE"},{"text":"Two","detected_source_language":"DE"}]}""")
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client)
            val lines = listOf("Eins", "", "Zwei", "♪", "Eins")
            val opts = TranslationOptions(TranslationProvider.DeepL, "de")
            val translated = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(lines, "en", options = opts, deepLKey = "test-only"))
            assertEquals(listOf("One", "", "Two", "♪", "One"), translated.lines)
            assertTrue(assertIs<LyricsTranslationResult.Translated>(
                translator.translate(lines, "en", options = opts)).fromCache)
            assertIs<LyricsTranslationResult.ProviderError>(
                translator.translate(lines, "en", options = opts.copy(source = "auto")))
            assertEquals(1, calls.get())
        } finally { client.close() }
    }

    @Test fun deepLRefusalsAndShortResponsesDoNotTriggerGoogleOrPoisonCache() = runBlocking<Unit> {
        val calls = AtomicInteger()
        val client = HttpClient(MockEngine { req ->
            assertEquals("api-free.deepl.com", req.url.host)
            when (calls.incrementAndGet()) {
                1 -> respond("", HttpStatusCode.Forbidden)
                2 -> respond("""{"translations":[]}""")
                else -> respond("", HttpStatusCode.TooManyRequests)
            }
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client)
            suspend fun request() = translator.translate(listOf("Uno"), "en",
                options = TranslationOptions(TranslationProvider.DeepL), deepLKey = "test-only")
            assertIs<LyricsTranslationResult.ProviderError>(request())
            assertEquals(LyricsTranslationResult.Unavailable, request())
            assertEquals(LyricsTranslationResult.RateLimited, request())
            assertEquals(LyricsTranslationResult.RateLimited, request())
            assertEquals(3, calls.get())
        } finally { client.close() }
    }

    @Test fun mixedLanguageOutputSurvivesDominantTargetDetection() = runBlocking<Unit> {
        val client = HttpClient(MockEngine { req ->
            val q = formField(formBody(req), "q").orEmpty()
            respond(googleResponse(q.replace("Uno", "One"), "en"), HttpStatusCode.OK, jsonHeaders())
        }) { install(HttpTimeout) }
        try {
            val result = LyricsTranslator(client).translate(listOf("English", "Uno"), "en")
            assertEquals(listOf("English", "One"), assertIs<LyricsTranslationResult.Translated>(result).lines)
        } finally { client.close() }
    }

    private fun googleResponse(translated: String, source: String = "en"): String = buildJsonArray {
        add(buildJsonArray {
            add(buildJsonArray {
                add(JsonPrimitive(translated))
                add(JsonPrimitive(source))
                add(JsonNull)
                add(JsonNull)
                add(JsonPrimitive(10))
            })
        })
        add(JsonNull)
        add(JsonPrimitive(source))
    }.toString()

    private fun formField(body: String, name: String): String? =
        body.split('&').firstOrNull { it.startsWith("$name=") }
            ?.substringAfter('=')
            ?.let { URLDecoder.decode(it, Charsets.UTF_8) }

    private fun formBody(request: HttpRequestData): String {
        val body = request.body
        return when (body) {
            is TextContent -> body.text
            is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
            else -> error("Unexpected request body: ${body::class}")
        }
    }

    private fun translatedPayload(payload: String, prefix: String = "अनु"): String {
        val markers = Regex("\uE000[^\uE000\uE001]*[\uE000\uE001]")
        val parts = payload.split(markers)
        val found = markers.findAll(payload).map { it.value }.toList()
        return buildString {
            parts.forEachIndexed { index, part ->
                val leading = part.takeWhile { it.isWhitespace() }
                append(leading).append(prefix).append(part.drop(leading.length))
                if (index < found.size) append(found[index])
            }
        }
    }

    private fun jsonHeaders() = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test fun translatesBatchesPreservesTimestampsAndUsesMemoryAndDiskCache() = runBlocking {
        val calls = AtomicInteger()
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val engine = MockEngine { request ->
            calls.incrementAndGet()
            val form = formBody(request)
            requests += form
            val q = formField(form, "q").orEmpty()
            respond(googleResponse(translatedPayload(q), "en"), HttpStatusCode.OK, jsonHeaders())
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        val dir = Files.createTempDirectory("orphic-translate").toFile()
        val file = dir.resolve("lyrics_translation_cache.json")
        try {
            val cache = LyricsTranslationDiskCache(file)
            val translator = LyricsTranslator(client, cache)
            val lines = buildList {
                add("Line 0")
                add("")
                add("♪")
                for (i in 1..70) add("Line $i " + "x".repeat(60))
            }
            val first = assertIs<LyricsTranslationResult.Translated>(translator.translate(lines, "hi"))
            assertEquals(lines.size, first.lines.size)
            assertEquals("अनुLine 0", first.lines[0])
            assertEquals("", first.lines[1])
            assertEquals("♪", first.lines[2])
            assertEquals("अनुLine 1 " + "x".repeat(60), first.lines[3])
            assertEquals("en", first.sourceLanguage)
            assertEquals("hi", first.targetLanguage)
            assertFalse(first.fromCache)
            assertEquals(2, calls.get())
            assertTrue(requests.all { formField(it, "tl") == "hi" })
            assertTrue(requests.all { formField(it, "sl") == "auto" })
            assertTrue(requests.all { formField(it, "client") == "dict-chrome-ex" })
            assertTrue(requests.any { formField(it, "q").orEmpty().contains('\uE000') })

            val second = assertIs<LyricsTranslationResult.Translated>(translator.translate(lines, "hi"))
            assertEquals(first.lines, second.lines)
            assertTrue(second.fromCache)
            assertEquals(2, calls.get())

            // A fresh process can use the cached translation without a network call.
            val failingClient = HttpClient(MockEngine { error("network disabled") }) { install(HttpTimeout) }
            try {
                val offline = LyricsTranslator(failingClient, LyricsTranslationDiskCache(file))
                val cached = assertIs<LyricsTranslationResult.Translated>(offline.translate(lines, "hi"))
                assertEquals(first.lines, cached.lines)
                assertTrue(cached.fromCache)
            } finally {
                failingClient.close()
            }
        } finally {
            client.close()
            dir.deleteRecursively()
        }
        Unit
    }

    @Test fun acceptsChineseClosingMarkerAndFallsBackWhenMarkersAreLost() = runBlocking {
        assertEquals(
            listOf("A", "B", "C"),
            splitTranslatedMarkers("A\uE0000001\uE001B\uE0000002\uE000C"),
        )

        val calls = AtomicInteger()
        val engine = MockEngine { request ->
            val q = formField(formBody(request), "q").orEmpty()
            calls.incrementAndGet()
            when {
                q.contains('\uE000') && !q.contains("Third") -> {
                    // Simulate a response where both delimiter characters came back as U+E000.
                    val payload = translatedPayload(q)
                    respond(
                        googleResponse(payload.replace('\uE001', '\uE000'), "en"),
                        HttpStatusCode.OK,
                        jsonHeaders(),
                    )
                }
                q.contains('\uE000') -> respond(googleResponse("markers lost", "en"), HttpStatusCode.OK, jsonHeaders())
                q == "First" -> respond(googleResponse("पहला", "en"), HttpStatusCode.OK, jsonHeaders())
                q == "Second" -> respond(googleResponse("दूसरा", "en"), HttpStatusCode.OK, jsonHeaders())
                q == "Third" -> respond(googleResponse("तीसरा", "en"), HttpStatusCode.OK, jsonHeaders())
                else -> respond("", HttpStatusCode.BadRequest)
            }
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client)
            val chinese = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(listOf("First", "Second"), "zh-CN"),
            )
            assertEquals(listOf("अनुFirst", "अनुSecond"), chinese.lines)
            assertEquals(1, calls.get())

            calls.set(0)
            val fallback = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(listOf("First", "Second", "Third"), "hi"),
            )
            assertEquals(listOf("पहला", "दूसरा", "तीसरा"), fallback.lines)
            assertEquals(1 + 3, calls.get())
        } finally {
            client.close()
        }
        Unit
    }

    @Test fun fallbackFailsWhenAnySingleLineCannotBeTranslated() = runBlocking {
        val calls = AtomicInteger()
        val engine = MockEngine { request ->
            val q = formField(formBody(request), "q").orEmpty()
            calls.incrementAndGet()
            if (q.contains('\uE000')) {
                respond(googleResponse("no delimiters", "en"), HttpStatusCode.OK, jsonHeaders())
            } else {
                respond("", HttpStatusCode.ServiceUnavailable)
            }
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        try {
            val result = LyricsTranslator(client).translate(listOf("First", "Second"), "hi")
            assertEquals(LyricsTranslationResult.Unavailable, result)
            assertEquals(3, calls.get())
        } finally {
            client.close()
        }
        Unit
    }

    @Test fun sameLanguageIsCachedAndChineseVariantsStillTranslate() = runBlocking {
        val sameCalls = AtomicInteger()
        val sameClient = HttpClient(MockEngine { request ->
            sameCalls.incrementAndGet()
            val q = formField(formBody(request), "q").orEmpty()
            respond(googleResponse(translatedPayload(q, ""), "en"), HttpStatusCode.OK, jsonHeaders())
        }) { install(HttpTimeout) }
        try {
            val same = LyricsTranslator(sameClient)
            val lines = listOf("Hello", "World")
            val first = assertIs<LyricsTranslationResult.SameLanguage>(same.translate(lines, "en"))
            assertEquals("en", first.language)
            val cached = assertIs<LyricsTranslationResult.SameLanguage>(same.translate(lines, "en"))
            assertEquals("en", cached.language)
            assertEquals(1, sameCalls.get())
            val variant = assertIs<LyricsTranslationResult.SameLanguage>(same.translate(lines, "en-US"))
            assertEquals("en", variant.language)
        } finally {
            sameClient.close()
        }

        val calls = AtomicInteger()
        val engine = MockEngine { request ->
            val q = formField(formBody(request), "q").orEmpty()
            calls.incrementAndGet()
            respond(googleResponse(translatedPayload(q, "译文"), "zh-CN"), HttpStatusCode.OK, jsonHeaders())
        }
        val client = HttpClient(engine) { install(HttpTimeout) }
        try {
            val translated = assertIs<LyricsTranslationResult.Translated>(
                LyricsTranslator(client).translate(listOf("你好", "世界"), "zh-TW"),
            )
            assertEquals(listOf("译文你好", "译文世界"), translated.lines)
            assertEquals("zh-cn", translated.sourceLanguage)
            assertEquals(1, calls.get())
        } finally {
            client.close()
        }
        Unit
    }

    @Test fun malformedPartialAndFailedRequestsAreRejected() = runBlocking {
        var broken = true
        val malformed = HttpClient(MockEngine { request ->
            if (broken) {
                respond("not json", HttpStatusCode.OK)
            } else {
                val q = formField(formBody(request), "q").orEmpty()
                respond(googleResponse(translatedPayload(q), "en"), HttpStatusCode.OK, jsonHeaders())
            }
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(malformed)
            assertEquals(
                LyricsTranslationResult.Unavailable,
                translator.translate(listOf("First", "Second"), "hi"),
            )
            // Failure is not cached; a later retry can succeed.
            broken = false
            val retried = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(listOf("First", "Second"), "hi"),
            )
            assertEquals(listOf("अनुFirst", "अनुSecond"), retried.lines)
        } finally {
            malformed.close()
        }

        val calls = AtomicInteger()
        val fallbackStarted = CompletableDeferred<Unit>()
        val partial = HttpClient(MockEngine { request ->
            val call = calls.incrementAndGet()
            val q = formField(formBody(request), "q").orEmpty()
            if (call == 1) {
                // Force a late success after a parallel request has put the primary on cooldown.
                kotlinx.coroutines.withTimeout(5_000) { fallbackStarted.await() }
                respond(googleResponse(translatedPayload(q), "en"), HttpStatusCode.OK, jsonHeaders())
            } else {
                if (request.url.host == "clients5.google.com") fallbackStarted.complete(Unit)
                respond("", HttpStatusCode.ServiceUnavailable)
            }
        }) { install(HttpTimeout) }
        try {
            val lines = (1..50).map { "Line $it " + "x".repeat(100) }
            // Batch 2 gets 503 on primary, fails over once to clients5 (also 503), and returns RateLimited.
            assertEquals(
                LyricsTranslationResult.RateLimited,
                LyricsTranslator(partial).translate(lines, "hi"),
            )
            assertEquals(3, calls.get())
        } finally {
            partial.close()
        }
        Unit
    }

    @Test fun linesWithoutWordsArePreservedWithoutNetwork() = runBlocking {
        val client = HttpClient(MockEngine { error("network must not be used") }) { install(HttpTimeout) }
        try {
            val lines = listOf("", "♪", "...")
            val result = assertIs<LyricsTranslationResult.Translated>(LyricsTranslator(client).translate(lines, "hi"))
            assertEquals(lines, result.lines)
        } finally {
            client.close()
        }
        Unit
    }

    @Test fun diskCacheIsBoundedHashedAndClearable() {
        val dir = Files.createTempDirectory("orphic-translate-cache").toFile()
        try {
            val file = dir.resolve("cache.json")
            fun record(text: String) = CachedLyricsTranslation(
                sourceLanguage = "en",
                targetLanguage = "hi",
                lines = listOf(text),
            )
            val cache = LyricsTranslationDiskCache(file, maxEntries = 2)
            cache.put("secret-key-a", record("A"))
            cache.put("secret-key-b", record("B"))
            cache.put("secret-key-c", record("C"))
            assertFalse(file.readText().contains("secret-key"))
            val reopened = LyricsTranslationDiskCache(file, maxEntries = 2)
            assertEquals(2, reopened.count())
            assertNull(reopened.get("secret-key-a"))
            assertEquals(listOf("B"), reopened.get("secret-key-b")?.lines)
            assertEquals(listOf("C"), reopened.get("secret-key-c")?.lines)
            reopened.clear()
            assertEquals(0, reopened.count())
            assertFalse(file.exists())
            assertEquals(0, LyricsTranslationDiskCache(file).count())

            val byteFile = dir.resolve("byte-cache.json")
            val byteCache = LyricsTranslationDiskCache(byteFile, maxEntries = 10, maxBytes = 1_000)
            byteCache.put("one", record("x".repeat(600)))
            byteCache.put("two", record("y".repeat(600)))
            assertEquals(1, byteCache.count())
            assertTrue(byteFile.length() <= 1_000)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun languageCatalogDefaultsAndAliases() {
        assertEquals("en", defaultLyricsTranslationLanguage(null))
        assertEquals("en", defaultLyricsTranslationLanguage("xx-YY"))
        assertEquals("hi", defaultLyricsTranslationLanguage("hi-IN"))
        assertEquals("zh-CN", defaultLyricsTranslationLanguage("zh-Hans-CN"))
        assertEquals("zh-TW", defaultLyricsTranslationLanguage("zh-Hant-TW"))
        assertEquals("zh-TW", defaultLyricsTranslationLanguage("zh-HK"))
        assertEquals("he", defaultLyricsTranslationLanguage("iw-IL"))
        assertEquals("id", defaultLyricsTranslationLanguage("in-ID"))
        assertEquals("Chinese (Simplified)", LyricsTranslationLanguages.find("zh-hans")?.name)
        assertEquals("Chinese (Traditional)", LyricsTranslationLanguages.find("zh-Hant")?.name)
        assertEquals("Hindi", LyricsTranslationLanguages.find("HI")?.name)
        assertEquals("Translate", LyricsTranslationLanguages.label(null))
    }

    @Test fun clearingDuringAnInFlightRequestCannotRepopulateTheCache() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val client = HttpClient(MockEngine {
            calls.incrementAndGet()
            started.complete(Unit)
            release.await()
            respond(googleResponse("Bonjour"), HttpStatusCode.OK, jsonHeaders())
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client)
            val inFlight = async { translator.translate(listOf("Hello"), "fr") }
            kotlinx.coroutines.withTimeout(5_000L) { started.await() }
            translator.clearCache()
            release.complete(Unit)
            inFlight.await()
            assertIs<LyricsTranslationResult.Translated>(translator.translate(listOf("Hello"), "fr"))
            assertEquals(2, calls.get())
        } finally { client.close() }
    }

    @Test fun rejectOversizedLinesAndBoundMalformedBatchFallback() = runBlocking<Unit> {
        val calls = AtomicInteger()
        val client = HttpClient(MockEngine {
            calls.incrementAndGet()
            respond(googleResponse("broken markers"), HttpStatusCode.OK, jsonHeaders())
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client)
            assertEquals(LyricsTranslationResult.Unavailable, translator.translate(listOf("a".repeat(3501)), "hi"))
            assertEquals(0, calls.get())
            assertEquals(LyricsTranslationResult.Unavailable, translator.translate(List(40) { "Line $it" }, "hi"))
            // At most primary + one multi-q batch request; never 40 single-line calls.
            assertEquals(2, calls.get())
        } finally { client.close() }
    }

    @Test fun providerRefusalsBlockAlternateRoutesAndRespectRetryAfter() = runBlocking<Unit> {
        for (status in listOf(HttpStatusCode.Forbidden, HttpStatusCode.TooManyRequests)) {
            var nowMs = 0L
            val hosts = mutableListOf<String>()
            val client = HttpClient(MockEngine { request ->
                hosts += request.url.host
                respond("", status, headersOf(HttpHeaders.RetryAfter, "120"))
            }) { install(HttpTimeout) }
            try {
                val translator = LyricsTranslator(client, now = { nowMs })
                assertEquals(LyricsTranslationResult.RateLimited, translator.translate(listOf("A", "B"), "es"))
                nowMs += 90_000L
                assertEquals(LyricsTranslationResult.RateLimited, translator.translate(listOf("A", "B"), "es", force = true))
                assertEquals(listOf("translate.googleapis.com"), hosts)
            } finally { client.close() }
        }
    }

    @Test fun failsOverToMultiQEndpointOnServerFailureAndBacksOffUntilRetry() = runBlocking<Unit> {
        var nowMs = 10_000L
        val primaryCalls = AtomicInteger()
        val fallbackCalls = AtomicInteger()
        var failFallback = false
        val client = HttpClient(MockEngine { request ->
            when {
                request.url.host == "clients5.google.com" -> {
                    fallbackCalls.incrementAndGet()
                    if (failFallback) respond("", HttpStatusCode.ServiceUnavailable)
                    else {
                        val qs = formBody(request).split('&')
                            .filter { it.startsWith("q=") }
                            .map { URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                        val body = buildJsonArray {
                            qs.forEach { q ->
                                add(buildJsonArray {
                                    add(JsonPrimitive("tr:$q"))
                                    add(JsonPrimitive("en"))
                                })
                            }
                        }.toString()
                        respond(body, HttpStatusCode.OK, jsonHeaders())
                    }
                }
                else -> {
                    primaryCalls.incrementAndGet()
                    respond("", HttpStatusCode.ServiceUnavailable)
                }
            }
        }) { install(HttpTimeout) }
        try {
            val translator = LyricsTranslator(client, now = { nowMs })
            val first = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(listOf("One", "Two"), "es"),
            )
            assertEquals(listOf("tr:One", "tr:Two"), first.lines)
            assertEquals(1, primaryCalls.get())
            assertEquals(1, fallbackCalls.get())

            // Both endpoints refuse -> RateLimited, and subsequent call skips network during backoff.
            failFallback = true
            assertEquals(LyricsTranslationResult.RateLimited, translator.translate(listOf("Three", "Four"), "es"))
            assertEquals(1, primaryCalls.get())
            assertEquals(2, fallbackCalls.get())
            assertEquals(LyricsTranslationResult.RateLimited, translator.translate(listOf("Three", "Four"), "es"))
            assertEquals(1, primaryCalls.get())
            assertEquals(2, fallbackCalls.get())

            // Explicit retry wakes resting endpoints.
            failFallback = false
            val retried = assertIs<LyricsTranslationResult.Translated>(
                translator.translate(listOf("Three", "Four"), "es", force = true),
            )
            assertEquals(listOf("tr:Three", "tr:Four"), retried.lines)
            assertEquals(2, primaryCalls.get())
            assertEquals(3, fallbackCalls.get())
        } finally { client.close() }
    }

    @Test fun retriesLargeBatchWithMultiQEndpointWhenMarkersAreLost() = runBlocking<Unit> {
        val primaryCalls = AtomicInteger()
        val fallbackCalls = AtomicInteger()
        val client = HttpClient(MockEngine { request ->
            if (request.url.host == "clients5.google.com") {
                fallbackCalls.incrementAndGet()
                val qs = formBody(request).split('&')
                    .filter { it.startsWith("q=") }
                    .map { URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
                val body = buildJsonArray {
                    qs.forEach { q ->
                        add(buildJsonArray {
                            add(JsonPrimitive("es:$q"))
                            add(JsonPrimitive("en"))
                        })
                    }
                }.toString()
                respond(body, HttpStatusCode.OK, jsonHeaders())
            } else {
                primaryCalls.incrementAndGet()
                respond(googleResponse("markers vanished", "en"), HttpStatusCode.OK, jsonHeaders())
            }
        }) { install(HttpTimeout) }
        try {
            val lines = List(20) { "Line $it" }
            val result = assertIs<LyricsTranslationResult.Translated>(
                LyricsTranslator(client).translate(lines, "es"),
            )
            assertEquals(lines.map { "es:$it" }, result.lines)
            assertEquals(1, primaryCalls.get())
            assertEquals(1, fallbackCalls.get())
        } finally { client.close() }
    }

    @Test fun retriesLatinScriptRomanizedLyricsViaInputToolsOnlyWhenBetter() = runBlocking<Unit> {
        var inputToolsCalls = 0
        val client = HttpClient(MockEngine { request ->
            val form = formBody(request)
            when {
                request.url.host == "inputtools.google.com" -> {
                    inputToolsCalls++
                    val text = formField(form, "text").orEmpty()
                    val marker = "\uE0000001\uE001"
                    val native = if (marker in text) "तेरा होने लगा हूँ\n$marker\nदिल धड़कने लगा" else "तेरा होने लगा हूँ"
                    val body = buildJsonArray {
                        add(JsonPrimitive("SUCCESS"))
                        add(buildJsonArray {
                            add(buildJsonArray {
                                add(JsonPrimitive(text))
                                add(buildJsonArray { add(JsonPrimitive(native)) })
                            })
                        })
                    }.toString()
                    respond(body, HttpStatusCode.OK, jsonHeaders())
                }
                else -> {
                    val q = formField(form, "q").orEmpty()
                    if (q.any { it in '\u0900'..'\u097F' }) {
                        val marker = "\uE0000001\uE001"
                        respond(googleResponse("I am becoming yours\n$marker\nMy heart started beating", "hi"), HttpStatusCode.OK, jsonHeaders())
                    } else {
                        // Simulate Latin-script Hinglish surviving untouched.
                        respond(googleResponse(q, "hi"), HttpStatusCode.OK, jsonHeaders())
                    }
                }
            }
        }) { install(HttpTimeout) }
        try {
            val result = assertIs<LyricsTranslationResult.Translated>(
                LyricsTranslator(client).translate(listOf("tera hone laga hoon", "dil dhadakne laga"), "en"),
            )
            assertEquals(1, inputToolsCalls)
            assertEquals(listOf("I am becoming yours", "My heart started beating"), result.lines)
            assertEquals("hi", result.sourceLanguage)
        } finally { client.close() }
    }
}
