package org.aura.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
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
    private val pending = ArrayDeque<() -> Unit>()
    private var desiredSpeed: Float = 1.0f
    private var desiredPitch: Float = 1.0f
    private var desiredSkipSilence: Boolean = false
    private var desiredLoudnessNorm: Boolean = false
    private val app = context.applicationContext as AuraApp
    private var desiredCacheEnabled: Boolean = false
    private var desiredVideoMode: Boolean = false
    private var connection: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var closed = false
    private var reconnect: Job? = null
    private var queueGeneration = 0L
    private var positionGeneration = 0L

    init {
        scope.launch {
            PlaybackService.activeSignal.collect { signal ->
                playback.value = playback.value.copy(signal = signal)
            }
        }
        connect()
    }

    private fun connect() {
        if (closed || connection != null || !scope.isActive) return
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).setListener(object : MediaController.Listener {
            override fun onDisconnected(controller: MediaController) {
                if (closed || controller !== player) return
                disconnected()
            }
        }).buildAsync()
        connection = future
        future.addListener({
            if (closed || !scope.isActive || connection !== future) return@addListener
            val controller = try {
                future.get()
            } catch (_: Exception) {
                disconnected()
                return@addListener
            }
            player = controller
            controller.addListener(this)
            controller.playbackParameters = PlaybackParameters(desiredSpeed, desiredPitch)
            applySkipSilence(controller, desiredSkipSilence)
            applyLoudnessNorm(controller, desiredLoudnessNorm)
            applyCacheEnabled(controller, desiredCacheEnabled)
            sync()
            while (pending.isNotEmpty() && controller === player) pending.removeFirst().invoke()
        }, ContextCompat.getMainExecutor(app))
    }

    private fun disconnected() {
        ticker?.cancel()
        player?.removeListener(this)
        player = null
        val old = connection
        connection = null
        if (old != null) MediaController.releaseFuture(old)
        playback.value = playback.value.copy(playing = false, buffering = false, queueGeneration = ++queueGeneration,
            error = "Playback disconnected. Tap play to reconnect.")
        if (reconnect?.isActive == true) return
        reconnect = scope.launch {
            for (wait in listOf(500L, 2_000L, 5_000L)) {
                delay(wait)
                if (player != null || closed) break
                connect()
            }
        }
    }

    private fun applySkipSilence(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_SKIP_SILENCE, Bundle.EMPTY), args)
    }

    private fun applyLoudnessNorm(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_LOUDNESS_NORM, Bundle.EMPTY), args)
    }

    private fun applyCacheEnabled(controller: MediaController, enabled: Boolean) {
        val args = Bundle().apply { putBoolean(PlaybackService.ARG_ENABLED, enabled) }
        controller.sendCustomCommand(SessionCommand(PlaybackService.CMD_CACHE_ENABLED, Bundle.EMPTY), args)
    }

    fun close() {
        app.videoActive.value = false
        ticker?.cancel()
        player?.removeListener(this)
        closed = true
        reconnect?.cancel()
        pending.clear()
        player = null
        connection?.let { MediaController.releaseFuture(it) }
        connection = null
    }

    override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int,
    ) {
        // Also covers Bluetooth, Android Auto and notification seeks, including repeated IDs.
        positionGeneration++
    }

    override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) queueGeneration++
    }

    override fun onEvents(player: Player, events: Player.Events) =
        sync(events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED))

    // PlaybackService owns HTTP stream invalidation atomically with its exact MediaItem.
    // Never invalidate from the Binder-delayed controller callback (could hit a newer track).
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
        sync()
    }

    private fun sync(refreshQueue: Boolean = true) {
        val p = player ?: return
        val repeat = when (p.repeatMode) {
            Player.REPEAT_MODE_ALL -> Repeat.All
            Player.REPEAT_MODE_ONE -> Repeat.One
            else -> Repeat.Off
        }
        playback.value = Playback(
            queue = if (refreshQueue || p.mediaItemCount != playback.value.queue.size)
                List(p.mediaItemCount) { p.getMediaItemAt(it).asTrack() } else playback.value.queue,
            order = if (refreshQueue || p.mediaItemCount != playback.value.order.size)
                p.playOrder() else playback.value.order,
            index = p.currentMediaItemIndex,
            playing = p.playWhenReady && p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                p.playbackState != Player.STATE_ENDED && p.playerError == null,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            elapsed = p.currentPosition.coerceAtLeast(0),
            duration = p.duration.coerceAtLeast(0),
            seekable = p.isCurrentMediaItemSeekable,
            shuffle = p.shuffleModeEnabled,
            repeat = repeat,
            error = p.playerError?.userMessage(),
            signal = PlaybackService.activeSignal.value,
            videoMode = desiredVideoMode,
            queueGeneration = queueGeneration,
            queueMode = p.currentMediaItem?.queueMode() ?: QueueMode.Standard,
        )
        if (!p.isPlaying) ticker?.cancel()
        else if (ticker?.isActive != true) ticker = scope.launch {
            while (isActive) {
                delay(500)
                playback.value = playback.value.copy(elapsed = p.currentPosition.coerceAtLeast(0))
            }
        }
    }

    // Read MediaController on its application looper. UI progress is sampled only twice a second.
    internal fun audioClock(key: String): AudioClock? {
        val p = player ?: return null
        if (p.currentMediaItem?.mediaId != key || p.playerError != null) return null
        return AudioClock(p.currentPosition.coerceAtLeast(0), p.isPlaying, p.playbackParameters.speed,
            p.playbackState == Player.STATE_READY, positionGeneration)
    }

    override fun play(playlist: Playlist, start: Track, position: Int) =
        playQueue(playlist, start, position, QueueMode.Standard)

    fun playQueue(playlist: Playlist, start: Track, position: Int, mode: QueueMode, startMs: Long = 0L) {
        if (player == null) {
            pending.clear()
            pending.addLast { playQueue(playlist, start, position, mode, startMs) }
            connect()
            return
        }
        val queue = playlist.resolveQueue(sources, start, position) ?: return
        player?.apply {
            // An identical playlist replacement need not notify a controller of a timeline change.
            queueGeneration++
            if (mode == QueueMode.Offline) setVideoMode(false)
            setMediaItems(queue.items.map { item(it, null, mode) }, queue.startIndex, startMs)
            prepare()
            play()
            if (playback.value.queueGeneration != queueGeneration) sync()
        }
    }

    override fun playShuffled(playlist: Playlist) {
        val controller = player
        if (controller == null) {
            pending.clear()
            pending.addLast { playShuffled(playlist) }
            connect()
            return
        }
        val tracks = playlist.tracks.filter { it.isPlayableWith(sources) }
        if (tracks.isEmpty()) return
        val start = tracks.indices.random()
        val request = java.util.UUID.randomUUID().toString()
        val items = tracks.mapIndexed { index, track ->
            if (index == 0) item(track, shuffleRequest = request) else item(track)
        }
        controller.setMediaItems(items, start, 0)
        if (controller.repeatMode == Player.REPEAT_MODE_ONE) controller.repeatMode = Player.REPEAT_MODE_OFF
        controller.shuffleModeEnabled = true
        controller.prepare()
        controller.play()
    }

    override fun append(track: Track) {
        if (player == null) {
            pending.addLast { append(track) }
            connect()
            return
        }
        if (!track.isPlayableWith(sources)) return
        player?.apply {
            if (mediaItemCount == 0) this@AndroidEngine.play(Playlist("Queue", listOf(track)), track)
            else addMediaItem(item(track, null, currentMediaItem?.queueMode() ?: QueueMode.Standard))
        }
    }

    override fun next() = skip(true)
    override fun previous() = skip(false)

    private fun skip(forward: Boolean) {
        player?.apply {
            if (forward && hasNextMediaItem()) seekToNextMediaItem()
            else if (!forward && hasPreviousMediaItem()) seekToPreviousMediaItem()
            else return
            if (playbackState == Player.STATE_IDLE) prepare()
            play()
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

    fun replaceUpcoming(snapshot: Playback, ordered: List<Track>): Boolean {
        val controller = player ?: return false
        val start = snapshot.index + 1
        if (snapshot.queueGeneration != queueGeneration || controller.currentMediaItemIndex != snapshot.index ||
            controller.mediaItemCount != ordered.size || start !in 0 until ordered.size ||
            controller.shuffleModeEnabled || ordered.take(start) != snapshot.queue.take(start)) return false
        val byKey = (start until ordered.size).map { controller.getMediaItemAt(it) }
            .groupBy { it.mediaId }.mapValues { ArrayDeque(it.value) }
        val items = ordered.drop(start).map { byKey[downloadKey(it)]?.removeFirstOrNull() ?: return false }
        controller.replaceMediaItems(start, ordered.size, items)
        return true
    }

    override fun move(from: Int, to: Int) {
        player?.apply {
            if (from in 0 until mediaItemCount && to in 0 until mediaItemCount && from != to) {
                moveMediaItem(from, to)
            }
        }
    }

    override fun clear() {
        pending.clear()
        player?.clearMediaItems()
    }

    override fun toggle() {
        val p = player ?: run {
            val previous = playback.value
            if (pending.isEmpty() && previous.current != null) {
                pending.addLast {
                    val controller = player ?: return@addLast
                    if (controller.mediaItemCount == 0) {
                        controller.setMediaItems(previous.queue.map { item(it, null, previous.queueMode) }, previous.index, previous.elapsed)
                        controller.repeatMode = when (previous.repeat) {
                            Repeat.One -> Player.REPEAT_MODE_ONE
                            Repeat.All -> Player.REPEAT_MODE_ALL
                            Repeat.Off -> Player.REPEAT_MODE_OFF
                        }
                        controller.shuffleModeEnabled = previous.shuffle
                    }
                    controller.prepare()
                    controller.play()
                }
            }
            connect()
            return
        }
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

    override fun setVolume(volume: Float) {
        app.setAppVolume(volume)
    }

    override fun setSkipSilence(enabled: Boolean) {
        desiredSkipSilence = enabled
        player?.let { applySkipSilence(it, enabled) }
    }

    override fun setLoudnessNormalization(enabled: Boolean) {
        desiredLoudnessNorm = enabled
        player?.let { applyLoudnessNorm(it, enabled) }
    }

    fun setMediaCacheEnabled(enabled: Boolean) {
        desiredCacheEnabled = enabled
        player?.let { applyCacheEnabled(it, enabled) }
    }

    override fun setVideoMode(enabled: Boolean) {
        if (enabled && (app.preferences.offlineMode || playback.value.queueMode == QueueMode.Offline)) return
        if (desiredVideoMode == enabled) return
        desiredVideoMode = enabled
        app.videoActive.value = enabled
        playback.value = playback.value.copy(videoMode = enabled)
    }
}
