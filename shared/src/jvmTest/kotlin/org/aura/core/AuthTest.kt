package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.*

private class TestCipher : SecretCipher {
    override fun encrypt(plain: ByteArray): ByteArray = ByteArray(plain.size) { i -> (plain[i].toInt() xor 0x5A).toByte() }
    override fun decrypt(sealed: ByteArray): ByteArray = ByteArray(sealed.size) { i -> (sealed[i].toInt() xor 0x5A).toByte() }
}

class AuthTest {
    @Test
    fun cookieMergeAndAuthDetectionWork() {
        val merged = CookieTools.merge(
            listOf(
                "PREF=f6=40000; SAPISID=first_val; empty=",
                "SAPISID=final_val; SID=abc123",
            )
        )
        assertEquals("final_val", merged["SAPISID"])
        assertEquals("abc123", merged["SID"])
        assertFalse(merged.containsKey("empty"))

        val header = CookieTools.format(merged)
        assertTrue(CookieTools.hasAuthCookie(header))
        assertFalse(CookieTools.hasAuthCookie("PREF=123; VISITOR_INFO1_LIVE=xyz"))
        assertEquals("SAPISIDHASH" to "final_val", CookieTools.primarySapisid(header))
        assertEquals("SAPISID3PHASH" to "sec3", CookieTools.primarySapisid("__Secure-3PAPISID=sec3"))
    }

    @Test
    fun dataSyncAndSignInHostValidationWork() {
        assertEquals("104299", CookieTools.normalizeDataSyncId("104299||extra"))
        assertNull(CookieTools.normalizeDataSyncId("   "))
        assertNull(CookieTools.normalizeDataSyncId("null"))

        assertTrue(CookieTools.isAllowedSignInHost("accounts.google.com"))
        assertTrue(CookieTools.isAllowedSignInHost("music.youtube.com"))
        assertTrue(CookieTools.isAllowedSignInHost("consent.youtube.com"))
        assertFalse(CookieTools.isAllowedSignInHost("evil-example.com"))
        assertFalse(CookieTools.isAllowedSignInHost("youtube.com.attacker.net"))
        assertFalse(CookieTools.isAllowedSignInHost(null))
    }

    @Test
    fun emailMaskingProtectsLocalPart() {
        assertEquals("a•••@example.com", AccountProfile("Anant", email = "anant@example.com").maskedEmail())
        assertNull(AccountProfile("Anant", email = null).maskedEmail())
        assertNull(AccountProfile("Anant", email = "not-an-email").maskedEmail())
    }

    @Test
    fun authSigningMatchesExpectedSha1Format() {
        val header = AuthSigning.authorizationHeader(
            cookieHeader = "SAPISID=demo_secret",
            origin = "https://music.youtube.com",
            epochSeconds = 1_700_000_000L,
        )
        assertNotNull(header)
        assertTrue(header.startsWith("SAPISIDHASH 1700000000_"))
        val expectedDigest = AuthSigning.sha1Hex("1700000000 demo_secret https://music.youtube.com")
        assertEquals("SAPISIDHASH 1700000000_$expectedDigest", header)
    }

    @Test
    fun accountMenuParserReadsProfileAndDataSyncId() {
        val raw = """
            {
              "responseContext": {
                "serviceTrackingParams": [
                  { "params": [ { "key": "dataSyncId", "value": "998877||tail" } ] }
                ]
              },
              "actions": [
                {
                  "openPopupAction": {
                    "popup": {
                      "multiPageMenuRenderer": {
                        "header": {
                          "activeAccountHeaderRenderer": {
                            "accountName": { "runs": [ { "text": "Orphic Listener" } ] },
                            "email": { "simpleText": "listener@orphic.app" },
                            "channelHandle": { "runs": [ { "text": "@orphiclistener" } ] },
                            "accountPhoto": {
                              "thumbnails": [
                                { "url": "https://lh3.googleusercontent.com/avatar=s88" }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val obj = Json.parseToJsonElement(raw) as JsonObject
        val profile = AccountMenuParser.parseProfile(obj, connectedAtMs = 42L)
        assertNotNull(profile)
        assertEquals("Orphic Listener", profile.name)
        assertEquals("listener@orphic.app", profile.email)
        assertEquals("@orphiclistener", profile.handle)
        assertEquals("https://lh3.googleusercontent.com/avatar=s88", profile.avatarUrl)
        assertEquals(42L, profile.connectedAtMs)
        assertEquals("998877", AccountMenuParser.extractDataSyncId(obj))
    }

    @Test
    fun authStorePersistsEncryptedAndRecoversFromCorruption() {
        val dir = Files.createTempDirectory("orphic-auth-test").toFile()
        try {
            val target = File(dir, "auth_session.bin")
            val store = AuthStore(target, TestCipher())
            val session = AuthSession(
                cookie = "SAPISID=secret_value; SID=sid_value",
                visitorData = "CgtVisitorData123",
                dataSyncId = "12345",
                profile = AccountProfile("Listener", handle = "@l", email = "l@example.com", connectedAtMs = 100L),
            )
            store.save(session)
            assertTrue(target.exists())
            // Raw file must not contain plaintext cookie value.
            assertFalse(target.readBytes().toString(Charsets.UTF_8).contains("secret_value"))

            val loaded = store.load()
            assertEquals(session, loaded)

            // Corrupt file fails closed and clears cleanly.
            target.writeBytes(byteArrayOf(0x01, 0x02, 0x03))
            assertNull(store.load())
            assertFalse(target.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun authClientVerifiesAndRedactsDiagnostics() = runBlocking {
        val logs = mutableListOf<String>()
        var capturedAuthHeader: String? = null
        val engine = MockEngine { request ->
            capturedAuthHeader = request.headers[HttpHeaders.Authorization]
            respond(
                content = """
                    {
                      "actions": [{
                        "openPopupAction": {
                          "popup": {
                            "multiPageMenuRenderer": {
                              "header": {
                                "activeAccountHeaderRenderer": {
                                  "accountName": { "simpleText": "Anant" },
                                  "email": { "simpleText": "a@example.com" }
                                }
                              }
                            }
                          }
                        }
                      }]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = InnerTubeAuthClient(HttpClient(engine), { 1_700_000_000_000L }) { logs += it }
        val result = client.verifySession(cookie = "SAPISID=top_secret_cookie", visitorData = "CgtVisitorToken")
        assertTrue(result is AuthVerificationResult.Verified)
        assertEquals("Anant", result.session.profile.name)
        assertTrue(capturedAuthHeader?.startsWith("SAPISIDHASH 1700000000_") == true)
        assertTrue(logs.none { it.contains("top_secret_cookie") || it.contains("SAPISIDHASH") || it.contains("CgtVisitorToken") })
    }

    @Test
    fun authClientRejectsDeclinedOrMissingCookies() = runBlocking {
        val engine = MockEngine {
            respond("unauthorized", status = HttpStatusCode.Unauthorized)
        }
        val client = InnerTubeAuthClient(HttpClient(engine), { 1_700_000_000_000L })
        val missing = client.verifySession("PREF=only_pref")
        assertTrue(missing is AuthVerificationResult.Rejected)

        val declined = client.verifySession("SAPISID=expired_cookie")
        assertTrue(declined is AuthVerificationResult.Rejected)
    }
}
