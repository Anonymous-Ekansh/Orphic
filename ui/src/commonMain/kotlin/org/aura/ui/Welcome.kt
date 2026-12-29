package org.aura.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Welcome(
    editingStep: OnboardingStep? = null,
    permissions: List<PermissionEntry> = emptyList(),
    requestPermission: (PermissionKey) -> Unit = {},
    authState: AuthState = AuthState.SignedOut,
    startSignIn: () -> Unit = {},
    signOut: () -> Unit = {},
    error: String?,
    dismiss: () -> Unit,
    close: () -> Unit,
) {
    val a = LocalActions.current
    val p = O
    val motion = LocalMotion.current
    val editing = editingStep != null
    val steps = remember(editingStep) {
        if (editingStep != null) listOf(editingStep) else OnboardingStep.entries
    }
    var index by rememberSaveable(editingStep) { mutableIntStateOf(0) }
    val currentStep = steps[index.coerceIn(0, steps.lastIndex)]
    var style by rememberSaveable { mutableStateOf(a.saved.discoveryStyle?.takeIf { it in DiscoveryStyles }) }
    var history by rememberSaveable { mutableStateOf(!a.saved.pauseHistory) }
    var theme by rememberSaveable { mutableStateOf(a.saved.themeMode) }

    fun back() {
        if (index > 0) index-- else close()
    }

    fun finish(skip: Boolean) {
        val chosen = if (skip) null else style
        val pause = !history
        a.change {
            it.copy(
                setupComplete = true,
                discoveryStyle = chosen,
                pauseHistory = pause,
                themeMode = if (skip) it.themeMode else theme,
            )
        }
        if (editing) close()
    }

    BackHandler(editing || index > 0) { back() }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.bg)
            .safeDrawingPadding()
            .padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().height(68.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editing || index > 0) Tool(Glyph.Back, "Back", action = ::back) else Brand()
            Spacer(Modifier.weight(1f))
            if (editing) {
                TextButton(close) { Text("Done", color = p.sub, fontWeight = FontWeight.Medium) }
            } else {
                TextButton({ finish(true) }) { Text("Skip setup", color = p.sub, fontWeight = FontWeight.Medium) }
            }
        }

        AnimatedContent(
            targetState = currentStep,
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().weight(1f),
            transitionSpec = {
                val sign = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                if (motion) (fadeIn(tween(180)) + slideInHorizontally(tween(240)) { sign * it / 7 }) togetherWith fadeOut(tween(120))
                else EnterTransition.None togetherWith ExitTransition.None
            },
            label = "welcomeStep",
        ) { step ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
                when (step) {
                    OnboardingStep.Welcome -> WelcomeStepContent(a.importBackup)
                    OnboardingStep.Permissions -> PermissionsStepContent(permissions, requestPermission)
                    OnboardingStep.Personalise -> PersonaliseStepContent(
                        theme = theme,
                        onTheme = { next ->
                            theme = next
                            a.change { it.copy(themeMode = next) }
                        },
                        style = style,
                        onStyle = { style = it },
                        history = history,
                        onHistory = { history = it },
                    )
                    OnboardingStep.Account -> AccountStepContent(
                        authState = authState,
                        startSignIn = startSignIn,
                        signOut = signOut,
                    )
                }
            }
        }

        if (error != null) Notice(error, "OK", dismiss)

        if (!editing) {
            Row(Modifier.padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                steps.forEachIndexed { i, _ ->
                    Box(
                        Modifier
                            .size(if (i == index) 22.dp else 6.dp, 5.dp)
                            .background(if (i == index) p.limeInk else p.hairlineStrong, EdgePill),
                    )
                }
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }

        val primaryLabel = when {
            editing && currentStep == OnboardingStep.Account -> "Done"
            editing -> "Save preferences"
            index < steps.lastIndex -> when (currentStep) {
                OnboardingStep.Welcome -> "Get started"
                OnboardingStep.Permissions -> "Continue"
                OnboardingStep.Personalise -> if (style == null) "Continue without a style" else "Continue"
                OnboardingStep.Account -> "Start listening"
            }
            else -> "Start listening"
        }

        Row(
            Modifier
                .padding(bottom = 18.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(EdgePill)
                .background(p.lime)
                .pressScale(target = 0.98f) {
                    when {
                        editing && currentStep == OnboardingStep.Account -> close()
                        editing -> finish(false)
                        index < steps.lastIndex -> index++
                        else -> finish(false)
                    }
                }
                .padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(primaryLabel, color = p.onLime, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            if (!editing) {
                Spacer(Modifier.width(10.dp))
                Symbol(Glyph.Right, tint = p.onLime, size = 18.dp)
            }
        }
    }
}

@Composable
private fun WelcomeStepContent(importBackup: () -> Unit) {
    val p = O
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(max = 246.dp).aspectRatio(1.56f),
        contentAlignment = Alignment.Center,
    ) {
        val side = minOf(maxHeight * .78f, maxWidth * .46f)
        for (i in listOf(-1, 1, 0)) {
            CoverPrint(
                2 + i,
                Modifier
                    .size(side)
                    .graphicsLayer {
                        translationX = size.width * .39f * i
                        translationY = size.height * .04f * kotlin.math.abs(i)
                        scaleX = if (i == 0) 1f else 0.9f
                        scaleY = if (i == 0) 1f else 0.9f
                    }
                    .shadow(14.dp, EdgeCover)
                    .clip(EdgeCover),
            )
        }
    }
    Spacer(Modifier.height(22.dp))
    Heading("Your music, your way", 31)
    IntroText("Stream from open music catalogues or play files stored on this device. No mandatory account, no ads.")
    Spacer(Modifier.height(20.dp))
    Caption("Quick gestures", p.limeInk)
    Spacer(Modifier.height(10.dp))
    Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
        Row(
            Modifier.fillMaxWidth().surfacePanel(SegmentPos.First).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(Glyph.Lyrics, active = false)
            Text("Swipe up on the left of the cover for lyrics", Modifier.padding(start = 12.dp), color = p.ink, fontSize = 14.sp)
        }
        Row(
            Modifier.fillMaxWidth().surfacePanel(SegmentPos.Last).padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(Glyph.Queue, active = false)
            Text("Swipe up on the right for your queue", Modifier.padding(start = 12.dp), color = p.ink, fontSize = 14.sp)
        }
    }
    Spacer(Modifier.height(18.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(target = 0.98f, onClick = importBackup)
            .surfacePanel(SegmentPos.Single)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(Glyph.Folder, active = false)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Restore from backup", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Import an Orphic JSON backup file.", color = p.sub, fontSize = 12.sp)
        }
        Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.72f), size = 18.dp)
    }
}

@Composable
private fun PermissionsStepContent(
    permissions: List<PermissionEntry>,
    requestPermission: (PermissionKey) -> Unit,
) {
    val p = O
    Caption("Privacy & access", p.limeInk)
    Heading("Only what playback needs", 29, Modifier.padding(top = 10.dp))
    IntroText("Orphic never requests microphone, contacts, or full-storage scanning. Every step here is optional.")
    Spacer(Modifier.height(18.dp))
    if (permissions.isEmpty()) {
        Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp)) {
            Text("Permissions are managed by your device.", color = p.sub, fontSize = 14.sp)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
        permissions.forEachIndexed { idx, entry ->
            val pos = segmentPos(idx, permissions.size)
            val icon = when (entry.key) {
                PermissionKey.Notifications -> Glyph.Volume
                PermissionKey.LocalFiles -> Glyph.Folder
                PermissionKey.BackgroundPlayback -> Glyph.Play
                PermissionKey.Network -> Glyph.Bars
            }
            val interactive = entry.state == PermissionState.NeedsPrompt
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 74.dp)
                    .pressScale(enabled = interactive, target = 0.98f) { requestPermission(entry.key) }
                    .surfacePanel(pos, active = entry.state == PermissionState.Granted)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBadge(icon, active = entry.state == PermissionState.Granted)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(entry.title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(entry.summary, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                }
                val (badgeLabel, badgeBg, badgeFg) = when (entry.state) {
                    PermissionState.Granted -> Triple("Allowed", p.lime.copy(alpha = 0.18f), p.limeInk)
                    PermissionState.System -> Triple("System", p.raised, p.sub)
                    PermissionState.NeedsPrompt -> Triple("Allow", p.lime, p.onLime)
                }
                Box(
                    Modifier
                        .clip(EdgePill)
                        .background(badgeBg)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(badgeLabel, color = badgeFg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PersonaliseStepContent(
    theme: ThemeMode,
    onTheme: (ThemeMode) -> Unit,
    style: String?,
    onStyle: (String?) -> Unit,
    history: Boolean,
    onHistory: (Boolean) -> Unit,
) {
    val p = O
    val a = LocalActions.current
    val saved = a.saved
    Caption("Appearance & taste", p.limeInk)
    Heading("Make it yours", 29, Modifier.padding(top = 10.dp))
    IntroText("Pick a look and a starting sound for Home. You can change everything later in Settings.")
    Spacer(Modifier.height(16.dp))

    Caption("Theme")
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ThemeMode.entries.forEach { mode ->
            val selected = theme == mode
            Box(
                Modifier
                    .weight(1f)
                    .clip(EdgePill)
                    .background(if (selected) p.lime else p.raised)
                    .selectable(selected, role = Role.RadioButton) { onTheme(mode) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    mode.label,
                    color = if (selected) p.onLime else p.ink,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }

    Spacer(Modifier.height(20.dp))
    Caption("Home sound")
    Spacer(Modifier.height(8.dp))
    DiscoveryStyles.chunked(2).forEach { pair ->
        Row(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pair.forEach { label ->
                val selected = style == label
                Row(
                    Modifier
                        .weight(1f)
                        .surfacePanel(SegmentPos.Single, active = selected, shape = EdgeCover)
                        .selectable(selected, role = Role.RadioButton) { onStyle(if (selected) null else label) }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label,
                        Modifier.weight(1f),
                        color = if (selected) p.limeInk else p.ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                    if (selected) Symbol(Glyph.Check, tint = p.limeInk, size = 17.dp)
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))
    SettingsSwitchRow(
        icon = Glyph.History,
        title = "Remember plays locally",
        subtitle = "Track recent songs on this device to rank style picks.",
        checked = history,
        pos = SegmentPos.Single,
        onChange = onHistory,
    )

    Spacer(Modifier.height(20.dp))
    Caption("Adventure level")
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AdventureLevel.entries.forEach { level ->
            val selected = saved.adventure == level
            Box(
                Modifier
                    .weight(1f)
                    .clip(EdgePill)
                    .background(if (selected) p.lime else p.raised)
                    .selectable(selected, role = Role.RadioButton) { a.change { it.copy(adventure = level) } }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    level.label,
                    color = if (selected) p.onLime else p.ink,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
    Label("${saved.adventure.summary}. Change this any time on For you.", p.sub, Modifier.padding(top = 7.dp))

    Spacer(Modifier.height(18.dp))
    Caption("Languages you enjoy")
    Spacer(Modifier.height(8.dp))
    TasteChipGrid(
        items = MusicLanguage.entries.filter { it != MusicLanguage.Other }
            .map { it.label to (it.name in saved.preferredLanguages) },
    ) { label ->
        MusicLanguage.entries.firstOrNull { it.label == label }?.let { lang ->
            a.change { it.toggleLanguage(lang) }
        }
    }

    Spacer(Modifier.height(16.dp))
    Caption("Genres you enjoy")
    Spacer(Modifier.height(8.dp))
    TasteChipGrid(
        items = MusicGenre.entries.filter { it != MusicGenre.World }
            .map { it.label to (it.name in saved.preferredGenres) },
    ) { label ->
        MusicGenre.entries.firstOrNull { it.label == label }?.let { genre ->
            a.change { it.toggleGenre(genre) }
        }
    }

    Spacer(Modifier.height(14.dp))
    IntroText(
        "Pick Indian or global languages and genres you like. For You builds Daily Mixes from these and from what you play.",
    )
}

@Composable
private fun TasteChipGrid(items: List<Pair<String, Boolean>>, onToggle: (String) -> Unit) {
    val p = O
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        items.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                pair.forEach { (label, selected) ->
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(EdgePill)
                            .background(if (selected) p.lime else p.raised)
                            .selectable(selected, role = Role.Checkbox) { onToggle(label) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            label,
                            Modifier.weight(1f),
                            color = if (selected) p.onLime else p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (selected) Symbol(Glyph.Check, tint = p.onLime, size = 14.dp)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AccountStepContent(
    authState: AuthState,
    startSignIn: () -> Unit,
    signOut: () -> Unit,
) {
    val p = O
    Caption("Optional connection", p.limeInk)
    Heading("Connect YouTube Music", 29, Modifier.padding(top = 10.dp))
    IntroText("Orphic works fully without signing in. Connect an account only if you want your profile linked for upcoming synced features.")
    Spacer(Modifier.height(20.dp))

    when (authState) {
        is AuthState.SignedIn -> {
            val profile = authState.profile
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                Row(
                    Modifier.fillMaxWidth().surfacePanel(SegmentPos.First, active = true).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(46.dp).clip(CircleShape).background(p.lime),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            profile.name.firstOrNull()?.uppercase() ?: "O",
                            color = p.onLime,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(profile.name, color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(profile.handle, profile.maskedEmail()).joinToString(" · ").ifEmpty { "Connected" }
                        Text(meta, color = p.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                    }
                    Symbol(Glyph.Check, "Connected", p.limeInk, 20.dp)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressScale(target = 0.98f, onClick = signOut)
                        .surfacePanel(SegmentPos.Last)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Glyph.Remove, tint = p.sub, size = 19.dp)
                    Text("Sign out and clear local session", Modifier.padding(start = 12.dp), color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        AuthState.Verifying -> {
            Row(
                Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(color = p.limeInk, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                Column(Modifier.padding(start = 14.dp)) {
                    Text("Checking account…", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Verifying your session with YouTube Music.", color = p.sub, fontSize = 12.sp)
                }
            }
        }
        is AuthState.Failed -> {
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.First).padding(16.dp)) {
                    Text(authState.reason, color = p.ink, fontSize = 14.sp, lineHeight = 20.sp)
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressScale(target = 0.98f, onClick = startSignIn)
                        .surfacePanel(SegmentPos.Last, active = true)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Try signing in again", Modifier.weight(1f), color = p.limeInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Symbol(Glyph.Right, tint = p.limeInk, size = 18.dp)
                }
            }
        }
        AuthState.SignedOut -> {
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressScale(target = 0.98f, onClick = startSignIn)
                    .surfacePanel(SegmentPos.Single)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBadge(Glyph.Heart, active = false)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Sign in with YouTube Music", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Opens a private in-app Google sign-in window.", color = p.sub, fontSize = 12.sp)
                }
                Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.72f), size = 18.dp)
            }
        }
    }

    Spacer(Modifier.height(18.dp))
    Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Caption("How your session is stored", p.limeInk)
            Text(
                "Session credentials are encrypted with Android Keystore in a dedicated private file. They are never added to JSON backups, never written to diagnostic logs, and are deleted immediately when you sign out.",
                color = p.sub,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
    }
}

@Composable
private fun IntroText(text: String) {
    Text(text, Modifier.padding(top = 10.dp), color = O.sub, fontSize = 15.sp, lineHeight = 22.sp)
}
