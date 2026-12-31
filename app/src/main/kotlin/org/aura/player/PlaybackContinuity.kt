package org.aura.player

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.*
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import org.aura.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine

@OptIn(UnstableApi::class)
internal class MusicBuffer(private val localCopies: Set<String>, private val dataSaver: () -> Boolean) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), 12_000, 45_000, 450, 2500,
    C.LENGTH_UNSET, true, 5_000, false,
) {
    @Volatile var tier: NetworkTier = NetworkTier.Constrained
    @Volatile var preload = false
    @Volatile private var recoveringUntil = 0L
    private fun unstable() = SystemClock.elapsedRealtime() < recoveringUntil

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val p = parameters
        val local = p.timeline.local(p.mediaPeriodId.periodUid)
        if (!local && p.rebuffering) recoveringUntil = SystemClock.elapsedRealtime() + 60_000L
        val targetMs = when {
            local -> 80
            p.rebuffering && tier in setOf(NetworkTier.Offline, NetworkTier.Constrained) -> 4000
            p.rebuffering -> 2500
            unstable() -> 1000
            else -> tier.startBufferMs
        }
        return p.bufferedDurationUs >= targetMs * 1000L * p.playbackSpeed
    }

    private val period = Timeline.Period()
    private val window = Timeline.Window()

    private fun Timeline.local(uid: Any): Boolean {
        val index = getIndexOfPeriod(uid)
        if (index == C.INDEX_UNSET) return false
        val item = getWindow(getPeriod(index, period).windowIndex, window).mediaItem
        return item.requestMetadata.mediaUri?.scheme in localSchemes || item.mediaId in localCopies
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val target = when {
            parameters.timeline.local(parameters.mediaPeriodId.periodUid) -> 12_000_000L
            parameters.rebuffering || unstable() -> 42_000_000L
            else -> tier.aheadBufferUs
        }
        // Keep Media3's internal loading state up to date even at our own limit.
        return super.shouldContinueLoading(parameters) &&
            parameters.bufferedDurationUs < target * parameters.playbackSpeed.coerceAtLeast(1f)
    }

    override fun shouldContinuePreloading(timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId,
                                         bufferedDurationUs: Long): Boolean =
        preload && (timeline.local(mediaPeriodId.periodUid) ||
            (tier.preloadMs > 0L && !dataSaver() && !unstable())) &&
            super.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)

    private val localSchemes = setOf("file", "content")
}

@OptIn(UnstableApi::class)
internal class PlaybackContinuity(
    private val app: AuraApp,
    private val player: ExoPlayer,
    private val buffer: MusicBuffer,
    scope: CoroutineScope,
) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = null
    private var online = false
    private var attempts = 0
    private var lastRetryMs = 0L
    val recovering get() = waiting != null
    private val settings = scope.launch {
        combine(app.sound.state, app.sleepTimer, app.videoActive) { _, _, _ -> Unit }
            .collect { updatePreloading() }
    }
    private var waiting: PlaybackException? = null
    private var waitingIndex: Int = C.INDEX_UNSET
    private var waitingWindow: Any? = null

    // Media IDs repeat in playlists. A window UID identifies this occurrence even after reorder.
    private fun currentWindow(): Any? {
        val timeline = player.currentTimeline
        val index = player.currentMediaItemIndex
        return if (index in 0 until timeline.windowCount) timeline.getWindow(index, Timeline.Window()).uid else null
    }

    private fun sameOccurrence() = player.currentMediaItemIndex == waitingIndex && currentWindow() == waitingWindow

    private var deadline = 0L
    private val expire = Runnable { cancelRetry() }
    private val retry = Runnable {
        val error = waiting ?: return@Runnable
        if (SystemClock.elapsedRealtime() >= deadline || player.playerError !== error ||
            !sameOccurrence() ||
            !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            cancelRetry()
        } else if (online) {
            cancelRetry()
            lastRetryMs = SystemClock.elapsedRealtime()
            // Rebuild the media period at the current time. A fresh rendition can have
            // a different byte layout, so never splice it onto the old byte offset.
            player.seekTo(player.currentMediaItemIndex, player.currentPosition.coerceAtLeast(0))
            player.prepare()
        }
    }
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(next: Network) {
            if (network != null && network != next) app.youtube.onNetworkChanged()
            network = next
            online = false
        }
        override fun onLost(lost: Network) {
            if (lost != network) return
            online = false
            buffer.tier = NetworkTier.Offline
            applyPreloadConfig()
        }
        override fun onCapabilitiesChanged(current: Network, capabilities: NetworkCapabilities) {
            if (current != network) return
            val previouslyOnline = online
            online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            app.onNetworkMetered(metered)
            buffer.tier = NetworkTier.from(online, metered, capabilities.linkDownstreamBandwidthKbps)
            applyPreloadConfig()
            if (online && !previouslyOnline && waiting != null) {
                handler.removeCallbacks(retry)
                handler.postDelayed(retry, 250L)
            }
        }
    }

    private fun applyPreloadConfig() {
        val targetUs = buffer.tier.preloadMs * 1_000L
        if (player.preloadConfiguration.targetPreloadDurationUs != targetUs) {
            player.preloadConfiguration = ExoPlayer.PreloadConfiguration(targetUs)
        }
    }

    init {
        player.addListener(this)
        applyPreloadConfig()
        updatePreloading()
        runCatching { connectivity.registerDefaultNetworkCallback(callback, handler) }
            .onFailure {
                online = true
                buffer.tier = NetworkTier.Standard
                applyPreloadConfig()
            }
    }

    override fun onPlayerError(error: PlaybackException) {
        val item = player.currentMediaItem ?: return
        if (item.requestMetadata.mediaUri?.scheme != "aura" || !player.playWhenReady) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastRetryMs > 60_000L) attempts = 0
        if (attempts >= 2) return
        val http = error.failedHttpInfo(System.currentTimeMillis())
        val expired = http?.urlExpired == true && http.status in listOf(403, 410)
        val transientHttp = http != null && !expired && httpFailure(http.status).retryOnce
        val transientIo = error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED &&
            generateSequence<Throwable>(error) { it.cause }.any {
                it is java.net.SocketTimeoutException || it is java.net.UnknownHostException ||
                    it is java.io.EOFException || it is java.io.InterruptedIOException
            }
        val connectionError = transientHttp || (http == null && (error.providerFailure()?.retryOnce == true ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            transientIo))
        val renew = expired || error.changedRendition()
        if (!connectionError && (!renew || attempts != 0)) return
        val window = currentWindow() ?: return
        cancelRetry()
        attempts++
        waiting = error
        waitingIndex = player.currentMediaItemIndex
        waitingWindow = window
        deadline = now + 60_000L
        handler.postDelayed(expire, 60_000L)
        handler.postDelayed(retry, when {
            renew -> 100L
            attempts == 1 -> 1_800L
            else -> 5_000L
        })
    }

    private fun cancelRetry() {
        waiting = null
        waitingIndex = C.INDEX_UNSET
        waitingWindow = null
        handler.removeCallbacks(expire)
        handler.removeCallbacks(retry)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        cancelRetry()
        attempts = 0
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (waiting != null && (!player.playWhenReady || player.playerError !== waiting ||
                player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE || !sameOccurrence())) {
            cancelRetry()
        }
        updatePreloading()
    }

    fun updatePreloading() {
        buffer.preload = (app.sound.state.value.profile.fadeSeconds == 0 || app.videoActive.value) &&
            player.isPlaying && player.hasNextMediaItem() &&
            player.repeatMode != Player.REPEAT_MODE_ONE && app.sleepTimer.value != SleepTimer.EndOfTrack
    }

    fun close() {
        settings.cancel()
        player.removeListener(this)
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        handler.removeCallbacksAndMessages(null)
    }
}
