package org.aura.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*
import kotlin.math.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

@Composable private fun SoundSlider(
    name: String, value: Float, display: String, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit,
) {
    val p = O
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = p.ink, fontSize = 12.sp, modifier = Modifier.width(64.dp))
        Slider(value = value.coerceIn(range), onValueChange = change, valueRange = range,
            modifier = Modifier.weight(1f).semantics { contentDescription = name },
            colors = SliderDefaults.colors(thumbColor = p.lime, activeTrackColor = p.limeInk,
                inactiveTrackColor = p.ink.copy(alpha = .14f)))
        Text(display, color = p.limeInk, fontSize = 12.sp, modifier = Modifier.width(66.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable private fun SoundSwitch(name: String, enabled: Boolean, change: (Boolean) -> Unit) {
    val p = O
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = p.ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Switch(enabled, change, modifier = Modifier.semantics { contentDescription = name },
            colors = SwitchDefaults.colors(checkedThumbColor = p.onLime, checkedTrackColor = p.lime))
    }
}

@Composable private fun SoundButton(name: String, selected: Boolean = false, click: () -> Unit) {
    val p = O
    Box(Modifier.heightIn(min = 48.dp).clip(EdgePill).background(if (selected) p.lime else p.panelFill)
        .clickable(onClick = click).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(name, color = if (selected) p.onLime else p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

private fun Float.db() = "${(this * 10).roundToInt() / 10f} dB"

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun EqSheet(
    sound: OutputSound, update: (SoundProfile) -> Unit, importAutoEq: () -> Unit,
    removeCurve: (String) -> Unit, onOpenSystemEq: () -> Unit, onDismiss: () -> Unit,
) {
    val p = O
    val s = sound.profile
    var band by remember(sound.output) { mutableIntStateOf(-1) }
    fun edit(index: Int, filter: ToneBand) {
        update(s.copy(enabled = true, preset = EqPreset.Custom, headphone = null,
            bands = s.bands.toMutableList().apply { this[index] = filter }))
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg, contentColor = p.ink) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Gut, vertical = 6.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading("Sound", 24)
            Label("${sound.output} · Settings saved for this output", p.sub)
            Column(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp)) {
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransitionMode.entries.forEach { mode ->
                        val active = s.effectiveTransitionMode == mode
                        Box(
                            Modifier
                                .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = if (active) p.lime else p.raised)
                                .pressScale(target = 0.96f) {
                                    update(
                                        when (mode) {
                                            TransitionMode.Gapless -> s.copy(transitionMode = mode, fadeSeconds = 0)
                                            TransitionMode.Crossfade -> s.copy(transitionMode = mode, fadeSeconds = s.fadeSeconds.coerceAtLeast(3))
                                            TransitionMode.SmartMix -> s.copy(transitionMode = mode)
                                        },
                                    )
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                mode.label,
                                color = if (active) p.onLime else p.ink,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                if (s.effectiveTransitionMode != TransitionMode.Gapless) {
                    SoundSlider(
                        if (s.effectiveTransitionMode == TransitionMode.SmartMix) "Fallback crossfade" else "Crossfade",
                        s.fadeSeconds.toFloat(),
                        if (s.fadeSeconds == 0) "Off" else "${s.fadeSeconds} sec",
                        0f..12f,
                    ) { update(s.copy(fadeSeconds = it.roundToInt())) }
                }
                Label(
                    when (s.effectiveTransitionMode) {
                        TransitionMode.Gapless -> "Gapless for compatible tracks"
                        TransitionMode.Crossfade -> "Overlaps songs when the next track is ready"
                        TransitionMode.SmartMix -> "Uses measured acoustic windows when available; stays gapless on albums and live sets"
                    },
                    p.sub,
                )
                SoundSlider("Balance", s.balance.toFloat(), when {
                    s.balance < 0 -> "L ${abs(s.balance)}"
                    s.balance > 0 -> "R ${s.balance}"
                    else -> "Center"
                }, -100f..100f) { update(s.copy(balance = if (abs(it) < 3) 0 else it.roundToInt())) }
                SoundSwitch("Mono audio", s.mono) { update(s.copy(mono = it)) }
                SoundSwitch("Karaoke vocal reduction", s.vocalReduction) { update(s.copy(vocalReduction = it)) }
                if (s.vocalReduction) {
                    if (s.mono) Label("Vocal reduction is paused while mono is on.", p.sub)
                    else {
                        SoundSlider("Center reduction", s.vocalReductionPercent.toFloat(), "${s.vocalReductionPercent}%", 0f..100f) {
                            update(s.copy(vocalReductionPercent = it.roundToInt()))
                        }
                        Label("For stereo tracks. Centered instruments may also get quieter.", p.sub)
                    }
                }
                SoundSwitch("Resume on Bluetooth reconnect", s.resumeBluetooth) { update(s.copy(resumeBluetooth = it)) }
                Label("Same identifiable headset within 30 seconds", p.sub)
            }
            SoundSwitch("10-band equalizer", s.enabled) { update(s.copy(enabled = it)) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                EqPreset.entries.filter { it != EqPreset.Custom }.forEach { preset ->
                    SoundButton(preset.label, s.preset == preset && s.enabled) {
                        update(s.withPreset(preset).copy(bass = 0))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                SoundButton("Import AutoEq", click = importAutoEq)
                SoundButton("System EQ") { onDismiss(); onOpenSystemEq() }
            }
            Label(s.headphone ?: "Load a headphone ParametricEQ.txt file or edit the bands below.", p.sub)
            if (sound.headphones.isNotEmpty()) {
                var removing by remember { mutableStateOf<String?>(null) }
                Label("Saved headphones", p.sub)
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    sound.headphones.forEach { curve ->
                        val name = curve.headphone ?: return@forEach
                        val selected = s.headphone == name && s.bands == curve.bands &&
                            s.preamp == curve.preamp && s.bass == curve.bass
                        SoundButton(name, selected && s.enabled) { update(s.withHeadphone(curve)) }
                        if (selected) SoundButton("Forget") { removing = name }
                    }
                }
                removing?.let { name ->
                    AlertDialog(
                        onDismissRequest = { removing = null },
                        title = { Heading("Forget headphones?", 22) },
                        text = { Text("Remove $name from saved profiles? Current output settings stay in place.") },
                        containerColor = p.sheetBg,
                        dismissButton = { TextButton({ removing = null }) { Text("Cancel") } },
                        confirmButton = { TextButton({ removeCurve(name); removing = null }) { Text("Forget") } },
                    )
                }
            }
            Column(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp)) {
                SoundSlider("Preamp", s.preamp, s.preamp.db(), -30f..6f) {
                    update(s.copy(enabled = true, preamp = (it * 10).roundToInt() / 10f))
                }
                SoundSlider("Bass", s.bass.toFloat(), "${s.bass / 10}%", 0f..1000f) {
                    update(s.copy(enabled = true, bass = it.roundToInt()))
                }
                Label("Lower the preamp if boosts cause distortion.", p.sub)
                HorizontalDivider(color = p.hairline, modifier = Modifier.padding(vertical = 12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                    SoundButton("All bands", band == -1) { band = -1 }
                    s.bands.indices.forEach { i ->
                        SoundButton("Band ${i + 1}", band == i) { band = i }
                    }
                }
                if (band == -1) {
                    s.bands.forEachIndexed { i, b ->
                        SoundSlider("${b.hz.roundToInt()} Hz", b.gain, b.gain.db(), -24f..24f) {
                            edit(i, b.copy(gain = (it * 10).roundToInt() / 10f))
                        }
                    }
                } else {
                    val b = s.bands[band]
                    val index = band
                    Spacer(Modifier.height(10.dp))
                    Label("Parametric EQ · Band ${index + 1}", p.sub)
                    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                        FilterShape.entries.forEach { shape ->
                            SoundButton(shape.label, b.shape == shape) { edit(index, b.copy(shape = shape)) }
                        }
                    }
                    SoundSlider("Center", ln(b.hz), "${b.hz.roundToInt()} Hz", ln(10f)..ln(24000f)) {
                        edit(index, b.copy(hz = exp(it).roundToInt().coerceIn(10, 24000).toFloat()))
                    }
                    SoundSlider("Gain", b.gain, b.gain.db(), -24f..24f) {
                        edit(index, b.copy(gain = (it * 10).roundToInt() / 10f))
                    }
                    SoundSlider("Q", ln(b.q), b.q.toString(), ln(.1f)..ln(20f)) {
                        edit(index, b.copy(q = (exp(it) * 100).roundToInt().coerceIn(10, 2000) / 100f))
                    }
                }
            }
            SoundButton("Reset this output") { update(SoundProfile()) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ListenBrainzSheet(
    username: String?,
    enabled: Boolean,
    busy: Boolean,
    error: String?,
    onConnect: (String) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    var token by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Gut, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Heading("ListenBrainz", 24)
            Text(
                "Opt-in scrobbling to your ListenBrainz profile. Your token is stored encrypted in Android Keystore and never included in backups or logs.",
                color = p.sub,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            error?.let {
                Box(Modifier.fillMaxWidth().background(p.lime.copy(alpha = 0.12f), Edge).padding(12.dp)) {
                    Text(it, color = p.limeInk, fontSize = 13.sp)
                }
            }
            if (username == null) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim() },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("Paste ListenBrainz user token", color = p.sub) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.limeInk,
                        unfocusedBorderColor = p.hairlineStrong,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                    ),
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(EdgePill)
                        .background(if (token.length >= 8 && !busy) p.lime else p.panelFill)
                        .clickable(enabled = token.length >= 8 && !busy) { onConnect(token) }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (busy) "Verifying…" else "Verify & connect",
                        color = if (token.length >= 8 && !busy) p.onLime else p.sub,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(horizontal = 14.dp, vertical = 12.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(username, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Label(if (enabled) "Scrobbling active" else "Scrobbling paused", p.sub)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = p.onLime,
                            checkedTrackColor = p.lime,
                        ),
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(EdgePill)
                        .background(p.panelFill)
                        .clickable(onClick = onDisconnect)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Disconnect ListenBrainz", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun LastFmSheet(
    connected: Boolean,
    enabled: Boolean,
    error: String?,
    onConnect: (apiKey: String, apiSecret: String, sessionKey: String) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    var apiKey by remember { mutableStateOf("") }
    var apiSecret by remember { mutableStateOf("") }
    var sessionKey by remember { mutableStateOf("") }
    val ready = apiKey.isNotBlank() && apiSecret.isNotBlank() && sessionKey.isNotBlank()
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Gut, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Heading("Last.fm", 24)
            Text(
                "Opt-in scrobbling using your own Last.fm API credentials. Keys are encrypted in Android Keystore and excluded from backups and logs.",
                color = p.sub,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            error?.let {
                Box(Modifier.fillMaxWidth().background(p.lime.copy(alpha = 0.12f), Edge).padding(12.dp)) {
                    Text(it, color = p.limeInk, fontSize = 13.sp)
                }
            }
            if (!connected) {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.limeInk,
                    unfocusedBorderColor = p.hairlineStrong,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                    cursorColor = p.limeInk,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it.trim() },
                    singleLine = true,
                    placeholder = { Text("Last.fm API key", color = p.sub) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                OutlinedTextField(
                    value = apiSecret,
                    onValueChange = { apiSecret = it.trim() },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("Last.fm API secret", color = p.sub) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                OutlinedTextField(
                    value = sessionKey,
                    onValueChange = { sessionKey = it.trim() },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text("Last.fm session key", color = p.sub) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors,
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(EdgePill)
                        .background(if (ready) p.lime else p.panelFill)
                        .clickable(enabled = ready) { onConnect(apiKey, apiSecret, sessionKey) }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Save & enable",
                        color = if (ready) p.onLime else p.sub,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(horizontal = 14.dp, vertical = 12.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Last.fm connected", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Label(if (enabled) "Scrobbling active" else "Scrobbling paused", p.sub)
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggleEnabled,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = p.onLime,
                            checkedTrackColor = p.lime,
                        ),
                    )
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(EdgePill)
                        .background(p.panelFill)
                        .clickable(onClick = onDisconnect)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Disconnect Last.fm", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }
}
