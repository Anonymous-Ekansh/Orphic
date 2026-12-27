package org.aura.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json

/** Per-install profile, deliberately independent of music preference imports and exports. */
class ListenerProfileStore(private val file: File, private val cipher: SecretCipher) {
    fun load(): ListenerProfile? {
        if (!file.isFile) return null
        return Json.decodeFromString(ListenerProfile.serializer(), cipher.decrypt(file.readBytes()).decodeToString())
    }

    fun save(profile: ListenerProfile) {
        val bytes = Json.encodeToString(ListenerProfile.serializer(), profile).encodeToByteArray()
        val pending = File(file.parentFile, file.name + ".tmp")
        pending.writeBytes(cipher.encrypt(bytes))
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
