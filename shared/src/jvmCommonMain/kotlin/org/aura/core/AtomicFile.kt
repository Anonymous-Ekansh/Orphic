package org.aura.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * Writes [bytes] to [file] via a sibling temp file so crashes never leave truncated data.
 * Creates missing parent directories and falls back cleanly if atomic rename is unsupported.
 */
fun writeAtomic(file: File, bytes: ByteArray) {
    val parent = file.parentFile
    if (parent != null && !parent.exists()) parent.mkdirs()
    val pending = File(parent, "${file.name}.tmp")
    try {
        pending.writeBytes(bytes)
        try {
            Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(pending.toPath(), file.toPath(), REPLACE_EXISTING)
        }
    } catch (error: Exception) {
        runCatching { pending.delete() }
        throw error
    }
}

fun writeAtomicText(file: File, text: String) = writeAtomic(file, text.encodeToByteArray())

/** Returns true only when [candidate] resolves inside [rootDir] after following symlinks and `..`. */
fun isOwnedFile(rootDir: File, candidate: File): Boolean = runCatching {
    val root = rootDir.canonicalPath
    val target = candidate.canonicalPath
    target.startsWith(root + File.separator)
}.getOrDefault(false)
