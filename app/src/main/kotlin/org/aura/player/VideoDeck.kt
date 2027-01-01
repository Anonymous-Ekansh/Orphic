package org.aura.player

import android.content.Context
import android.view.SurfaceHolder
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import org.aura.core.*
import kotlin.math.abs

internal data class AudioClock(val position: Long, val playing: Boolean, val speed: Float, val ready: Boolean, val generation: Long)

internal data class VideoDeckState(
    val activeTrackKey: String? = null,
    val firstFrameRendered: Boolean = false,
    val error: String? = null,
    val aspectRatio: Float = 16f / 9f,
)

/** Main-looper owner of the silent player. Only a visible, attached stage may drive it. */
internal class VideoDeck(
    private val context: Context,
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient,
    private val youtube: YouTubeProvider,
    private val spotify: SpotifyProvider,
    private val clock: (String) -> AudioClock?,
    private val diagnostics: (String) -> Unit,
) : SurfaceHolder.Callback {
    private val status = MutableStateFlow(VideoDeckState())
    val state = status.asStateFlow()
    private var player: ExoPlayer? = null
    private var view: SurfaceView? = null
    private var output: Surface? = null
    private var foreground = false
    private var selected: Track? = null
    private var job: Job? = null
    private var loaded: MusicVideo? = null
    @Volatile private var lastFrame = 0L
    private var lastSeek = 0L
    private var syncedGeneration = -1L
    private var attemptedRecovery = false
    private var renderedKey: String? = null
    private var unload: Job? = null

    @OptIn(UnstableApi::class)
    private fun player(): ExoPlayer {
        player?.let { return it }
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        val buffers = DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 20_000, 650, 1_200).build()
        return ExoPlayer.Builder(context, renderers).setLoadControl(buffers).build().apply {
            volume = 0f
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .setMaxVideoSize(1280, 720).build()
            setVideoFrameMetadataListener { _, _, _, _ -> lastFrame = SystemClock.elapsedRealtime() }
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.height <= 0 || size.width <= 0) return
                    status.value = status.value.copy(aspectRatio = size.width * size.pixelWidthHeightRatio / size.height)
                }

                override fun onRenderedFirstFrame() {
                    if (loaded == null || output == null || currentMediaItem?.mediaId != status.value.activeTrackKey) return
                    lastFrame = SystemClock.elapsedRealtime()
                    renderedKey = currentMediaItem?.mediaId
                    status.value = status.value.copy(firstFrameRendered = true)
                    diagnostics("stage=video_first_frame")
                }

                override fun onPlayerError(error: PlaybackException) {
                    diagnostics("stage=video_error code=${error.errorCode}")
                    fail()
                }
            })
        }.also { player = it }
    }

    fun select(track: Track?) {
        if (selected == track) return
        suspendOutput()
        selected = track
        attemptedRecovery = false
        val key = track?.let { "${it.provider}:${it.id}" }
        if (key != null && player?.currentMediaItem?.mediaId != key) {
            // Leave the paused decoder available for Media3 to reuse when replacing the source.
            loaded = null
            renderedKey = null
        }
        status.value = if (key != null && key == renderedKey) {
            status.value.copy(activeTrackKey = key, firstFrameRendered = true)
        } else VideoDeckState(key)
        start()
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (active) start() else suspendOutput()
    }

    fun attach(target: SurfaceView) {
        if (view === target) return
        view?.let(::detach)
        view = target
        target.holder.addCallback(this)
        if (target.holder.surface.isValid) surfaceCreated(target.holder)
        start()
    }

    fun detach(target: SurfaceView) {
        if (target !== view) return
        target.holder.removeCallback(this)
        surfaceDestroyed(target.holder)
        view = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (view?.holder !== holder || output != null) return
        output = holder.surface
        player?.setVideoSurface(output)
        start()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (view?.holder !== holder) return
        suspendOutput()
        player?.clearVideoSurface(output)
        output = null
        renderedKey = null
        status.value = status.value.copy(firstFrameRendered = false)
    }

    private fun suspendOutput() {
        job?.cancel()
        job = null
        player?.pause()
        unload?.cancel()
        unload = scope.launch {
            delay(30_000)
            clearSource()
        }
    }

    private fun clearSource() {
        loaded = null
        renderedKey = null
        status.value = status.value.copy(firstFrameRendered = false)
        player?.stop()
        player?.clearMediaItems()
    }

    private fun fail(message: String = "No music video available") {
        suspendOutput()
        loaded?.let(youtube::discardVideo)
        clearSource()
        status.value = VideoDeckState(status.value.activeTrackKey, error = message)
    }

    @OptIn(UnstableApi::class)
    private fun start() {
        val track = selected ?: return
        val key = status.value.activeTrackKey ?: return
        if (!foreground || output?.isValid != true || job?.isActive == true || status.value.error != null) return
        unload?.cancel()
        job = scope.launch {
            try {
                val ready = withTimeoutOrNull(15_000) {
                    while (clock(key)?.ready != true) delay(50)
                    if ((loaded?.stream?.expiresAtMs ?: 0L) <= System.currentTimeMillis()) {
                        val video = withContext(Dispatchers.IO) {
                            when (track.provider) {
                                YouTubeProvider.NAME -> youtube.resolveMusicVideo(track, ::canDecodeVideo)
                                SpotifyProvider.NAME -> spotify.resolveMusicVideo(track, ::canDecodeVideo)
                                else -> null
                            }
                        } ?: return@withTimeoutOrNull false
                        val audio = clock(key) ?: return@withTimeoutOrNull false
                        val exo = player()
                        exo.setVideoSurface(requireNotNull(output))
                        renderedKey = null
                        status.value = status.value.copy(firstFrameRendered = false)
                        loaded = video
                        syncedGeneration = audio.generation
                        exo.setMediaSource(video.stream.videoSource(httpClient, key), video.positionMs(audio.position))
                        exo.setPlaybackSpeed(audio.speed)
                        exo.playWhenReady = audio.playing
                        exo.prepare()
                        diagnostics("stage=video_prepare itag=${video.stream.itag}")
                    } else {
                        // Audio can move while the screen or surface is detached.
                        syncedGeneration = -1L
                    }
                    true
                }
                if (ready != true) {
                    fail()
                    return@launch
                }
                lastFrame = SystemClock.elapsedRealtime()
                lastSeek = 0L
                while (isActive) {
                    sync(key)
                    delay(150)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                diagnostics("stage=video_unavailable reason=${error.javaClass.simpleName}")
                fail()
            }
        }
    }

    private fun sync(key: String) {
        val exo = player ?: return
        val video = loaded ?: return
        val audio = clock(key)
        val now = SystemClock.elapsedRealtime()
        val playing = audio?.playing == true && audio.ready
        if (exo.playWhenReady != playing) exo.playWhenReady = playing
        if (audio == null || !audio.ready) {
            lastFrame = now
            return
        }
        val target = video.positionMs(audio.position)
        if (exo.duration > 0 && target >= exo.duration) {
            fail("Video has ended")
            return
        }
        val drift = target - exo.currentPosition
        // An explicit seek takes priority over drift correction, even during buffering.
        // Consume each discontinuity once so we cannot keep flushing the decoder.
        if (syncedGeneration != audio.generation) {
            syncedGeneration = audio.generation
            if (abs(drift) > 45L || renderedKey == null || exo.playbackState == Player.STATE_ENDED) {
                lastSeek = now
                lastFrame = now
                exo.setPlaybackSpeed(audio.speed)
                exo.seekTo(target)
                return
            }
        }
        if (!playing && state.value.firstFrameRendered) lastFrame = now
        if (now - lastFrame > 10_000) {
            if (attemptedRecovery) {
                fail("Video stalled")
                return
            }
            // Retry the same selected source once. Never restart or seek the audio deck.
            attemptedRecovery = true
            lastFrame = now
            renderedKey = null
            status.value = status.value.copy(firstFrameRendered = false)
            diagnostics("stage=video_reprepare")
            exo.stop()
            exo.seekTo(target)
            exo.prepare()
            return
        }
        if (exo.playbackState != Player.STATE_READY && exo.playbackState != Player.STATE_ENDED) return
        // Avoid buffering/READY seek loops. Correct smaller offsets gradually while frames advance.
        if (abs(drift) > (if (playing) 850L else 80L) && now - lastSeek >= 2_000) {
            lastSeek = now
            exo.seekTo(target)
        } else {
            val correction = if (!playing || abs(drift) < 50) 0f else (drift / 3500f).coerceIn(-.06f, .06f)
            val speed = audio.speed * (1f + correction)
            if (abs(speed - exo.playbackParameters.speed) > .003f) exo.setPlaybackSpeed(speed)
        }
    }

    fun release() {
        foreground = false
        suspendOutput()
        view?.let(::detach)
        unload?.cancel()
        player?.release()
        player = null
    }
}
