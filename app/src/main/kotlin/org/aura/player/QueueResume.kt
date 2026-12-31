package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import org.aura.core.*

@OptIn(UnstableApi::class)
internal class QueueResume(private val app: AuraApp, private val player: ExoPlayer) : Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = QueueStore(app.noBackupFilesDir)
    private var queue: SavedQueue? = null
    private var enabled = false
    private var changed = player.mediaItemCount != 0
    private var timer: Job? = null

    init {
        player.addListener(this)
        scope.launch {
            var first = true
            app.pauseHistory.filterNotNull().collect { paused ->
                if (paused) {
                    enabled = false
                    queue = null
                    persist { store.clear() }
                } else {
                    if (first && !changed) restore()
                    enabled = true
                    if (changed) checkpoint()
                }
                first = false
            }
        }
    }

    private suspend fun restore() {
        val (items, point, saved) = withContext(disk) {
            runCatching {
                val (saved, point) = store.read() ?: return@withContext null
                val root = app.filesDir.resolve("downloads")
                val items = saved.tracks.map { item(it, null, saved.mode).playable(root) }
                val restored = saved.restorable(point) { index ->
                    val row = items[index]
                    val uri = row?.requestMetadata?.mediaUri
                    row != null && (uri?.scheme != "file" || java.io.File(uri.path.orEmpty()).isFile)
                } ?: return@withContext null
                val (queue, cursor) = restored
                Triple(if (queue === saved) items.filterNotNull() else queue.tracks.map {
                    requireNotNull(item(it, null, saved.mode).playable(root))
                }, cursor, queue)
            }.getOrNull()
        } ?: return
        if (changed || player.mediaItemCount != 0 || app.pauseHistory.value != false) return
        player.setMediaItems(items, point.index, point.positionMs)
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(saved.order.toIntArray(), System.nanoTime()))
        player.shuffleModeEnabled = point.shuffle
        player.repeatMode = point.repeat
        queue = saved
        // Deliberately leave the player idle. Only an explicit play should resolve a URL.
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
            changed = true
            queue = null
        }
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_IS_PLAYING_CHANGED)) checkpoint()
        if (!player.isPlaying) timer?.cancel()
        else if (timer?.isActive != true) timer = scope.launch {
            while (isActive) {
                delay(15_000)
                checkpoint()
            }
        }
    }

    private fun checkpoint() {
        if (!enabled || app.pauseHistory.value != false) return
        if (player.mediaItemCount == 0) {
            if (changed) persist { store.clear() }
            return
        }
        val saved = queue ?: SavedQueue(List(player.mediaItemCount) { player.getMediaItemAt(it).asTrack() },
            player.playOrder(true), mode = player.currentMediaItem?.queueMode() ?: QueueMode.Standard).also { queue = it }
        val point = QueueCursor(saved.revision, player.currentMediaItemIndex,
            if (player.playbackState == Player.STATE_ENDED) 0 else player.currentPosition.coerceAtLeast(0),
            player.shuffleModeEnabled, player.repeatMode)
        persist { store.save(saved, point) }
    }

    private fun persist(write: () -> Unit) {
        writer.launch {
            runCatching(write).onFailure { app.recordDiagnostic("stage=queue_checkpoint_failed") }
        }
    }

    fun close() {
        checkpoint()
        player.removeListener(this)
        scope.cancel()
    }

    companion object {
        private val disk = Dispatchers.IO.limitedParallelism(1)
        private val writer = CoroutineScope(SupervisorJob() + disk)
    }
}
