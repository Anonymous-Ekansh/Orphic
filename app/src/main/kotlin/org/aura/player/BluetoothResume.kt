package org.aura.player

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/** Opt-in. A connected device may not be the audio route, so keep the player muted
 * until Android reports that this AudioTrack actually routes to the same headset. */
internal class BluetoothResume(
    private val app: AuraApp,
    private val player: ExoPlayer,
    private val volumeChanged: () -> Unit,
) : Player.Listener, AudioDeviceCallback() {
    private val audio = app.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var armed: String? = null
    private var at = 0L
    var muted = false
        private set

    init {
        app.sound.routeListener = { device ->
            val address = device.routeAddress()?.takeIf { device.type in SoundOutputs.bluetoothTypes }
            if (muted && address == armed) {
                if (!app.sound.state.value.profile.resumeBluetooth) player.pause()
                reset()
            }
        }
        player.addListener(this)
        audio.registerAudioDeviceCallback(this, handler)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (muted && playWhenReady) return
        reset()
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
            armed = app.sound.reconnectTarget()
            at = SystemClock.elapsedRealtime()
        }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (muted) player.pause()
        reset()
    }

    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
        val expected = armed ?: return
        if (muted || addedDevices.none { it.routeAddress() == expected }) return
        handler.postDelayed({
            if (armed != expected || player.playerError != null || SystemClock.elapsedRealtime() - at > 30_000 || muted ||
                player.playWhenReady || player.playbackState != Player.STATE_READY ||
                app.sleepTimer.value == org.aura.core.SleepTimer.EndOfTrack) return@postDelayed
            if (audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.routeAddress() == expected }) return@postDelayed
            muted = true
            volumeChanged()
            player.play()
            handler.postDelayed({
                if (muted) {
                    player.pause()
                    reset()
                }
            }, 1500)
        }, 500)
    }

    private fun reset() {
        armed = null
        handler.removeCallbacksAndMessages(null)
        if (muted) {
            muted = false
            volumeChanged()
        }
    }

    fun close() {
        audio.unregisterAudioDeviceCallback(this)
        app.sound.routeListener = null
        player.removeListener(this)
        reset()
    }
}
