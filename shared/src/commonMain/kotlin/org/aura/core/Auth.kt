package org.aura.core

import kotlinx.serialization.Serializable

/**
 * Non-secret account profile safe to display in Compose UI.
 * Cookies and session tokens must never be copied into this model or into `listening.json`.
 */
@Serializable
data class AccountProfile(
    val name: String,
    val handle: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val connectedAtMs: Long = 0L,
) {
    /** Masks the local part of an email address for UI display (e.g. `a•••@example.com`). */
    fun maskedEmail(): String? {
        val raw = email?.trim()?.takeIf { it.contains('@') } ?: return null
        val local = raw.substringBefore('@')
        val domain = raw.substringAfter('@')
        if (local.isEmpty() || domain.isEmpty()) return null
        return "${local.first()}•••@$domain"
    }
}

/**
 * Secret session carrier kept strictly inside `shared`/`app` and encrypted at rest by [SecretCipher].
 */
@Serializable
data class AuthSession(
    val cookie: String,
    val visitorData: String? = null,
    val dataSyncId: String? = null,
    val profile: AccountProfile,
)

/** Public authentication state observed by the UI. Never carries raw cookies or tokens. */
sealed interface AuthState {
    data object SignedOut : AuthState
    data object Verifying : AuthState
    data class SignedIn(val profile: AccountProfile) : AuthState
    data class Failed(val reason: String) : AuthState
}

/** Platform-supplied authenticated encryption primitive for local credential storage. */
interface SecretCipher {
    fun encrypt(plain: ByteArray): ByteArray
    fun decrypt(sealed: ByteArray): ByteArray
}

/** Pure-Kotlin cookie and session field utilities shared across targets and tests. */
object CookieTools {
    private val AUTH_COOKIE_NAMES = setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

    /** Parses one or more `Cookie` header strings into an ordered map, keeping later non-blank values. */
    fun merge(headers: Iterable<String>): Map<String, String> {
        val merged = linkedMapOf<String, String>()
        for (rawHeader in headers) {
            if (rawHeader.isBlank()) continue
            for (segment in rawHeader.split(';')) {
                val eq = segment.indexOf('=')
                if (eq <= 0) continue
                val key = segment.substring(0, eq).trim()
                val value = segment.substring(eq + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    merged[key] = value
                }
            }
        }
        return merged
    }

    /** Formats a cookie map back into an HTTP `Cookie` header value. */
    fun format(cookies: Map<String, String>): String =
        cookies.entries.joinToString("; ") { (k, v) -> "$k=$v" }

    /** True only when a genuine Google/YouTube Music session cookie is present. */
    fun hasAuthCookie(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        val parsed = merge(listOf(cookieHeader))
        return AUTH_COOKIE_NAMES.any { name -> !parsed[name].isNullOrBlank() }
    }

    /** Returns the primary SAPISID-family secret used for request signing, if present. */
    fun primarySapisid(cookieHeader: String?): Pair<String, String>? {
        if (cookieHeader.isNullOrBlank()) return null
        val parsed = merge(listOf(cookieHeader))
        parsed["SAPISID"]?.let { return "SAPISIDHASH" to it }
        parsed["__Secure-1PAPISID"]?.let { return "SAPISID1PHASH" to it }
        parsed["__Secure-3PAPISID"]?.let { return "SAPISID3PHASH" to it }
        return null
    }

    /** Normalizes optional auth string tokens, rejecting blank values or literal `"null"`. */
    fun cleanToken(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        return trimmed.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    /**
     * Normalizes `dataSyncId` values returned by web config scripts, which can carry
     * a trailing `||` suffix separating account context segments.
     */
    fun normalizeDataSyncId(raw: String?): String? {
        val cleaned = cleanToken(raw) ?: return null
        val head = cleaned.substringBefore("||").trim()
        return head.takeIf { it.isNotEmpty() }
    }

    /** Allows WebView navigation only to HTTPS Google/YouTube sign-in hosts. */
    fun isAllowedSignInHost(host: String?): Boolean {
        val normalized = host?.trim()?.lowercase()?.removeSuffix(".") ?: return false
        return normalized == "accounts.google.com" ||
            normalized == "accounts.youtube.com" ||
            normalized == "myaccount.google.com" ||
            normalized == "consent.google.com" ||
            normalized == "consent.youtube.com" ||
            normalized == "youtube.com" ||
            normalized.endsWith(".youtube.com") ||
            normalized.endsWith(".google.com")
    }
}
