package org.aura.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Minimal bounds-checked protobuf wire encoder (no external runtime dependency). */
internal class WireEncoder {
    private val buffer = ByteArrayOutputStream()

    fun bytes(field: Int, value: ByteArray) {
        tag(field, 2)
        varint(value.size.toLong())
        buffer.write(value)
    }

    fun text(field: Int, value: String) = bytes(field, value.encodeToByteArray())

    fun int32(field: Int, value: Int) {
        tag(field, 0)
        varint(value.toLong())
    }

    fun uint32(field: Int, value: Int) {
        tag(field, 0)
        varint(value.toLong() and 0xFFFFFFFFL)
    }

    fun int64(field: Int, value: Long) {
        tag(field, 0)
        varint(value)
    }

    fun toBytes(): ByteArray = buffer.toByteArray()

    private fun tag(field: Int, wireType: Int) =
        varint(((field shl 3) or wireType).toLong() and 0xFFFFFFFFL)

    private fun varint(raw: Long) {
        var current = raw
        while ((current and 0x7FL.inv()) != 0L) {
            buffer.write((current.toInt() and 0x7F) or 0x80)
            current = current ushr 7
        }
        buffer.write(current.toInt())
    }
}

internal inline fun wireMessage(build: WireEncoder.() -> Unit): ByteArray =
    WireEncoder().apply(build).toBytes()

/** Minimal bounds-checked protobuf wire decoder for Spotify client-token, login and rootlist payloads. */
internal class WireDecoder(raw: ByteArray) {
    private val varints = HashMap<Int, Long>()
    private val blocks = HashMap<Int, MutableList<ByteArray>>()

    init {
        var cursor = 0
        while (cursor < raw.size) {
            val (tag, afterTag) = readVarint(raw, cursor)
            cursor = afterTag
            val field = (tag ushr 3).toInt()
            when ((tag and 0x7L).toInt()) {
                0 -> {
                    val (value, next) = readVarint(raw, cursor)
                    varints[field] = value
                    cursor = next
                }
                1 -> {
                    require(cursor + 8 <= raw.size) { "Truncated fixed64 field $field" }
                    cursor += 8
                }
                2 -> {
                    val (lenLong, start) = readVarint(raw, cursor)
                    val len = lenLong.toInt()
                    require(len >= 0 && start + len <= raw.size) { "Invalid block length for field $field" }
                    blocks.getOrPut(field) { mutableListOf() }.add(raw.copyOfRange(start, start + len))
                    cursor = start + len
                }
                5 -> {
                    require(cursor + 4 <= raw.size) { "Truncated fixed32 field $field" }
                    cursor += 4
                }
                else -> throw IllegalArgumentException("Unsupported wire type")
            }
        }
    }

    fun varint(field: Int): Long? = varints[field]
    fun int(field: Int): Int? = varints[field]?.toInt()
    fun sint(field: Int): Int? = varints[field]?.toInt()?.let { (it ushr 1) xor -(it and 1) }
    fun bytes(field: Int): ByteArray? = blocks[field]?.lastOrNull()
    fun text(field: Int): String? = bytes(field)?.decodeToString()
    fun message(field: Int): WireDecoder? = bytes(field)?.let(::WireDecoder)
    fun messages(field: Int): List<WireDecoder> = blocks[field].orEmpty().map(::WireDecoder)

    private fun readVarint(src: ByteArray, start: Int): Pair<Long, Int> {
        var cursor = start
        var shift = 0
        var acc = 0L
        while (cursor < src.size && shift < 64) {
            val b = src[cursor++].toInt() and 0xFF
            acc = acc or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return acc to cursor
            shift += 7
        }
        throw IllegalArgumentException("Malformed varint")
    }
}

/** Multi-core cancellable SHA-1 trailing-zero Hashcash solver. */
internal object ProofOfWork {
    suspend fun solve(
        context: ByteArray,
        prefix: ByteArray,
        bits: Int,
        timeoutMs: Long = 25_000L,
    ): ByteArray = coroutineScope {
        require(bits in 0..40 && prefix.size in 1..256) { "Invalid challenge parameters" }
        val startMs = System.currentTimeMillis()
        val seed = ByteBuffer.wrap(MessageDigest.getInstance("SHA-1").digest(context)).getLong(12)
        val lanes = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val tasks = List(lanes) { lane ->
            async(Dispatchers.Default) {
                val sha = MessageDigest.getInstance("SHA-1")
                val input = prefix.copyOf(prefix.size + 16)
                val inputBuf = ByteBuffer.wrap(input)
                val digest = ByteArray(20)
                val digestBuf = ByteBuffer.wrap(digest)
                var counter = lane.toLong()
                var steps = 0
                while (true) {
                    if (steps++ and 1023 == 0) {
                        ensureActive()
                        if (System.currentTimeMillis() - startMs >= timeoutMs) {
                            throw ProviderFailureException(StreamFailure.Timeout, "Spotify verification timed out.")
                        }
                    }
                    inputBuf.putLong(prefix.size, seed + counter)
                    inputBuf.putLong(prefix.size + 8, counter)
                    sha.update(input)
                    sha.digest(digest, 0, digest.size)
                    if (java.lang.Long.numberOfTrailingZeros(digestBuf.getLong(12)) >= bits) {
                        return@async input.copyOfRange(prefix.size, input.size)
                    }
                    counter += lanes
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
        }
        try {
            select {
                tasks.forEach { task -> task.onAwait { it } }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } finally {
            tasks.forEach { it.cancel() }
        }
    }
}

/** Android client metadata payload sent during Spotify client-token negotiation. */
data class SpotifyDeviceProfile(
    val widthPx: Int = 1080,
    val heightPx: Int = 2400,
    val smallestWidthDp: Int = 411,
    val densityDpi: Int = 420,
    val osRelease: String = "15",
    val sdkInt: Int = 35,
    val device: String = "shiba",
    val model: String = "Pixel 8",
    val brand: String = "google",
    val manufacturer: String = "Google",
    val maxVolume: Int = 25,
) {
    val userAgent: String
        get() = "Spotify/$SPOTIFY_ANDROID_VERSION Android/$sdkInt ($model)"

    internal fun encode(): ByteArray = wireMessage {
        bytes(1, wireMessage {
            int32(1, widthPx)
            int32(2, heightPx)
            int32(3, smallestWidthDp)
            int32(4, densityDpi)
            int32(5, densityDpi)
        })
        text(2, osRelease)
        uint32(3, sdkInt)
        text(4, device)
        text(5, model)
        text(6, brand)
        text(7, manufacturer)
        uint32(8, maxVolume)
    }

    companion object {
        internal const val SPOTIFY_ANDROID_CLIENT_ID = "9a8d2f0ce77a4e248bb71fefcb557637"
        internal const val SPOTIFY_ANDROID_VERSION = "9.2.0.26"
        internal const val SPOTIFY_ANDROID_PLATFORM = "Android"
    }
}
