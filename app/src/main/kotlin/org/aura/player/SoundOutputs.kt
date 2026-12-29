package org.aura.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aura.core.Listening
import org.aura.core.OutputSound
import org.aura.core.SoundProfile
import java.security.MessageDigest

/** Settings are confined to this installation. Device addresses never leave memory. */
internal class SoundOutputs(context: Context) {
    private val prefs = context.getSharedPreferences("output_audio", Context.MODE_PRIVATE)
    private var fallback = SoundProfile()
    private var key = "speaker"
    private val active = MutableStateFlow(OutputSound("Speaker", read()))
    val state = active.asStateFlow()
    var lastBluetooth: String? = null
        private set
    var routeListener: ((AudioDeviceInfo) -> Unit)? = null

    init {
        val devices = context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        devices.singleOrNull { it.type in headphoneTypes }?.let(::routed)
    }

    private fun read() = prefs.getString(key, null)?.let { runCatching { SoundProfile.decode(it) }.getOrNull() } ?: fallback

    fun legacy(saved: Listening) {
        fallback = SoundProfile.legacy(saved)
        if (!prefs.contains(key)) active.value = active.value.copy(profile = fallback)
    }

    fun routed(device: AudioDeviceInfo) {
        lastBluetooth = device.routeAddress()?.takeIf { device.type in bluetoothTypes }
        val next = device.profileKey()
        if (next != key) {
            key = next
            val label = when (device.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
                else -> device.productName.toString().ifBlank { "Audio output" }
            }
            active.value = OutputSound(label, read())
        }
        routeListener?.invoke(device)
    }

    fun update(value: SoundProfile) {
        active.value = active.value.copy(profile = value)
        prefs.edit().putString(key, value.encode()).apply()
    }

    companion object {
        val bluetoothTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
        private val headphoneTypes = bluetoothTypes + setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)
    }
}

internal fun AudioDeviceInfo.routeAddress(): String? =
    if (Build.VERSION.SDK_INT >= 28) address.takeUnless {
        it.isBlank() || it == "02:00:00:00:00:00" || it == "00:00:00:00:00:00"
    } else null

internal fun AudioDeviceInfo.profileKey(): String {
    if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return "speaker"
    val identity = "$type-" + (routeAddress() ?: productName)
    return MessageDigest.getInstance("SHA-256").digest(identity.encodeToByteArray())
        .take(12).joinToString("") { "%02x".format(it) }
}
