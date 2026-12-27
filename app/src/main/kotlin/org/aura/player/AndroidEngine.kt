package org.aura.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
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
    private var desiredSpeed: Float = 1.0f
    private var desiredPitch: Float = 1.0f
    private var desiredSkipSilence: Boolean = false
    private var desiredLoudnessNorm: Boolean = false
    private var desiredEqEnabled: Boolean = false
    private var desiredEqBands: IntArray = intArrayOf(0, 0, 0, 0, 0)
    private var desiredBassBoost: Int = 0
    private var desiredCacheEnabled: Boolean = true
    private var desiredVideoMode: Boolean = false
    private val connection = MediaController.Builder(
        context, SessionToken(context, ComponentName(context, PlaybackService::class.java))
    ).buildAsync()

    init {
        scope.launch {
            PlaybackService.activeSignal.collect { signal ->
                playback.value = playback.value.copy(signal = signal)
            }
        }
        scope.launch {
            PlaybackService.videoRendered.collect { rendered ->
                playback.value = playback.value.copy(videoRendered = rendered)
            }
        }
        scope.launch {
            PlaybackService.videoError.collect { err ->
                playback.value = playback.value.copy(videoError = err)
            }
        }
        connection.addListener({
            if (scope.isActive) {
                try {
                    player = connection.get().also {
                        it.addListener(this)
                        it.playbackParameters = PlaybackParameters(desiredSpeed, desiredPitch)
                        applySkipSilence(it, desiredSkipSilence)
                        applyLoudnessNorm(it, desiredLoudnessNorm)
                        applyEq(it)
                        applyCacheEnabled(it, desiredCacheEnabled)
                    }
                    sync()
                    pending?.invoke()
                    pending = null
                } catch (_: Exception) {
                    playback.value = Playback(error = "Could not connect to playback. Reopen Orphic.")
                }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun applySkipSilence(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_SKIP_SILENCE, Bundle.EMPTY), args)
    }

    private fun applyLoudnessNorm(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_LOUDNESS_NORM, Bundle.EMPTY), args)
    }

    private fun applyEq(controller: MediaController) {
        val args = Bundle().apply {
            putBoolean(PlaybackService.ARG_ENABLED, desiredEqEnabled)
            putIntArray(PlaybackService.ARG_BANDS, desiredEqBands)
            putInt(PlaybackService.ARG_BASS, desiredBassBoost)
        }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_EQ_UPDATE, Bundle.EMPTY), args)
    }

    private fun applyCacheEnabled(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_CACHE_ENABLED, Bundle.EMPTY), args)
    }

    fun close() {
        ticker?.cancel()
        player?.removeListener(this)
        MediaController.releaseFuture(connection)
    }

    override fun onEvents(player: Player, events: Player.Events) = sync()

    // StreamPolicy owns automatic recovery. Never restart an item on an HTTP refusal.
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        sync()
        if (error.httpStatus() in listOf(401, 403, 410, 451)) {
            playback.value.current?.let { sources[it.provider]?.invalidate(it) }
        }
    }

    private fun sync() {
        val p = player ?: return
        val repeat = when (p.repeatMode) {
            Player.REPEAT_MODE_ALL -> Repeat.All
            Player.REPEAT_MODE_ONE -> Repeat.One
            else -> Repeat.Off
        }
        playback.value = Playback(
            queue = List(p.mediaItemCount) { p.getMediaItemAt(it).asTrack() },
            index = p.currentMediaItemIndex,
            playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED && p.playerError == null,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            elapsed = p.currentPosition.coerceAtLeast(0),
            duration = p.duration.coerceAtLeast(0),
            seekable = p.isCurrentMediaItemSeekable,
            shuffle = p.shuffleModeEnabled,
            repeat = repeat,
            error = p.playerError?.userMessage(),
            signal = PlaybackService.activeSignal.value,
            videoMode = desiredVideoMode,
            videoRendered = PlaybackService.videoRendered.value,
            videoError = PlaybackService.videoError.value,
        )
        if (!p.isPlaying) ticker?.cancel()
        else if (ticker?.isActive != true) ticker = scope.launch {
            while (isActive) {
                delay(500)
                playback.value = playback.value.copy(elapsed = p.currentPosition.coerceAtLeast(0))
            }
        }
    }

    private fun streamUri(track: Track, video: Boolean = desiredVideoMode): Uri = when (track.provider) {
        YouTubeProvider.NAME -> Uri.parse(if (video) "aura://youtube-video/${track.id}" else "aura://youtube/${track.id}")
        SpotifyProvider.NAME -> Uri.Builder().scheme("aura")
            .authority(if (video) "spotify-video" else "spotify")
            .appendPath(track.id)
            .appendQueryParameter("title", track.title)
            .appendQueryParameter("artist", track.artist.name)
            .appendQueryParameter("duration", track.durationMs.toString())
            .apply {
                track.album?.title?.let { appendQueryParameter("album", it) }
                track.artwork?.let { appendQueryParameter("artwork", it) }
            }.build()
        else -> Uri.parse(track.id)
    }

    private fun item(track: Track): MediaItem {
        val uri = streamUri(track)
        val extras = Bundle().apply {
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
                .setAlbumTitle(track.album?.title).setArtworkUri(track.artwork?.takeIf { it.isNotBlank() }?.let(Uri::parse))
                .setExtras(extras).build())
            .build()
    }

    private fun MediaItem.asTrack(): Track = with(mediaMetadata) {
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
        if (!track.isPlayableWith(sources)) return
        val media = item(track)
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

    override fun move(from: Int, to: Int) {
        player?.apply {
            if (from in 0 until mediaItemCount && to in 0 until mediaItemCount && from != to) {
                moveMediaItem(from, to)
            }
        }
    }

    override fun clear() {
        player?.clearMediaItems()
    }

    override fun toggle() {
        val p = player ?: return
        if (p.playerError != null || playback.value.error != null) {
            val track = playback.value.current
            track?.let { sources[it.provider]?.invalidate(it) }
            p.prepare()
            p.play()
            return
        }
        if (playback.value.playing) p.pause() else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }

    override fun seek(positionMs: Long) {
        player?.apply { if (isCurrentMediaItemSeekable && duration > 0) seekTo(positionMs.coerceIn(0, duration)) }
    }

    override fun shuffle() {
        player?.apply { shuffleModeEnabled = !shuffleModeEnabled }
    }

    override fun repeat() {
        player?.apply {
            repeatMode = when (repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    override fun pause() {
        player?.pause()
    }

    override fun setSpeed(rate: Float) {
        desiredSpeed = rate.coerceIn(0.5f, 2.5f)
        player?.playbackParameters = PlaybackParameters(desiredSpeed, desiredPitch)
    }

    override fun setPitch(pitch: Float) {
        desiredPitch = pitch.coerceIn(0.5f, 2.0f)
        player?.playbackParameters = PlaybackParameters(desiredSpeed, desiredPitch)
    }

    override fun setSkipSilence(enabled: Boolean) {
        desiredSkipSilence = enabled
        player?.let { applySkipSilence(it, enabled) }
    }

    override fun setLoudnessNormalization(enabled: Boolean) {
        desiredLoudnessNorm = enabled
        player?.let { applyLoudnessNorm(it, enabled) }
    }

    fun setEqualizer(enabled: Boolean, bands: List<Int>, bassBoost: Int) {
        desiredEqEnabled = enabled
        desiredEqBands = IntArray(5) { idx -> bands.getOrElse(idx) { 0 }.coerceIn(-1000, 1000) }
        desiredBassBoost = bassBoost.coerceIn(0, 1000)
        player?.let(::applyEq)
    }

    fun setMediaCacheEnabled(enabled: Boolean) {
        desiredCacheEnabled = enabled
        player?.let { applyCacheEnabled(it, enabled) }
    }

    override fun setVideoMode(enabled: Boolean) {
        if (desiredVideoMode == enabled) return
        desiredVideoMode = enabled
        PlaybackService.clearVideoError()
        val p = player ?: run {
            playback.value = playback.value.copy(videoMode = enabled, videoRendered = false, videoError = null)
            return
        }
        val idx = p.currentMediaItemIndex
        val current = playback.value.current
        if (current != null && current.provider != "Device" && idx in 0 until p.mediaItemCount) {
            val pos = p.currentPosition.coerceAtLeast(0L)
            val wasPlaying = p.playWhenReady
            p.replaceMediaItem(idx, item(current))
            p.seekTo(idx, pos)
            p.prepare()
            p.playWhenReady = wasPlaying
        }
        sync()
    }
}
