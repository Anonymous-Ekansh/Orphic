package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class GraphClientsTest {
    @Test fun wikidataResolvesP434MbidAndP136GenresSkippingNonMusicEntities() = runBlocking {
        val mock = MockEngine { req ->
            val url = req.url.toString()
            when {
                url.contains("wbsearchentities") -> respond(
                    content = """{"search":[{"id":"Q100","label":"Future"},{"id":"Q3445057","label":"Future"}]}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                url.contains("wbgetentities") && url.contains("props=claims") -> respond(
                    content = """
                        {
                          "entities": {
                            "Q100": {"claims": {}},
                            "Q3445057": {
                              "claims": {
                                "P434": [{"mainsnak": {"datavalue": {"value": "48262E82-DB9F-4A92-B650-DFEF979B73EC"}}}],
                                "P136": [
                                  {"mainsnak": {"datavalue": {"value": {"id": "Q11401"}}}},
                                  {"mainsnak": {"datavalue": {"value": {"id": "Q1269524"}}}}
                                ]
                              }
                            }
                          }
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                url.contains("wbgetentities") && url.contains("props=labels") -> respond(
                    content = """
                        {
                          "entities": {
                            "Q11401": {"labels": {"en": {"value": "hip-hop music"}}},
                            "Q1269524": {"labels": {"en": {"value": "trap music"}}}
                          }
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                else -> respond("", HttpStatusCode.NotFound)
            }
        }
        val client = WikidataMbidClient(HttpClient(mock))
        val info = assertNotNull(client.resolveArtistInfo("Future"))
        assertEquals("48262e82-db9f-4a92-b650-dfef979b73ec", info.mbid)
        assertEquals(listOf("hip-hop", "trap"), info.genres)
    }

    @Test fun listenBrainzLabsParsesTopLevelArrayAndNormalizesScores() = runBlocking {
        val payload = """
            [
              {"name":"Arctic Monkeys","score":5549,"artist_mbid":"ada7a83c-e3e1-40f1-93f9-3e73dbc9298a"},
              {"name":"MGMT","score":4899,"artist_mbid":"c485632c-b784-4ee9-8ea1-c5fb365681fc"},
              {"name":"Tame Impala","score":9999,"artist_mbid":"63aa26c3-d59b-4da4-84ac-716b54f1ef4d"},
              {"name":"YouTube","score":500,"artist_mbid":"00000000-0000-0000-0000-000000000000"}
            ]
        """.trimIndent()
        val mock = MockEngine {
            respond(
                content = payload,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ListenBrainzLabsClient(HttpClient(mock))
        val edges = client.similarArtists("63aa26c3-d59b-4da4-84ac-716b54f1ef4d", "Tame Impala")
        assertEquals(listOf("Arctic Monkeys", "MGMT"), edges.map { it.targetName })
        assertEquals(1.0, edges.first().weight, 0.001)
        assertTrue(edges[1].weight in 0.9..1.0)
        assertEquals(RecommendationSource.ListenBrainzSimilar, edges.first().source)
    }

    @Test fun listenBrainzPersonalRecsHandles200And204() = runBlocking {
        var nextStatus = HttpStatusCode.OK
        val mock = MockEngine {
            if (nextStatus == HttpStatusCode.NoContent) {
                respond("", HttpStatusCode.NoContent)
            } else {
                respond(
                    content = """{"payload":{"mbids":[{"recording_mbid":"526bd613-fddd-4bd6-9137-ab709ac74cab","score":9.345}]}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val client = ListenBrainzClient(HttpClient(mock))
        val recs = client.fetchPersonalRecommendations("valid-token-123", "alice")
        assertEquals(1, recs.size)
        assertEquals("526bd613-fddd-4bd6-9137-ab709ac74cab", recs.first().recordingMbid)

        nextStatus = HttpStatusCode.NoContent
        assertTrue(client.fetchPersonalRecommendations("valid-token-123", "alice").isEmpty())
    }

    @Test fun graphCachePersistsHandlesNegativeCachingTtlAndCorruptFile() {
        val dir = Files.createTempDirectory("orphic-graph-cache").toFile()
        try {
            var now = 1_000_000L
            val file = File(dir, "graph_cache.json")
            val cache = GraphCache(file) { now }

            cache.putMbid("tame impala", "63aa26c3-d59b-4da4-84ac-716b54f1ef4d")
            cache.putMbid("obscure band", null)
            val edge = ArtistEdge("MGMT", RecommendationSource.ListenBrainzSimilar, 0.9, "Tame Impala")
            cache.putSimilarEdges("tame impala", listOf(edge))
            val hood = ArtistNeighborhood("spotify:artist:1", "Tame Impala", emptyList(), listOf("MGMT"))
            cache.putNeighborhood("tame impala", hood)

            // Reopen from disk.
            val reopened = GraphCache(file) { now }
            assertEquals("63aa26c3-d59b-4da4-84ac-716b54f1ef4d", reopened.getMbid("tame impala")?.mbid)
            assertNotNull(reopened.getMbid("obscure band"))
            assertNull(reopened.getMbid("obscure band")?.mbid)
            assertEquals(listOf("MGMT"), reopened.getSimilarEdges("tame impala")?.map { it.targetName })
            assertEquals(listOf("MGMT"), reopened.getNeighborhood("tame impala")?.relatedArtists)

            // Negative MBID cache expires at 7d while positive hit survives until 30d.
            now += GraphCache.MBID_MISS_TTL_MS + 1L
            assertNull(reopened.getMbid("obscure band"))
            assertNotNull(reopened.getMbid("tame impala"))
            assertNull(reopened.getNeighborhood("tame impala")) // 24h TTL expired

            // Corrupt file is deleted safely without throwing.
            file.writeText("{not-json")
            val recovered = GraphCache(file) { now }
            assertNull(recovered.getMbid("tame impala"))
            assertFalse(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
