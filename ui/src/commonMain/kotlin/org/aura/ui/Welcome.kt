package org.aura.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import org.aura.core.*

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Welcome(editing: Boolean, error: String?, dismiss: () -> Unit, close: () -> Unit) {
    val a = LocalActions.current
    val p = O
    val motion = LocalMotion.current
    val start = if (editing) 1 else 0
    var page by rememberSaveable { mutableIntStateOf(start) }
    var style by rememberSaveable { mutableStateOf(a.saved.discoveryStyle?.takeIf { it in DiscoveryStyles }) }
    var history by rememberSaveable { mutableStateOf(!a.saved.pauseHistory) }
    fun back() { if (page > start) page-- else close() }
    fun finish(skip: Boolean) {
        val chosen = if (skip) null else style
        val pause = !history
        a.change { it.copy(setupComplete = true, discoveryStyle = chosen, pauseHistory = pause) }
        if (editing) close()
    }
    BackHandler(editing || page > 0) { back() }
    Column(Modifier.fillMaxSize().background(p.bg).safeDrawingPadding().padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 500.dp).fillMaxWidth().height(68.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (page > 0) Tool(Glyph.Back, "Back", action = ::back) else Brand()
            Spacer(Modifier.weight(1f))
            if (editing) TextButton(close) { Text("Cancel", color = p.sub) }
            else TextButton({ finish(true) }) { Text("Skip setup", color = p.sub) }
        }
        AnimatedContent(page, Modifier.widthIn(max = 500.dp).fillMaxWidth().weight(1f),
            transitionSpec = {
                val sign = if (targetState > initialState) 1 else -1
                if (motion) (fadeIn(tween(180)) + slideInHorizontally(tween(240)) { sign * it / 6 }) togetherWith fadeOut(tween(120))
                else EnterTransition.None togetherWith ExitTransition.None
            }, label = "welcome") { step ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                when (step) {
                    0 -> {
                        Sleeve(null, "Orphic night", Modifier.fillMaxWidth().heightIn(max = 278.dp).aspectRatio(1.37f), EdgeCover)
                        Spacer(Modifier.height(26.dp))
                        Heading("Your first listen", 32)
                        IntroText("Bring your own audio or find music online. Set up a personal shelf in two steps, or jump straight into Home.")
                        IntroText("No account needed. You can change your choices in Settings.")
                        Spacer(Modifier.height(24.dp))
                        Caption("On the player artwork", p.limeInk)
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Symbol(Glyph.Lyrics, tint = p.sub, size = 19.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Swipe up on the left for lyrics", color = p.ink)
                        }
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Symbol(Glyph.Queue, tint = p.sub, size = 19.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Swipe up on the right for the queue", color = p.ink)
                        }
                    }
                    1 -> {
                        Caption("Music preferences", p.limeInk)
                        Heading("What sounds good?", 30, Modifier.padding(top = 12.dp))
                        IntroText("Choose one style for a new shelf on Home. Tap it again to turn the shelf off.")
                        Spacer(Modifier.height(14.dp))
                        DiscoveryStyles.chunked(2).forEach { pair ->
                            Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { label ->
                                    val selected = style == label
                                    Row(Modifier.weight(1f).clip(EdgeCover)
                                        .background(if (selected) p.lime else p.raised)
                                        .selectable(selected, role = Role.RadioButton) { style = if (selected) null else label }
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(label, Modifier.weight(1f), color = if (selected) p.onLime else p.ink,
                                            fontWeight = FontWeight.SemiBold)
                                        if (selected) Symbol(Glyph.Check, tint = p.onLime, size = 18.dp)
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        Caption("Listening preferences", p.limeInk)
                        Heading("How picks work", 30, Modifier.padding(top = 12.dp))
                        IntroText(style?.let { "When you open Orphic, it searches YouTube and Spotify for “$it music”. Favourites help rank the results on this device." }
                            ?: "Home will show the regular catalogue. No extra style search will be sent.")
                        Spacer(Modifier.height(22.dp))
                        SettingsSwitchRow(Glyph.History, "Remember plays",
                            "Show recently played tracks and use their artists to sort style picks.",
                            history, SegmentPos.Single) { history = it }
                        IntroText("Turning this off pauses listening history and stops using it for picks. It won’t delete past plays.")
                        IntroText("Music preferences and history are stored here. Orphic doesn’t send your listening history to providers for recommendations.")
                    }
                }
            }
        }
        if (error != null) Notice(error, "OK", dismiss)
        Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (i in start..2) Box(Modifier.size(if (i == page) 22.dp else 6.dp, 5.dp)
                .background(if (i == page) p.limeInk else p.hairlineStrong, EdgePill))
        }
        Row(Modifier.padding(bottom = 18.dp).widthIn(max = 500.dp).fillMaxWidth()
            .clip(EdgePill).background(p.lime).pressScale { if (page < 2) page++ else finish(false) }
            .padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(when (page) {
                0 -> "Get started"
                1 -> if (style == null) "Continue without a style" else "Continue"
                else -> if (editing) "Save preferences" else "Start listening"
            }, color = p.onLime, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Spacer(Modifier.width(10.dp))
            Symbol(Glyph.Right, tint = p.onLime, size = 18.dp)
        }
    }
}

@Composable
private fun IntroText(text: String) {
    Text(text, Modifier.padding(top = 12.dp), color = O.sub, fontSize = 16.sp, lineHeight = 23.sp)
}
