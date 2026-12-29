package org.aura.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Sync a unique sibling before publishing it. Fail closed if atomic replacement is unsupported. */
fun writeAtomic(file: File, bytes: ByteArray) {
    val parent = requireNotNull(file.absoluteFile.parentFile)
    if (!parent.exists()) parent.mkdirs()
    val pending = File.createTempFile(".${file.name}.", ".tmp", parent)
    try {
        pending.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(pending.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        pending.delete()
    }
}

fun writeAtomicText(file: File, text: String) = writeAtomic(file, text.encodeToByteArray())

/** Returns true only when [candidate] resolves inside [rootDir] after following symlinks and `..`. */
fun isOwnedFile(rootDir: File, candidate: File): Boolean = runCatching {
    val root = rootDir.canonicalPath
    val target = candidate.canonicalPath
    target.startsWith(root + File.separator)
}.getOrDefault(false)
