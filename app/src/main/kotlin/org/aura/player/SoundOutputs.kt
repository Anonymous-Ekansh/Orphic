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
    private val curves = context.getSharedPreferences("headphone_curves", Context.MODE_PRIVATE)
    private fun savedCurves() = curves.all.values.mapNotNull { raw ->
        (raw as? String)?.let { runCatching { SoundProfile.decode(it) }.getOrNull() }
    }.filter { it.headphone != null }.sortedBy { it.headphone?.lowercase() }

    private var fallback = SoundProfile()
    private var key = "speaker"
    private val active = MutableStateFlow(OutputSound("Speaker", read(), savedCurves()))
    val state = active.asStateFlow()
    private var confirmedBluetooth: String? = null
    private var disconnectedAt = 0L

    // Android can report the speaker route just before becoming-noisy pauses the player.
    fun reconnectTarget(): String? = confirmedBluetooth?.takeIf {
        disconnectedAt == 0L || android.os.SystemClock.elapsedRealtime() - disconnectedAt <= 2_000L
    }
    var routeListener: ((AudioDeviceInfo) -> Unit)? = null

    init {
        val devices = context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        devices.singleOrNull { it.type in headphoneTypes }?.let(::selectProfile)
    }

    private fun read() = prefs.getString(key, null)?.let { runCatching { SoundProfile.decode(it) }.getOrNull() } ?: fallback

    fun legacy(saved: Listening) {
        fallback = SoundProfile.legacy(saved)
        if (!prefs.contains(key)) active.value = active.value.copy(profile = fallback)
    }

    fun routed(device: AudioDeviceInfo) {
        routedBluetooth = device.routeAddress()?.takeIf { device.type in bluetoothTypes }
        selectProfile(device)
        if (device.type in bluetoothTypes) {
            confirmedBluetooth = device.routeAddress()?.takeIf { active.value.profile.resumeBluetooth }
            disconnectedAt = 0L
        } else if (disconnectedAt == 0L) {
            disconnectedAt = android.os.SystemClock.elapsedRealtime()
        }
        routeListener?.invoke(device)
    }

    private var routedBluetooth: String? = null

    private fun selectProfile(device: AudioDeviceInfo) {
        val next = device.profileKey()
        if (next != key) {
            key = next
            val label = when (device.type) {
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
                else -> device.productName.toString().ifBlank { "Audio output" }
            }
            active.value = OutputSound(label, read(), active.value.headphones)
        }
    }

    fun importCurve(value: SoundProfile) {
        val base = value.headphone?.trim()?.ifEmpty { "AutoEq" } ?: return
        val existing = active.value.headphones.firstOrNull {
            it.bands == value.bands && it.preamp == value.preamp && it.bass == value.bass
        }
        if (existing != null) {
            update(value.withHeadphone(existing))
            return
        }
        var name = base
        var suffix = 2
        while (curves.contains(name)) name = "$base (${suffix++})"
        val curve = SoundProfile().withHeadphone(value.copy(headphone = name))
        curves.edit().putString(name, curve.encode()).apply()
        active.value = active.value.copy(headphones = savedCurves())
        update(value.withHeadphone(curve))
    }

    fun removeCurve(name: String) {
        curves.edit().remove(name).apply()
        active.value = active.value.copy(headphones = savedCurves())
    }

    fun update(value: SoundProfile) {
        if (routedBluetooth != null) confirmedBluetooth = routedBluetooth?.takeIf { value.resumeBluetooth }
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
