package org.aura.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.serialization.json.Json

/** Private UI metadata only. Never persist resolved media URLs or request headers. */
class ListeningStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    fun read(): Listening = if (file.exists()) decode(file.readText()) else Listening(setupComplete = false)
    fun encode(value: Listening): String = json.encodeToString(Listening.serializer(), value)
    fun decode(text: String): Listening = json.decodeFromString(Listening.serializer(), text)
    fun write(value: Listening) {
        val pending = File(file.parentFile, file.name + ".new")
        pending.writeText(encode(value))
        Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE)
    }
}
