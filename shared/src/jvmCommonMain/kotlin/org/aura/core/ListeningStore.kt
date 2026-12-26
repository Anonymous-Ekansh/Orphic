package org.aura.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.serialization.json.Json

/** Private UI metadata only. Never persist resolved media URLs or request headers. */
class ListeningStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    fun read(): Listening = if (file.exists()) json.decodeFromString(file.readText()) else Listening()
    fun write(value: Listening) {
        val pending = File(file.parentFile, file.name + ".new")
        pending.writeText(json.encodeToString(Listening.serializer(), value))
        Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE)
    }
}
