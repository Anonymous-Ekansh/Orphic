package org.aura.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.aura.core.*

private const val QUEUE_MODE = "org.aura.player.queueMode"

internal fun MediaItem.queueMode(): QueueMode {
    val name = mediaMetadata.extras?.getString(QUEUE_MODE)
    return QueueMode.entries.firstOrNull { it.name == name } ?: QueueMode.Standard
}

private fun streamUri(track: Track, mode: QueueMode): Uri = when (track.provider) {
    YouTubeProvider.NAME -> if (mode == QueueMode.Offline) Uri.parse("aura://offline/" + track.id)
        else Uri.parse("aura://youtube/${track.id}")
    SpotifyProvider.NAME -> Uri.parse("aura://spotify/${track.id}").buildUpon()
        .appendQueryParameter("title", track.title)
        .appendQueryParameter("artist", track.artist.name)
        .apply {
            if (track.durationMs > 0L) appendQueryParameter("duration", track.durationMs.toString())
            track.album?.title?.let { appendQueryParameter("album", it) }
            track.artwork?.takeIf { mode != QueueMode.Offline || it.startsWith("file://") || it.startsWith("content://") }
                ?.let { appendQueryParameter("artwork", it) }
            if (mode == QueueMode.Offline) appendQueryParameter("offline", "1")
        }
        .build()
    else -> Uri.parse(track.id)
}

internal const val SHUFFLE_REQUEST = "org.aura.player.shuffleRequest"

internal fun item(track: Track): MediaItem = item(track, null)

internal fun item(track: Track, shuffleRequest: String?, mode: QueueMode = QueueMode.Standard): MediaItem {
    val uri = streamUri(track, mode)
    val artwork = track.artwork?.takeIf { it.isNotBlank() }?.let(Uri::parse)?.takeIf {
        mode != QueueMode.Offline || it.scheme == "file" || it.scheme == "content"
    }
    val extras = Bundle().apply {
        if (mode != QueueMode.Standard) putString(QUEUE_MODE, mode.name)
        if (shuffleRequest != null) putString(SHUFFLE_REQUEST, shuffleRequest)
        putString("trackId", track.id)
        putString("provider", track.provider)
        putString("availability", track.availability.name)
        putLong("duration", track.durationMs)
        putString("album", track.album?.title)
        track.credit?.let {
            putString("sourcePage", it.page)
            putString("license", it.license)
            putString("licenseUrl", it.licenseUrl)
        }
    }
    return MediaItem.Builder().setMediaId("${track.provider}:${track.id}")
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist.name)
            .setAlbumTitle(track.album?.title).setArtworkUri(artwork)
            .setExtras(extras).build())
        .build()
}

internal fun MediaItem.asTrack(): Track = with(mediaMetadata) {
    Track(
        id = extras?.getString("trackId") ?: mediaId,
        provider = extras?.getString("provider").orEmpty(),
        title = title.toString(),
        artist = Artist(artist.toString()),
        album = (extras?.getString("album") ?: albumTitle?.toString())?.let { Album(it) },
        durationMs = extras?.getLong("duration") ?: 0,
        artwork = artworkUri?.toString(),
        availability = Availability.entries.firstOrNull {
            it.name == extras?.getString("availability")
        } ?: Availability.MetadataOnly,
        credit = extras?.getString("sourcePage")?.let {
            Credit(it, extras?.getString("license"), extras?.getString("licenseUrl"))
        },
    )
}

internal fun androidx.media3.common.Player.playOrder(shuffled: Boolean = shuffleModeEnabled): List<Int> {
    val timeline = currentTimeline
    var index = timeline.getFirstWindowIndex(shuffled)
    return List(timeline.windowCount) {
        val current = index
        index = timeline.getNextWindowIndex(current, androidx.media3.common.Player.REPEAT_MODE_OFF, shuffled)
        current
    }
}

internal fun MediaItem.playable(root: java.io.File): MediaItem? {
    val uri = requestMetadata.mediaUri ?: return null
    val track = asTrack()
    if (mediaId != downloadKey(track) || uri != streamUri(track, queueMode())) return null
    val allowed = when (track.provider) {
        "Device" -> track.availability == Availability.Local && (uri.scheme == "content" ||
            (uri.scheme == "file" && isOwnedFile(root, java.io.File(uri.path.orEmpty()))))
        YouTubeProvider.NAME -> track.availability == Availability.Stream &&
            Regex("[A-Za-z0-9_-]{11}").matches(track.id)
        SpotifyProvider.NAME -> track.id.isNotBlank() && uri.scheme == "aura" && uri.host == "spotify"
        else -> false
    }
    return if (allowed) buildUpon().setUri(uri).build() else null
}
