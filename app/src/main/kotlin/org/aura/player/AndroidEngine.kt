package org.aura.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aura.core.*

class AndroidEngine(
    context: Context,
    private val scope: CoroutineScope,
    providers: List<MusicProvider>,
) : AudioEngine, Player.Listener {
    private val sources = providers.associateBy { it.name }
    private val playback = MutableStateFlow(Playback())
    override val state = playback.asStateFlow()
    private var player: MediaController? = null
    private var ticker: Job? = null
    private var pending: (() -> Unit)? = null
    private val connection = MediaController.Builder(
        context, SessionToken(context, ComponentName(context, PlaybackService::class.java))
    ).buildAsync()

    init {
        connection.addListener({
            if (scope.isActive) {
                try {
                    player = connection.get().also { it.addListener(this) }
                    sync()
                    pending?.invoke()
                    pending = null
                } catch (_: Exception) {
                    playback.value = Playback(error = "Could not connect to playback. Reopen Aura.")
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun close() {
        ticker?.cancel()
        player?.removeListener(this)
        MediaController.releaseFuture(connection)
    }

    override fun onEvents(player: Player, events: Player.Events) = sync()

    private fun sync() {
        val p = player ?: return
        playback.value = Playback(
            queue = List(p.mediaItemCount) { p.getMediaItemAt(it).asTrack() },
            index = p.currentMediaItemIndex,
            playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            elapsed = p.currentPosition.coerceAtLeast(0),
            duration = p.duration.coerceAtLeast(0),
            seekable = p.isCurrentMediaItemSeekable,
            error = p.playerError?.userMessage()
        )
        if (!p.isPlaying) ticker?.cancel()
        else if (ticker?.isActive != true) ticker = scope.launch {
            while (isActive) {
                delay(500)
                playback.value = playback.value.copy(elapsed = p.currentPosition.coerceAtLeast(0))
            }
        }
    }

    private fun item(entry: QueueEntry): MediaItem {
        val track = entry.track
        val uri = Uri.parse(entry.uri)
        val extras = Bundle().apply {
            putString("trackId", track.id)
            putString("provider", track.provider)
            putString("availability", track.availability.name)
            putLong("duration", track.durationMs)
            track.credit?.let {
                putString("sourcePage", it.page)
                putString("license", it.license)
                putString("licenseUrl", it.licenseUrl)
            }
        }
        return MediaItem.Builder().setMediaId("${track.provider}:${track.id}")
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist.name)
                .setAlbumTitle(track.album?.title).setArtworkUri(track.artwork?.let(Uri::parse))
                .setExtras(extras).build())
            .build()
    }

    private fun MediaItem.asTrack(): Track = with(mediaMetadata) {
        Track(extras?.getString("trackId") ?: mediaId, extras?.getString("provider").orEmpty(), title.toString(), Artist(artist.toString()),
            albumTitle?.let { Album(it.toString()) }, extras?.getLong("duration") ?: 0,
            artworkUri?.toString(), Availability.entries.firstOrNull {
                it.name == extras?.getString("availability")
            } ?: Availability.MetadataOnly,
            credit = extras?.getString("sourcePage")?.let {
                Credit(it, extras?.getString("license"), extras?.getString("licenseUrl"))
            })
    }

    override fun play(playlist: Playlist, start: Track) {
        if (player == null) {
            pending = { play(playlist, start) }
            return
        }
        val queue = playlist.resolveQueue(sources, start) ?: return
        player?.apply {
            setMediaItems(queue.items.map(::item), queue.startIndex, 0)
            prepare()
            play()
        }
    }

    override fun append(track: Track) {
        if (player == null) {
            pending = { append(track) }
            return
        }
        val media = track.resolveWith(sources)?.let(::item) ?: return
        player?.apply {
            if (mediaItemCount == 0) this@AndroidEngine.play(Playlist("Queue", listOf(track)), track)
            else addMediaItem(media)
        }
    }

    override fun jump(index: Int) {
        player?.apply {
            if (index !in 0 until mediaItemCount) return
            seekToDefaultPosition(index)
            if (playbackState == Player.STATE_IDLE) prepare()
            play()
        }
    }

    override fun remove(index: Int) {
        player?.apply { if (index in 0 until mediaItemCount) removeMediaItem(index) }
    }

    fun pauseForHandoff() { player?.pause() }

    override fun toggle() {
        player?.apply {
            if (playback.value.playing) pause() else {
                if (playbackState == Player.STATE_ENDED) seekTo(0)
                if (playbackState == Player.STATE_IDLE) prepare()
                play()
            }
        }
    }

    override fun seek(positionMs: Long) {
        player?.apply { if (isCurrentMediaItemSeekable && duration > 0) seekTo(positionMs.coerceIn(0, duration)) }
    }
}
