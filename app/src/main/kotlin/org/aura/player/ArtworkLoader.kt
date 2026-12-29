package org.aura.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import okhttp3.OkHttpClient
import okhttp3.Request
import org.aura.core.BROWSER_USER_AGENT
import org.aura.core.writeAtomic
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Unified album artwork loader shared by Media3 notifications, lockscreen, Bluetooth,
 * home-screen widgets, and dynamic theming.
 *
 * Supports:
 * - `http://` & `https://` via the app's OkHttpClient with browser User-Agent & YouTube thumbnail fallback
 * - `file://` local cover files saved by LocalAudio
 * - `content://` URIs (with MediaMetadataRetriever embeddedPicture fallback)
 *
 * Backed by an in-memory LRU cache (max 24 decoded bitmaps) plus a compact disk cache.
 * Failures are logged (host/scheme only) and never permanently cached so retries self-heal.
 */
class ArtworkLoader(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val diagnostics: (String) -> Unit = {},
) {
    private val memory = object : LruCache<String, Bitmap>(24) {}
    private val diskDir = File(context.cacheDir, "artwork_cache").apply { mkdirs() }
    private val ioPool: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2))

    fun getCached(uriString: String?): Bitmap? {
        if (uriString.isNullOrBlank()) return null
        val mem = memory.get(uriString)
        if (mem != null && !mem.isRecycled) return mem
        if (mem != null) memory.remove(uriString)
        return null
    }

    /** Loads a decoded bitmap synchronously (call from background thread). Returns null on failure. */
    fun loadBlocking(uriString: String?, maxDim: Int = 512): Bitmap? {
        if (uriString.isNullOrBlank()) return null
        getCached(uriString)?.let { return it }

        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val bytes = when (uri.scheme?.lowercase()) {
            "file" -> runCatching {
                val path = uri.path ?: return null
                File(path).takeIf { it.isFile && it.length() in 1..8_000_000 }?.readBytes()
            }.getOrNull()
            "content" -> readContentBytes(uri)
            "https", "http" -> loadRemoteBytes(uriString)
            else -> null
        }
        if (bytes == null || bytes.isEmpty()) {
            diagnostics("stage=artwork_miss scheme=${uri.scheme ?: "-"} host=${uri.host ?: "-"}")
            return null
        }
        val decoded = decodeBounded(bytes, maxDim)
        if (decoded == null) {
            diagnostics("stage=artwork_decode_fail scheme=${uri.scheme ?: "-"} host=${uri.host ?: "-"}")
            return null
        }
        memory.put(uriString, decoded)
        return decoded
    }

    /** Returns a Media3 BitmapLoader backed by this shared cache and OkHttp stack. */
    @OptIn(UnstableApi::class)
    fun asMedia3Loader(): BitmapLoader = object : BitmapLoader {
        override fun supportsMimeType(mimeType: String): Boolean =
            mimeType.startsWith("image/")

        override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
            ioPool.submit(Callable {
                decodeBounded(data, 512) ?: error("Unable to decode artwork bytes")
            })

        override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
            ioPool.submit(Callable {
                loadBlocking(uri.toString(), 512) ?: error("Unable to load artwork")
            })
    }

    private fun readContentBytes(uri: Uri): ByteArray? {
        val streamBytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        if (streamBytes != null && streamBytes.isNotEmpty()) return streamBytes
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }

    private fun loadRemoteBytes(url: String): ByteArray? {
        val cacheFile = diskFile(url)
        if (cacheFile.isFile && cacheFile.length() > 256L) {
            val disk = runCatching { cacheFile.readBytes() }.getOrNull()
            if (disk != null && disk.isNotEmpty()) return disk
        }

        val candidates = buildCandidateUrls(url)
        for (candidate in candidates) {
            val fetched = runCatching {
                val req = Request.Builder()
                    .url(candidate)
                    .header("User-Agent", BROWSER_USER_AGENT)
                    .header("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8")
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val body = res.body?.bytes() ?: return@use null
                    if (body.size < 256 || body.size > 6_000_000) return@use null
                    body
                }
            }.getOrNull()
            if (fetched != null) {
                runCatching { writeAtomic(cacheFile, fetched) }
                trimDiskCache()
                return fetched
            }
        }
        return null
    }

    private fun buildCandidateUrls(url: String): List<String> {
        val list = mutableListOf(url)
        if (url.contains("i.ytimg.com/vi/") && url.contains("/maxresdefault.jpg")) {
            list += url.replace("/maxresdefault.jpg", "/sddefault.jpg")
            list += url.replace("/maxresdefault.jpg", "/hqdefault.jpg")
        } else if (url.contains("i.ytimg.com/vi/") && url.contains("/sddefault.jpg")) {
            list += url.replace("/sddefault.jpg", "/hqdefault.jpg")
        }
        return list.distinct()
    }

    private fun decodeBounded(bytes: ByteArray, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    private fun diskFile(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }.take(32)
        return File(diskDir, name)
    }

    private fun trimDiskCache() {
        runCatching {
            val files = diskDir.listFiles()?.filter { it.isFile } ?: return
            if (files.size <= 64) return
            files.sortedBy { it.lastModified() }.take(files.size - 48).forEach { it.delete() }
        }
    }
}
