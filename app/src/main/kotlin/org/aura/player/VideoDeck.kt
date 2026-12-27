package org.aura.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.aura.core.ResolvedStream
import org.aura.core.SpotifyProvider
import org.aura.core.Track
import org.aura.core.YouTubeProvider
import java.lang.ref.WeakReference
import kotlin.math.abs

data class VideoDeckState(
    val activeTrackKey: String? = null,
    val loading: Boolean = false,
    val firstFrameRendered: Boolean = false,
    val error: String? = null,
    val aspectRatio: Float = 16f / 9f,
)

/**
 * Dedicated, reusable secondary muted ExoPlayer strictly for Video Mode.
 * The master Media3 PlaybackService audio engine remains the uninterrupted clock;
 * VideoDeck syncs playback state, speed, and position drift to it with zero audio glitches.
 */
class VideoDeck(
    private val context: Context,
    private val scope: CoroutineScope,
    private val httpClient: OkHttpClient,
    private val youtube: YouTubeProvider,
    private val spotify: SpotifyProvider,
    private val diagnostics: (String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(VideoDeckState())
    val state = _state.asStateFlow()

    private var player: ExoPlayer? = null
    private var attachedView: WeakReference<TextureView>? = null
    private var resolveJob: Job? = null
    private var syncJob: Job? = null
    private var currentKey: String? = null
    private var resolvedHeaders: Map<String, String> = emptyMap()
    private var masterPositionMs: () -> Long = { 0L }
    private var masterPlaying: () -> Boolean = { false }
    private var masterSpeed: () -> Float = { 1f }

    fun bindMasterClock(
        positionMs: () -> Long,
        playing: () -> Boolean,
        speed: () -> Float,
    ) {
        masterPositionMs = positionMs
        masterPlaying = playing
        masterSpeed = speed
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val trackSelector = DefaultTrackSelector(context).apply {
            setParameters(
                buildUponParameters()
                    .setMaxVideoSize(1280, 720)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setForceLowestBitrate(false)
            )
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 4_000,
                /* maxBufferMs = */ 20_000,
                /* bufferForPlaybackMs = */ 1_000,
                /* bufferForPlaybackAfterRebufferMs = */ 1_800,
            )
            .build()
        val httpFactory = OkHttpDataSource.Factory(httpClient)
            .setDefaultRequestProperties(resolvedHeaders)
        val dataFactory = DefaultDataSource.Factory(context, httpFactory)
        return ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataFactory))
            .setHandleAudioBecomingNoisy(false)
            .build()
            .apply {
                // Strictly silent secondary deck; master PlaybackService owns audio & focus.
                volume = 0f
                repeatMode = Player.REPEAT_MODE_OFF
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        diagnostics("stage=video_deck_first_frame key=${currentKey?.takeLast(4) ?: "-"}")
                        _state.value = _state.value.copy(loading = false, firstFrameRendered = true, error = null)
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height
                            if (ratio in 0.5f..3.0f) {
                                _state.value = _state.value.copy(aspectRatio = ratio)
                            }
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        when (playbackState) {
                            Player.STATE_BUFFERING -> {
                                if (!_state.value.firstFrameRendered) {
                                    _state.value = _state.value.copy(loading = true)
                                }
                            }
                            Player.STATE_READY -> {
                                _state.value = _state.value.copy(loading = false, error = null)
                                syncWithMaster()
                            }
                            Player.STATE_ENDED -> {
                                // Keep last frame gracefully until master audio advances track.
                                playWhenReady = false
                            }
                            else -> Unit
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        diagnostics("stage=video_deck_err code=${error.errorCode} key=${currentKey?.takeLast(4) ?: "-"}")
                        _state.value = _state.value.copy(
                            loading = false,
                            firstFrameRendered = false,
                            error = "No music video available for this track.",
                        )
                    }
                })
            }
            .also { player = it }
    }

    /** Attaches the active TextureView BEFORE preparing so hardware frames render immediately. */
    fun attachSurface(view: TextureView) {
        attachedView = WeakReference(view)
        mainHandler.post {
            val exo = ensurePlayer()
            exo.setVideoTextureView(view)
        }
    }

    fun detachSurface(view: TextureView) {
        if (attachedView?.get() === view) attachedView = null
        mainHandler.post {
            player?.clearVideoTextureView(view)
        }
    }

    /** Loads the video stream for [track] onto the reused ExoPlayer without interrupting audio. */
    fun activateFor(track: Track) {
        val key = "${track.provider}:${track.id}"
        if (track.provider == "Device") {
            currentKey = key
            stopPlayback()
            _state.value = VideoDeckState(activeTrackKey = key, error = "Video mode isn't available for local files.")
            return
        }
        if (key == currentKey && _state.value.firstFrameRendered) {
            attachedView?.get()?.let { ensurePlayer().setVideoTextureView(it) }
            syncWithMaster()
            startSyncLoop()
            return
        }
        if (key == currentKey && _state.value.loading) {
            startSyncLoop()
            return
        }

        currentKey = key
        resolveJob?.cancel()
        _state.value = VideoDeckState(activeTrackKey = key, loading = true, firstFrameRendered = false, error = null)

        resolveJob = scope.launch {
            diagnostics("stage=video_deck_resolve ref=*${track.id.takeLast(4)}")
            val stream: ResolvedStream? = withTimeoutOrNull(12_000L) {
                withContext(Dispatchers.IO) {
                    when (track.provider) {
                        YouTubeProvider.NAME -> youtube.resolveVideoStream(track.id)
                        SpotifyProvider.NAME -> spotify.resolveVideoStream(track)
                        else -> null
                    }
                }
            }
            if (currentKey != key) return@launch
            if (stream == null) {
                diagnostics("stage=video_deck_unavailable ref=*${track.id.takeLast(4)}")
                stopPlayback()
                _state.value = VideoDeckState(
                    activeTrackKey = key,
                    loading = false,
                    firstFrameRendered = false,
                    error = "No music video available for this track.",
                )
                return@launch
            }
            resolvedHeaders = stream.headers
            mainHandler.post {
                if (currentKey != key) return@post
                val exo = ensurePlayer()
                // Guarantee surface is bound before prepare().
                attachedView?.get()?.let { exo.setVideoTextureView(it) }
                // Rebuild DataSource headers for this specific stream so CDN accepts requests.
                val httpFactory = OkHttpDataSource.Factory(httpClient)
                    .setDefaultRequestProperties(stream.headers)
                val mediaSource = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, httpFactory))
                    .createMediaSource(MediaItem.fromUri(Uri.parse(stream.url)))
                exo.setMediaSource(mediaSource, /* startPositionMs = */ masterPositionMs().coerceAtLeast(0L))
                exo.playbackParameters = PlaybackParameters(masterSpeed().coerceIn(0.5f, 2.5f), 1.0f)
                exo.playWhenReady = masterPlaying()
                exo.prepare()
                diagnostics("stage=video_deck_prepare ref=*${track.id.takeLast(4)} itag=${stream.itag} client=${stream.client}")
            }
            startSyncLoop()
            // Guard against decoders/CDNs stalling indefinitely without rendering a first frame.
            delay(10_000L)
            if (currentKey == key && !_state.value.firstFrameRendered && _state.value.error == null) {
                diagnostics("stage=video_deck_timeout ref=*${track.id.takeLast(4)}")
                _state.value = _state.value.copy(
                    loading = false,
                    error = "Video took too long to load.",
                )
            }
        }
    }

    fun pause() {
        syncJob?.cancel()
        mainHandler.post { player?.playWhenReady = false }
    }

    private fun stopPlayback() {
        syncJob?.cancel()
        mainHandler.post {
            player?.apply {
                playWhenReady = false
                stop()
                clearMediaItems()
            }
        }
    }

    fun syncWithMaster() {
        val exo = player ?: return
        val shouldPlay = masterPlaying()
        val speed = masterSpeed().coerceIn(0.5f, 2.5f)
        val masterPos = masterPositionMs().coerceAtLeast(0L)
        if (exo.playWhenReady != shouldPlay) exo.playWhenReady = shouldPlay
        if (abs(exo.playbackParameters.speed - speed) > 0.01f) {
            exo.playbackParameters = PlaybackParameters(speed, 1.0f)
        }
        if (exo.playbackState == Player.STATE_READY) {
            val drift = abs(exo.currentPosition - masterPos)
            if (drift > 450L) {
                diagnostics("stage=video_deck_sync_seek drift=${drift}ms")
                exo.seekTo(masterPos)
            }
        }
    }

    private fun startSyncLoop() {
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            while (isActive) {
                delay(450L)
                withContext(Dispatchers.Main) { syncWithMaster() }
            }
        }
    }

    fun release() {
        resolveJob?.cancel()
        syncJob?.cancel()
        attachedView = null
        currentKey = null
        mainHandler.post {
            player?.release()
            player = null
        }
    }
}
