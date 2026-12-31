package org.aura.player

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import org.aura.core.DeviceLibrary
import org.aura.core.isOwnedFile
import org.aura.core.writeAtomic
import org.aura.db.AuraDatabase
import java.io.File
import java.util.UUID

class LocalAudio(private val context: Context, db: AuraDatabase) {
    private val resolver = context.contentResolver
    private val downloadsDir = File(context.filesDir, "downloads")

    fun isReadable(uri: String): Boolean = try {
        val parsed = Uri.parse(uri)
        when (parsed.scheme) {
            "file" -> parsed.path?.let { path ->
                val file = File(path)
                isOwnedFile(downloadsDir, file) && file.isFile && file.canRead() && file.length() > 0L
            } == true
            "content" -> resolver.openAssetFileDescriptor(parsed, "r")?.use { true } ?: false
            else -> false
        }
    } catch (_: Exception) {
        false
    }

    val library = DeviceLibrary(db, ::isReadable)

    fun add(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        val reader = MediaMetadataRetriever()
        try {
            val tagged = runCatching { reader.setDataSource(context, uri) }.isSuccess
            fun tag(key: Int) = if (tagged) runCatching { reader.extractMetadata(key)?.trim()?.ifEmpty { null } }
                .getOrNull() else null
            // Some document providers expose untagged ADTS AAC and FLAC without
            // HAS_AUDIO. Validate an actual audio track before persisting the grant.
            val duration = if (tag(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            else audioDuration(uri) ?: return false
            val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?: resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "Untitled"
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val artwork = runCatching { reader.embeddedPicture }.getOrNull()?.takeIf { it.size <= 4_000_000 }?.let {
                val cover = cover(uri)
                writeAtomic(cover, it)
                Uri.fromFile(cover).toString()
            }
            library.save(uri.toString(), title, tag(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: "Unknown artist",
                tag(MediaMetadataRetriever.METADATA_KEY_ALBUM), duration, artwork)
            return true
        } catch (_: Exception) {
            return false
        } finally {
            reader.release()
        }
    }

    private fun audioDuration(uri: Uri): Long? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                return if (format.containsKey(MediaFormat.KEY_DURATION))
                    format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L) / 1000 else 0L
            }
            return null
        } finally {
            extractor.release()
        }
    }

    private fun cover(uri: Uri) = File(context.filesDir, UUID.nameUUIDFromBytes(uri.toString().toByteArray()).toString())

    fun forget(id: String) {
        library.forget(id)
        val uri = Uri.parse(id)
        if (uri.scheme == "file") {
            val downloadsDir = File(context.filesDir, "downloads")
            uri.path?.let { path ->
                val audio = File(path)
                // Never delete files outside app-private downloads, even for restored/crafted URIs.
                if (isOwnedFile(downloadsDir, audio)) {
                    val stem = audio.nameWithoutExtension
                    runCatching { audio.delete() }
                    val art = File(downloadsDir, "$stem.art")
                    if (isOwnedFile(downloadsDir, art)) runCatching { art.delete() }
                }
            }
            return
        }
        cover(uri).delete()
        runCatching { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
