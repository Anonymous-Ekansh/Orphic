package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import android.os.PowerManager
import org.aura.core.DiscoveryVariant
import org.aura.core.SleepTimer
import org.aura.core.TransitionMode
import org.aura.core.TransitionPlanner
import kotlin.math.*

internal data class Deck(val player: ExoPlayer, val buffer: MusicBuffer)

/** Only the current deck owns the session and audio focus. With transitions off,
 * Media3 keeps its regular sample-trimmed, single-sink playlist path. */
@OptIn(UnstableApi::class)
internal class Crossfade(
    private val app: AuraApp,
    private val scope: CoroutineScope,
    private val current: () -> ExoPlayer,
    private val create: () -> Deck,
    private val promote: (Deck) -> Unit,
    private val gain: (ExoPlayer) -> Float,
) : Player.Listener {
    private var mode = TransitionMode.Gapless
    private var seconds = 0
    private var task: Job? = null
    private var switching = false
    private var outgoing: ExoPlayer? = null
    private var factor = 1f

    fun start() {
        current().addListener(this)
        scope.launch {
            combine(app.sound.state, app.sleepTimer, app.videoActive) { sound, timer, video ->
                if (timer == SleepTimer.EndOfTrack || video) TransitionMode.Gapless to 0
                else sound.profile.effectiveTransitionMode to sound.profile.fadeSeconds
            }.distinctUntilChanged().collectLatest { (nextMode, nextSeconds) ->
                mode = nextMode
                seconds = nextSeconds
                schedule()
            }
        }
    }

    fun applyVolume(player: ExoPlayer) {
        player.volume = gain(player) * factor
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (switching || player !== current()) return
        if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYER_ERROR)) {
            if (outgoing == null || !player.isPlaying || events.contains(Player.EVENT_POSITION_DISCONTINUITY))
                schedule()
        }
    }

    private fun schedule() {
        task?.cancel()
        val from = current()
        if (mode == TransitionMode.Gapless || !from.isPlaying || from.duration <= 0 || !from.hasNextMediaItem() ||
            from.repeatMode == Player.REPEAT_MODE_ONE || from.nextMediaItemIndex == from.currentMediaItemIndex) return
        val index = from.nextMediaItemIndex
        val outTrack = from.currentMediaItem?.asTrack()
        val inTrack = from.getMediaItemAt(index).asTrack()
        val sameAlbum = outTrack != null && inTrack.album?.title?.isNotBlank() == true &&
            outTrack.album?.title.equals(inTrack.album?.title, ignoreCase = true) &&
            outTrack.artist.name.equals(inTrack.artist.name, ignoreCase = true)
        val isLive = (outTrack != null && DiscoveryVariant.classify(outTrack.title) == "live") ||
            DiscoveryVariant.classify(inTrack.title) == "live"
        val lowPower = app.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val outAcoustic = outTrack?.let(app.acoustics::getCached)
        val inAcoustic = app.acoustics.getCached(inTrack)
        val plannedOverlapMs = TransitionPlanner.overlapMs(
            mode = mode,
            fadeSeconds = seconds,
            outgoing = outAcoustic,
            incoming = inAcoustic,
            sameAlbum = sameAlbum,
            isLive = isLive,
            lowPower = lowPower,
        )
        if (plannedOverlapMs <= 0L) return
        val speed = from.playbackParameters.speed.toDouble()
        val windowMs = min(if (mode == TransitionMode.SmartMix) (plannedOverlapMs / speed).toLong() else plannedOverlapMs, (from.duration / (2 * speed)).toLong())
        fun remaining() = ((from.duration - from.currentPosition) / speed).toLong()
        task = scope.launch {
            // Avoid the second decoder and network request until close to the boundary.
            delay((remaining() - windowMs - 3000).coerceAtLeast(0))
            if (remaining() < 300 || !from.isPlaying || from.nextMediaItemIndex != index) return@launch
            val deck = create()
            val next = deck.player
            try {
                next.volume = 0f
                next.playbackParameters = from.playbackParameters
                next.skipSilenceEnabled = from.skipSilenceEnabled
                next.setMediaItem(from.getMediaItemAt(index))
                next.prepare()
                while (remaining() > windowMs || next.playbackState != Player.STATE_READY) {
                    if (remaining() < 250 || next.playerError != null || !from.isPlaying) return@launch
                    delay((remaining() - windowMs).coerceIn(30, 250))
                }
                if (next.duration <= 0 || next.duration / speed < remaining() + 500 ||
                    from.nextMediaItemIndex != index) return@launch
                val timeline = List(from.mediaItemCount) { from.getMediaItemAt(it) }
                next.addMediaItems(0, timeline.take(index))
                next.addMediaItems(timeline.drop(index + 1))
                next.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(from.playOrder(true).toIntArray(), System.nanoTime()))
                next.shuffleModeEnabled = from.shuffleModeEnabled
                next.repeatMode = from.repeatMode

                switching = true
                from.removeListener(this@Crossfade)
                from.pauseAtEndOfMediaItems = true
                from.setAudioAttributes(AudioAttributes.DEFAULT, false)
                next.setAudioAttributes(AudioAttributes.DEFAULT, true)
                var accepted = false
                try {
                    next.play()
                    // A real focus handoff may take several frames. Never promote a stale deck.
                    accepted = withTimeoutOrNull(400L) {
                        while (!next.isPlaying && next.playerError == null && from.isPlaying && remaining() > 0) delay(16)
                        next.isPlaying && from.isPlaying && from.nextMediaItemIndex == index &&
                            from.mediaItemCount == timeline.size && timeline.indices.all { from.getMediaItemAt(it) == timeline[it] }
                    } == true
                    if (!accepted) return@launch
                } finally {
                    if (!accepted) {
                        from.setAudioAttributes(AudioAttributes.DEFAULT, true)
                        from.pauseAtEndOfMediaItems = false
                        from.addListener(this@Crossfade)
                    }
                }
                outgoing = from
                factor = 0f
                val duration = remaining().coerceAtLeast(1L)
                promote(deck)
                next.addListener(this@Crossfade)
                switching = false
                while (from.isPlaying && next.isPlaying && remaining() > 0) {
                    val angle = (1.0 - remaining().toDouble() / duration).coerceIn(0.0, 1.0) * PI / 2
                    factor = sin(angle).toFloat()
                    applyVolume(next)
                    from.volume = gain(from) * cos(angle).toFloat()
                    delay(25)
                }
            } finally {
                switching = false
                if (outgoing === from) {
                    outgoing = null
                    from.release()
                    factor = 1f
                    applyVolume(next)
                } else next.release()
            }
            if (isActive) schedule()
        }
    }

    fun close() {
        current().removeListener(this)
        task?.cancel()
    }
}
