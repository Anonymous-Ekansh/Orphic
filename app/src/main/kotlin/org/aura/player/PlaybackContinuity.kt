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

@OptIn(UnstableApi::class)
internal class MusicBuffer : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), 12_000, 45_000, 450, 2500,
    C.LENGTH_UNSET, true, 5_000, false,
) {
    @Volatile var constrained = true
    @Volatile var preload = false
    @Volatile var dataSaver = false

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val p = parameters
        val local = p.timeline.getWindowByPeriod(p.mediaPeriodId.periodUid)?.scheme != "aura"
        val targetMs = when {
            local -> 80
            p.rebuffering && constrained -> 4000
            p.rebuffering -> 2500
            constrained -> 1000
            else -> 400
        }
        return p.bufferedDurationUs >= targetMs * 1000L * p.playbackSpeed
    }

    private fun Timeline.getWindowByPeriod(uid: Any): android.net.Uri? {
        val index = getIndexOfPeriod(uid)
        if (index == C.INDEX_UNSET) return null
        val window = getPeriod(index, Timeline.Period()).windowIndex
        return getWindow(window, Timeline.Window()).mediaItem.requestMetadata.mediaUri
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val target = if (constrained || parameters.rebuffering) 42_000_000L else 25_000_000L
        return parameters.bufferedDurationUs < target && super.shouldContinueLoading(parameters)
    }

    override fun shouldContinuePreloading(timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId,
                                         bufferedDurationUs: Long): Boolean =
        preload && ((!constrained && !dataSaver) ||
            timeline.getWindowByPeriod(mediaPeriodId.periodUid)?.scheme in localSchemes) &&
            super.shouldContinuePreloading(timeline, mediaPeriodId, bufferedDurationUs)

    private val localSchemes = setOf("file", "content")
}

@OptIn(UnstableApi::class)
internal class PlaybackContinuity(
    private val app: AuraApp,
    private val player: ExoPlayer,
    private val buffer: MusicBuffer,
) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = null
    private var online = false
    private var attempted = false
    private var waiting: PlaybackException? = null
    private var deadline = 0L
    private val retry = Runnable {
        val error = waiting ?: return@Runnable
        if (SystemClock.elapsedRealtime() >= deadline || player.playerError !== error ||
            !player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
            cancelRetry()
        } else if (online) {
            cancelRetry()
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
            buffer.constrained = true
        }
        override fun onCapabilitiesChanged(current: Network, capabilities: NetworkCapabilities) {
            if (current != network) return
            val previouslyOnline = online
            online = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            buffer.constrained = !online || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                capabilities.linkDownstreamBandwidthKbps in 1..1024
            if (online && !previouslyOnline && waiting != null) handler.post(retry)
        }
    }

    init {
        player.addListener(this)
        player.preloadConfiguration = ExoPlayer.PreloadConfiguration(4_000_000L)
        runCatching { connectivity.registerDefaultNetworkCallback(callback, handler) }
            .onFailure { online = true }
    }

    override fun onPlayerError(error: PlaybackException) {
        val item = player.currentMediaItem ?: return
        if (item.requestMetadata.mediaUri?.scheme != "aura" || !player.playWhenReady || attempted) return
        val http = error.failedHttpInfo(System.currentTimeMillis())
        val expired = http?.urlExpired == true && http.status in listOf(403, 410)
        val connectionError = http == null && (error.providerFailure()?.retryOnce == true ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
        if (!expired && !connectionError) return
        attempted = true
        waiting = error
        deadline = SystemClock.elapsedRealtime() + 60_000
        handler.postDelayed(retry, if (expired) 100L else 1800L)
    }

    private fun cancelRetry() {
        waiting = null
        handler.removeCallbacks(retry)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        cancelRetry()
        attempted = false
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!player.playWhenReady || player.playerError == null) cancelRetry()
        if (player.playbackState == Player.STATE_READY) attempted = false
        buffer.dataSaver = app.youtube.audioQuality == AudioQuality.DataSaver
        buffer.preload = app.sound.state.value.profile.fadeSeconds == 0 && player.isPlaying &&
            player.repeatMode != Player.REPEAT_MODE_ONE && app.sleepTimer.value != SleepTimer.EndOfTrack
    }

    fun close() {
        player.removeListener(this)
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        handler.removeCallbacksAndMessages(null)
    }
}
