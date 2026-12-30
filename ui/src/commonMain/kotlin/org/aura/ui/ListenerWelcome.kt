package org.aura.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.ListenerProfile

/**
 * First-launch listener profile screen.
 * Saves the name (and optional nickname/handle) locally on this device with guest access.
 */
@Composable
internal fun ListenerWelcome(
    countAvailable: Boolean,
    saving: Boolean,
    error: String?,
    onSave: (String, String?, Boolean, Boolean) -> Unit,
) {
    val p = O
    var countEnabled by rememberSaveable { mutableStateOf(false) }
    var shareProfile by rememberSaveable { mutableStateOf(true) }
    var name by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }

    val cleanName = name.trim()
    val cleanNick = nickname.trim().take(ListenerProfile.MAX_LENGTH).ifEmpty { null }
    val valid = ListenerProfile.validName(cleanName) && !saving

    fun submit() {
        if (valid) onSave(cleanName, cleanNick, countEnabled, shareProfile)
    }

    fun continueAsGuest() {
        if (!saving) onSave("Listener", null, countEnabled, shareProfile)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .background(
                Brush.verticalGradient(
                    0f to p.lime.copy(alpha = if (p.dark) 0.11f else 0.08f),
                    0.42f to Color.Transparent,
                ),
            )
            .safeDrawingPadding()
            .imePadding(),
    ) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxSize()
                .align(Alignment.Center)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Brand()
            Heading("What should we call you?", 29, pixel = true)
            Text(
                "Personalise your Orphic listener profile. You won’t be asked again on this device.",
                color = p.sub,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )

            Spacer(Modifier.height(4.dp))

            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= ListenerProfile.MAX_LENGTH) name = it },
                singleLine = true,
                label = { Text("Your name", color = p.sub) },
                placeholder = { Text("e.g. Alex", color = p.sub.copy(alpha = 0.6f)) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.limeInk,
                    unfocusedBorderColor = p.hairlineStrong,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                    cursorColor = p.limeInk,
                ),
            )

            OutlinedTextField(
                value = nickname,
                onValueChange = { if (it.length <= ListenerProfile.MAX_LENGTH) nickname = it.filterNot(Char::isISOControl) },
                singleLine = true,
                label = { Text("Nickname / handle (optional)", color = p.sub) },
                placeholder = { Text("e.g. @nightlistener", color = p.sub.copy(alpha = 0.6f)) },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.limeInk,
                    unfocusedBorderColor = p.hairlineStrong,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                    cursorColor = p.limeInk,
                ),
            )

            if (countAvailable) {
                SettingsSwitchRow(
                    icon = Glyph.History,
                    title = "Include me in listener counts",
                    subtitle = "Send an anonymous ID, app version and last visit to Firebase.",
                    checked = countEnabled,
                    pos = SegmentPos.Single,
                    onChange = { if (!saving) countEnabled = it },
                )
                SettingsSwitchRow(
                    icon = Glyph.History,
                    title = "Share profile with listener count",
                    subtitle = "Include your name and nickname when listener counts are enabled.",
                    checked = shareProfile,
                    pos = SegmentPos.Single,
                    onChange = { if (!saving) shareProfile = it },
                )
            }
            Text(
                if (countAvailable && countEnabled && shareProfile) "Firebase will receive your profile when you continue. Guests appear as Listener."
                else "Your name and nickname stay on this device.",
                color = p.sub,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )

            error?.let {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.lime.copy(alpha = 0.14f))
                        .padding(12.dp),
                ) {
                    Text(it, color = p.limeInk, fontSize = 13.sp)
                }
            }

            Spacer(Modifier.weight(1f, fill = true))

            Button(
                onClick = ::submit,
                enabled = valid,
                shape = EdgePill,
                colors = ButtonDefaults.buttonColors(
                    containerColor = p.lime,
                    contentColor = p.onLime,
                    disabledContainerColor = p.panelFill,
                    disabledContentColor = p.sub,
                ),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Text(
                    if (saving) "Saving…" else "Continue to Orphic",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            TextButton(
                onClick = ::continueAsGuest,
                enabled = !saving,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                Text(
                    "Continue as guest",
                    color = p.sub,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
