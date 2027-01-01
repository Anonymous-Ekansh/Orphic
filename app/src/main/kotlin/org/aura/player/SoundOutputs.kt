package org.aura.player

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aura.core.Listening
import org.aura.core.OutputSound
import org.aura.core.SoundProfile
import java.security.MessageDigest

/** Settings are confined to this installation. Device addresses never leave memory. */
internal class SoundOutputs(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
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
    internal data class OutputFormatInfo(
        val sampleRateHz: Int,
        val bitDepth: Int?,
        val floatPcm: Boolean,
        val channels: Int,
        val mixerVerified: Boolean,
    )

    @Volatile var bitPerfectActive: Boolean = false
        private set
    @Volatile var outputFormat: OutputFormatInfo? = null
        private set
    @Volatile var routeLabel: String = "Speaker"
        private set
    @Volatile private var lastBitPerfectDevice: AudioDeviceInfo? = null
    @Volatile private var lastBitPerfectAttrs: PlatformAudioAttributes? = null

    // Android can report the speaker route just before becoming-noisy pauses the player.
    fun reconnectTarget(): String? = confirmedBluetooth?.takeIf {
        disconnectedAt == 0L || android.os.SystemClock.elapsedRealtime() - disconnectedAt <= 2_000L
    }
    var routeListener: ((AudioDeviceInfo) -> Unit)? = null

    init {
        val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        devices.singleOrNull { it.type in headphoneTypes }?.let(::selectProfile)
    }

    // The platform preference concerns mixer output only. It cannot certify source fidelity.
    private var routedTrack = java.lang.ref.WeakReference<android.media.AudioTrack>(null)
    var onRouteChanged: (() -> Unit)? = null

    fun trackRouted(track: android.media.AudioTrack) {
        routedTrack = java.lang.ref.WeakReference(track)
        outputFormat = readTrackFormat(track, mixerVerified = false)
        track.routedDevice?.let(::routed)
        onRouteChanged?.invoke()
    }

    private fun readTrackFormat(track: android.media.AudioTrack, mixerVerified: Boolean): OutputFormatInfo? {
        if (track.state == android.media.AudioTrack.STATE_UNINITIALIZED) return null
        val fmt = track.format
        val (depth, isFloat) = encodingDepth(fmt.encoding)
        val rate = fmt.sampleRate.takeIf { it > 0 } ?: return null
        val channels = fmt.channelCount.takeIf { it > 0 } ?: return null
        return OutputFormatInfo(rate, depth, isFloat, channels, mixerVerified)
    }

    private fun encodingDepth(encoding: Int): Pair<Int?, Boolean> = when {
        encoding == android.media.AudioFormat.ENCODING_PCM_16BIT -> 16 to false
        Build.VERSION.SDK_INT >= 31 && encoding == android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24 to false
        Build.VERSION.SDK_INT >= 31 && encoding == android.media.AudioFormat.ENCODING_PCM_32BIT -> 32 to false
        encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT -> 32 to true
        else -> null to false
    }

    fun syncBitPerfect(session: Int, eligible: Boolean) {
        if (Build.VERSION.SDK_INT < 34) return
        val track = routedTrack.get()
        val profile = active.value.profile
        val usb = track?.routedDevice?.takeIf { it.type in usbTypes }
        if (!eligible || track == null || usb == null || track.audioSessionId != session ||
            profile.enabled || profile.balance != 0 || profile.mono || profile.vocalReductionActive || !profile.isGaplessActive) {
            clearBitPerfect()
            return
        }
        val attributes = track.audioAttributes
        val format = track.format
        var verifiedFormat: OutputFormatInfo? = null
        val applied = runCatching {
            val match = audioManager.getSupportedMixerAttributes(usb).firstOrNull {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    it.format.sampleRate == format.sampleRate && it.format.encoding == format.encoding &&
                    it.format.channelMask == format.channelMask
            } ?: return@runCatching false
            val confirmed = if (lastBitPerfectDevice?.id == usb.id && lastBitPerfectAttrs == attributes &&
                audioManager.getPreferredMixerAttributes(attributes, usb) == match) {
                match
            } else {
                clearBitPerfect()
                if (!audioManager.setPreferredMixerAttributes(attributes, usb, match)) return@runCatching false
                lastBitPerfectDevice = usb
                lastBitPerfectAttrs = attributes
                audioManager.getPreferredMixerAttributes(attributes, usb)?.takeIf { it == match }
            }
            if (confirmed != null) {
                val (depth, isFloat) = encodingDepth(confirmed.format.encoding)
                verifiedFormat = OutputFormatInfo(
                    sampleRateHz = confirmed.format.sampleRate,
                    bitDepth = depth,
                    floatPcm = isFloat,
                    channels = confirmed.format.channelCount,
                    mixerVerified = true,
                )
                true
            } else false
        }.getOrDefault(false)
        if (!applied) {
            clearBitPerfect()
            outputFormat = readTrackFormat(track, mixerVerified = false)
        } else {
            bitPerfectActive = true
            outputFormat = verifiedFormat ?: readTrackFormat(track, mixerVerified = false)
        }
    }

    fun clearBitPerfect() {
        if (Build.VERSION.SDK_INT >= 34) {
            val prevDevice = lastBitPerfectDevice
            val prevAttrs = lastBitPerfectAttrs
            if (prevDevice != null && prevAttrs != null) {
                runCatching { audioManager.clearPreferredMixerAttributes(prevAttrs, prevDevice) }
            }
        }
        lastBitPerfectDevice = null
        lastBitPerfectAttrs = null
        bitPerfectActive = false
        outputFormat = routedTrack.get()?.let { readTrackFormat(it, mixerVerified = false) }
    }

    private fun read() = prefs.getString(key, null)?.let { runCatching { SoundProfile.decode(it) }.getOrNull() } ?: fallback

    fun legacy(saved: Listening) {
        fallback = SoundProfile.legacy(saved)
        if (!prefs.contains(key)) active.value = active.value.copy(profile = fallback)
    }

    fun routed(device: AudioDeviceInfo) {
        routedBluetooth = device.routeAddress()?.takeIf { device.type in bluetoothTypes }
        if (device.type !in usbTypes) clearBitPerfect()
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
        val label = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
            in usbTypes -> device.productName.toString().takeIf { it.isNotBlank() }?.let { "USB DAC · $it" } ?: "USB DAC"
            in bluetoothTypes -> device.productName.toString().takeIf { it.isNotBlank() }?.let { "Bluetooth · $it" } ?: "Bluetooth"
            else -> device.productName.toString().ifBlank { "Audio output" }
        }
        routeLabel = label
        val next = device.profileKey()
        if (next != key || active.value.output != label) {
            key = next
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
        if (value.enabled || value.balance != 0 || value.mono) clearBitPerfect()
    }

    companion object {
        val bluetoothTypes = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID)
        val usbTypes = setOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_ACCESSORY)
        private val headphoneTypes = bluetoothTypes + usbTypes + setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_WIRED_HEADSET)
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
