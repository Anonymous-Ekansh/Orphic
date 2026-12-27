package org.aura.core

import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.security.MessageDigest

private const val AUTH_MUSIC_ORIGIN = "https://music.youtube.com"

/** Builds standard `SAPISIDHASH` authorization headers from captured session cookies. */
object AuthSigning {
    fun authorizationHeader(
        cookieHeader: String,
        origin: String = AUTH_MUSIC_ORIGIN,
        epochSeconds: Long,
    ): String? {
        val (scheme, secret) = CookieTools.primarySapisid(cookieHeader) ?: return null
        val digest = sha1Hex("$epochSeconds $secret $origin")
        return "$scheme ${epochSeconds}_$digest"
    }

    internal fun sha1Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val out = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xff
            out[i * 2] = hex[v ushr 4]
            out[i * 2 + 1] = hex[v and 0x0f]
        }
        return String(out)
    }
}

/** Parses YouTube Music's `account/account_menu` JSON response without storing raw payloads. */
internal object AccountMenuParser {
    private fun str(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun textOf(element: JsonElement?): String? = when (element) {
        is JsonObject -> str(element, "simpleText") ?: (element["runs"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let { run -> str(run, "text") } }
            ?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
        is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        else -> null
    }

    private fun findObject(element: JsonElement, key: String): JsonObject? = when (element) {
        is JsonObject -> (element[key] as? JsonObject) ?: element.values.firstNotNullOfOrNull { findObject(it, key) }
        is JsonArray -> element.firstNotNullOfOrNull { findObject(it, key) }
        else -> null
    }

    private fun firstThumbnailUrl(obj: JsonObject): String? {
        val thumbs = (obj["accountPhoto"] as? JsonObject)?.get("thumbnails") as? JsonArray ?: return null
        return thumbs.mapNotNull { item ->
            (item as? JsonObject)?.let { str(it, "url") }
        }.lastOrNull()?.takeIf { it.startsWith("https://") }
    }

    fun parseProfile(root: JsonObject, connectedAtMs: Long): AccountProfile? {
        val header = findObject(root, "activeAccountHeaderRenderer")
            ?: findObject(root, "accountItem")
            ?: return null
        val name = textOf(header["accountName"]) ?: return null
        val email = textOf(header["email"])
        val handle = textOf(header["channelHandle"])
        val avatar = firstThumbnailUrl(header)
        return AccountProfile(
            name = name,
            handle = handle,
            email = email,
            avatarUrl = avatar,
            connectedAtMs = connectedAtMs,
        )
    }

    fun extractDataSyncId(root: JsonObject): String? {
        val context = root["responseContext"] as? JsonObject ?: return null
        val services = context["serviceTrackingParams"] as? JsonArray ?: return null
        for (service in services) {
            val params = (service as? JsonObject)?.get("params") as? JsonArray ?: continue
            for (param in params) {
                val obj = param as? JsonObject ?: continue
                if (str(obj, "key") == "dataSyncId") {
                    CookieTools.normalizeDataSyncId(str(obj, "value"))?.let { return it }
                }
            }
        }
        return null
    }
}

sealed interface AuthVerificationResult {
    data class Verified(val session: AuthSession) : AuthVerificationResult
    data class Rejected(val message: String) : AuthVerificationResult
}

/**
 * Verifies a captured YouTube Music cookie session by fetching the active account profile.
 * Never logs cookies, Authorization headers, or raw account responses.
 */
class InnerTubeAuthClient(
    private val http: HttpClient,
    private val now: () -> Long,
    private val diagnostics: ((String) -> Unit)? = null,
) {
    suspend fun verifySession(
        cookie: String,
        visitorData: String? = null,
        dataSyncId: String? = null,
    ): AuthVerificationResult {
        val cleanCookies = CookieTools.merge(listOf(cookie))
        val normalizedCookie = CookieTools.format(cleanCookies)
        if (!CookieTools.hasAuthCookie(normalizedCookie)) {
            return AuthVerificationResult.Rejected("Sign-in didn’t finish. Please try again.")
        }
        val cleanVisitor = CookieTools.cleanToken(visitorData)
        val cleanSync = CookieTools.normalizeDataSyncId(dataSyncId)
        val authHeader = AuthSigning.authorizationHeader(
            cookieHeader = normalizedCookie,
            origin = AUTH_MUSIC_ORIGIN,
            epochSeconds = now() / 1000L,
        ) ?: return AuthVerificationResult.Rejected("Missing sign-in token.")

        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", YtClients.WEB_REMIX.name)
                    put("clientVersion", YtClients.WEB_REMIX.version)
                    put("hl", "en")
                    put("gl", "US")
                    if (cleanVisitor != null) put("visitorData", cleanVisitor)
                }
            }
        }

        val response = try {
            http.post("$AUTH_MUSIC_ORIGIN/youtubei/v1/account/account_menu?prettyPrint=false") {
                contentType(ContentType.Application.Json)
                header("Authorization", authHeader)
                header("Cookie", normalizedCookie)
                header("X-Goog-AuthUser", "0")
                header("X-Goog-Api-Format-Version", "1")
                header("X-YouTube-Client-Name", YtClients.WEB_REMIX.clientId)
                header("X-YouTube-Client-Version", YtClients.WEB_REMIX.version)
                if (cleanVisitor != null) header("X-Goog-Visitor-Id", cleanVisitor)
                header("Origin", AUTH_MUSIC_ORIGIN)
                header("X-Origin", AUTH_MUSIC_ORIGIN)
                header("Referer", "$AUTH_MUSIC_ORIGIN/")
                header(HttpHeaders.UserAgent, YtClients.WEB_REMIX.userAgent)
                setBody(body.toString())
                timeout {
                    connectTimeoutMillis = 8_000
                    requestTimeoutMillis = 15_000
                    socketTimeoutMillis = 15_000
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            diagnostics?.invoke("stage=auth_verify error=network")
            return AuthVerificationResult.Rejected("Couldn’t reach YouTube Music to verify your account.")
        }

        val status = response.status.value
        if (status !in 200..299) {
            diagnostics?.invoke("stage=auth_verify http=$status")
            return AuthVerificationResult.Rejected(
                if (status == 401 || status == 403) "Sign-in session was declined. Please sign in again."
                else "YouTube Music couldn’t verify your account right now (HTTP $status)."
            )
        }

        val root = runCatching { Json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
            ?: return AuthVerificationResult.Rejected("Unexpected response while verifying account.")
        val profile = AccountMenuParser.parseProfile(root, now())
            ?: return AuthVerificationResult.Rejected("Signed in, but couldn’t read your account profile.")
        val resolvedSync = AccountMenuParser.extractDataSyncId(root) ?: cleanSync

        diagnostics?.invoke("stage=auth_verify result=ok")
        return AuthVerificationResult.Verified(
            AuthSession(
                cookie = normalizedCookie,
                visitorData = cleanVisitor,
                dataSyncId = resolvedSync,
                profile = profile,
            )
        )
    }
}
