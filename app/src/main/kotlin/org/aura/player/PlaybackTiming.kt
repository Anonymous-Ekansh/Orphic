package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime

/** Debug only. A continuously running audio sink may emit no new position event at a boundary. */
@OptIn(UnstableApi::class)
internal class PlaybackTiming(
    private val player: ExoPlayer,
    private val localCopies: Set<String>,
    private val log: (String) -> Unit,
) : AnalyticsListener {
    private var start: Long? = null
    private var ready = false
    private var rebuffer: Long? = null
    private var seeking = false

    private fun record(value: String) {
        val item = player.currentMediaItem ?: return
        val bucket = when (item.requestMetadata.mediaUri?.scheme) {
            "file", "content" -> "local"
            else -> if (item.mediaId in localCopies) "download" else "stream"
        }
        log("stage=timing bucket=$bucket $value")
    }

    override fun onMediaItemTransition(eventTime: EventTime, mediaItem: MediaItem?, reason: Int) {
        ready = player.playbackState == Player.STATE_READY
        rebuffer = null
        seeking = false
        start = if (mediaItem != null && !ready) eventTime.realtimeMs else null
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
            record("auto_transition=true ready=$ready playing=" + player.isPlaying)
        }
    }

    override fun onAudioPositionAdvancing(eventTime: EventTime, playoutStartSystemTimeMs: Long) {
        val since = start ?: return
        if (eventTime.windowIndex != player.currentMediaItemIndex || !player.playWhenReady) return
        // Use the same monotonic clock at both ends, never subtract a wall-clock timestamp.
        record("audio_advancing_callback_ms=" + (eventTime.realtimeMs - since))
        start = null
    }

    override fun onPositionDiscontinuity(eventTime: EventTime, oldPosition: Player.PositionInfo,
                                         newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) {
            seeking = true
            start = null
            rebuffer = null
        }
    }

    override fun onPlayWhenReadyChanged(eventTime: EventTime, playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) cancelSample()
    }

    override fun onPlaybackSuppressionReasonChanged(eventTime: EventTime, playbackSuppressionReason: Int) {
        if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) cancelSample()
    }

    private fun cancelSample() {
        start = null
        rebuffer = null
    }

    override fun onPlaybackStateChanged(eventTime: EventTime, state: Int) {
        val now = eventTime.realtimeMs
        when (state) {
            Player.STATE_BUFFERING -> if (ready && !seeking && player.playWhenReady) rebuffer = now
            Player.STATE_READY -> {
                if (!ready) start?.let { record("ready_ms=" + (now - it)) }
                rebuffer?.let { record("rebuffer_ms=" + (now - it)) }
                ready = true
                rebuffer = null
                seeking = false
            }
            Player.STATE_IDLE, Player.STATE_ENDED -> cancelSample()
        }
    }
}
