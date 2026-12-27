package org.aura.core

import java.io.File
import kotlinx.serialization.json.Json

/** Per-install profile, deliberately independent of music preference imports and exports. */
class ListenerProfileStore(private val file: File, private val cipher: SecretCipher) {
    fun load(): ListenerProfile? {
        if (!file.isFile) return null
        return Json.decodeFromString(ListenerProfile.serializer(), cipher.decrypt(file.readBytes()).decodeToString())
    }

    fun save(profile: ListenerProfile) {
        val bytes = Json.encodeToString(ListenerProfile.serializer(), profile).encodeToByteArray()
        writeAtomic(file, cipher.encrypt(bytes))
    }
}
