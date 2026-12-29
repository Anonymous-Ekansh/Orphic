package org.aura.player

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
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
    val library = DeviceLibrary(db) { uri ->
        try {
            val parsed = Uri.parse(uri)
            if (parsed.scheme == "file") parsed.path?.let { File(it).isFile } == true
            else resolver.openAssetFileDescriptor(parsed, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    fun add(uri: Uri): Boolean {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            fun tag(key: Int) = reader.extractMetadata(key)?.trim()?.ifEmpty { null }
            if (tag(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) != "yes") return false
            val duration = tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?: resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                } ?: "Untitled"
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val artwork = reader.embeddedPicture?.takeIf { it.size <= 4_000_000 }?.let {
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
