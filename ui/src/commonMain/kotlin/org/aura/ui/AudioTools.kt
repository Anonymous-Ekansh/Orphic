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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.EqPreset
import org.aura.core.Listening
import kotlin.math.roundToInt

private val EqBandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun EqSheet(
    saved: Listening,
    onChange: ((Listening) -> Listening) -> Unit,
    onOpenSystemEq: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    val bands = remember(saved.eqBands) {
        List(5) { idx -> saved.eqBands.getOrElse(idx) { 0 }.coerceIn(-1000, 1000) }
    }
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(
                    0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.06f),
                    0.32f to Color.Transparent,
                )
            )
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Gut, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Heading("Equalizer", 24)
                        Label("5-band audio EQ & bass boost", p.sub)
                    }
                    Switch(
                        checked = saved.eqEnabled,
                        onCheckedChange = { on -> onChange { it.copy(eqEnabled = on) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = p.onLime,
                            checkedTrackColor = p.lime,
                            uncheckedThumbColor = p.sub,
                            uncheckedTrackColor = p.panelFill,
                        ),
                    )
                }

                // Preset chips
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EqPreset.entries.forEach { preset ->
                        val selected = saved.eqPreset == preset
                        Box(
                            Modifier
                                .clip(EdgePill)
                                .background(if (selected) p.lime else p.panelFill)
                                .clickable {
                                    onChange {
                                        it.copy(
                                            eqEnabled = true,
                                            eqPreset = preset,
                                            eqBands = if (preset == EqPreset.Custom) bands else preset.bands,
                                        )
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                preset.label,
                                color = if (selected) p.onLime else p.ink,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EqBandLabels.forEachIndexed { idx, freq ->
                        val mb = bands[idx]
                        val db = mb / 100f
                        val label = if (db > 0f) "+${((db * 10).roundToInt()) / 10f} dB"
                        else "${((db * 10).roundToInt()) / 10f} dB"
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(freq, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.width(56.dp))
                            Slider(
                                value = mb.toFloat(),
                                onValueChange = { raw ->
                                    val updated = bands.toMutableList().apply { this[idx] = raw.roundToInt() }
                                    onChange { it.copy(eqEnabled = true, eqPreset = EqPreset.Custom, eqBands = updated) }
                                },
                                valueRange = -1000f..1000f,
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                colors = SliderDefaults.colors(
                                    thumbColor = if (saved.eqEnabled) p.lime else p.sub,
                                    activeTrackColor = if (saved.eqEnabled) p.limeInk else p.sub.copy(alpha = 0.5f),
                                    inactiveTrackColor = p.ink.copy(alpha = 0.14f),
                                ),
                            )
                            Text(
                                label,
                                color = if (mb != 0 && saved.eqEnabled) p.limeInk else p.sub,
                                fontSize = 12.sp,
                                modifier = Modifier.width(54.dp),
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    HorizontalDivider(color = p.hairline, modifier = Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text("Bass", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(56.dp))
                        Slider(
                            value = saved.bassBoost.toFloat(),
                            onValueChange = { raw ->
                                onChange { it.copy(eqEnabled = true, bassBoost = raw.roundToInt()) }
                            },
                            valueRange = 0f..1000f,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = if (saved.eqEnabled) p.lime else p.sub,
                                activeTrackColor = if (saved.eqEnabled) p.limeInk else p.sub.copy(alpha = 0.5f),
                                inactiveTrackColor = p.ink.copy(alpha = 0.14f),
                            ),
                        )
                        Text(
                            "${(saved.bassBoost / 10)}%",
                            color = if (saved.bassBoost > 0 && saved.eqEnabled) p.limeInk else p.sub,
                            fontSize = 12.sp,
                            modifier = Modifier.width(54.dp),
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(EdgePill)
                            .background(p.panelFill)
                            .clickable {
                                onChange { it.copy(eqPreset = EqPreset.Flat, eqBands = EqPreset.Flat.bands, bassBoost = 0) }
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Reset flat", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(EdgePill)
                            .background(p.lime)
                            .clickable {
                                onDismiss()
                                onOpenSystemEq()
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("System EQ", color = p.onLime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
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
