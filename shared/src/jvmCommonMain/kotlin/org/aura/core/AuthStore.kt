package org.aura.core

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Dedicated encrypted persistence for optional account credentials.
 * Stored separately from `listening.json` so user backups and diagnostic logs can never leak secrets.
 */
class AuthStore(
    private val file: File,
    private val cipher: SecretCipher,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): AuthSession? {
        if (!file.exists()) return null
        return try {
            val sealed = file.readBytes()
            if (sealed.isEmpty()) return null
            val plain = cipher.decrypt(sealed)
            val session = json.decodeFromString(AuthSession.serializer(), plain.toString(Charsets.UTF_8))
            if (!CookieTools.hasAuthCookie(session.cookie)) {
                clear()
                null
            } else {
                session
            }
        } catch (_: Exception) {
            // Unreadable or invalidated keystore entry: fail closed and clear stale ciphertext.
            clear()
            null
        }
    }

    fun save(session: AuthSession) {
        require(CookieTools.hasAuthCookie(session.cookie)) { "Missing required session cookie" }
        val encoded = json.encodeToString(AuthSession.serializer(), session).toByteArray(Charsets.UTF_8)
        val sealed = cipher.encrypt(encoded)
        file.parentFile?.mkdirs()
        val pending = File(file.parentFile, "${file.name}.tmp")
        pending.writeBytes(sealed)
        try {
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(pending.toPath(), file.toPath(), REPLACE_EXISTING)
        }
    }

    fun clear() {
        runCatching { file.delete() }
        runCatching { File(file.parentFile, "${file.name}.tmp").delete() }
    }
}
