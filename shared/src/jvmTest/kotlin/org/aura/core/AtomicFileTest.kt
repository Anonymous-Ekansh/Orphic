package org.aura.core

import java.io.File
import java.nio.file.Files
import kotlin.test.*

class AtomicFileTest {
    private val fakeCipher = object : SecretCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(sealed: ByteArray): ByteArray = sealed.reversedArray()
    }

    @Test fun writeAtomicCreatesParentsOverwritesAndLeavesNoTempFile() {
        val dir = Files.createTempDirectory("orphic-atomic").toFile()
        try {
            val target = File(dir, "nested/state.json")
            writeAtomicText(target, """{"v":1}""")
            assertEquals("""{"v":1}""", target.readText())
            assertFalse(File(target.parentFile, "${target.name}.tmp").exists())

            writeAtomicText(target, """{"v":2}""")
            assertEquals("""{"v":2}""", target.readText())
            assertFalse(File(target.parentFile, "${target.name}.tmp").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun scrobbleAuthStoreClearsCorruptCiphertextAndRoundTrips() {
        val dir = Files.createTempDirectory("orphic-scrobble").toFile()
        try {
            val file = File(dir, "scrobble_session.bin")
            val store = ScrobbleAuthStore(file, fakeCipher)
            file.writeBytes(byteArrayOf(0x01, 0x02, 0x03))
            assertNull(store.load())
            assertFalse(file.exists())

            val session = ScrobbleSession("alice", "token-123456")
            store.save(session)
            assertEquals(session, store.load())
        } finally {
            dir.deleteRecursively()
        }
    }
}
