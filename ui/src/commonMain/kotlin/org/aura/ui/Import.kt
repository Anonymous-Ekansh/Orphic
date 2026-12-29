package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

/** Snapshot driving the Library playlist import sheet. Never carries cookies or tokens. */
data class ImportSheetState(
    val busy: Boolean = false,
    val error: String? = null,
    val status: String? = null,
    val youtubePlaylists: List<RemotePlaylistSummary> = emptyList(),
    val spotifyPlaylists: List<RemotePlaylistSummary> = emptyList(),
    val youtubeLoading: Boolean = false,
    val spotifyLoading: Boolean = false,
    val pendingConflict: PendingImportConflict? = null,
)

data class PendingImportConflict(
    val title: String,
    val trackCount: Int,
    val incoming: List<Track>,
    val source: String? = null,
    val sourceId: String? = null,
    val expected: Playlist,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportPlaylistSheet(
    state: ImportSheetState,
    authState: AuthState,
    spotifyAuthState: SpotifyAuthState,
    onImportLink: (String) -> Unit,
    onLoadYouTube: () -> Unit,
    onLoadSpotify: () -> Unit,
    onImportRemote: (RemotePlaylistSummary) -> Unit,
    onConnectYouTube: () -> Unit,
    onStartSpotifyEmailLogin: (String) -> Unit,
    onSubmitSpotifyCode: (String) -> Unit,
    onCancelSpotifyLogin: () -> Unit,
    onDisconnectSpotify: () -> Unit,
    onResolveConflict: (PlaylistMergeMode) -> Unit,
    onDismissConflict: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    var link by remember { mutableStateOf("") }
    var spotifyEmail by remember { mutableStateOf("") }
    var spotifyCode by remember { mutableStateOf("") }
    val validLink = remember(link) { PlaylistLinkParser.parse(link) != null }
    val validEmail = remember(spotifyEmail) { spotifyEmail.trim().let { it.contains('@') && it.contains('.') } }

    LaunchedEffect(authState) {
        if (authState is AuthState.SignedIn && state.youtubePlaylists.isEmpty() && !state.youtubeLoading) {
            onLoadYouTube()
        }
    }
    LaunchedEffect(spotifyAuthState) {
        if (spotifyAuthState is SpotifyAuthState.Connected && state.spotifyPlaylists.isEmpty() && !state.spotifyLoading) {
            onLoadSpotify()
        }
    }

    if (state.pendingConflict != null) {
        val conflict = state.pendingConflict
        AlertDialog(
            onDismissRequest = onDismissConflict,
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            shape = RoundedCornerShape(22.dp),
            title = { Heading("Playlist already exists", 21) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    Text(
                        "“${conflict.title}” is already in your library (${plural(conflict.trackCount, "track")} incoming). Choose how to import:",
                        color = p.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    PlaylistMergeMode.entries.forEachIndexed { idx, mode ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressScale(target = 0.98f) { onResolveConflict(mode) }
                                .surfacePanel(segmentPos(idx, PlaylistMergeMode.entries.size), active = mode == PlaylistMergeMode.Merge)
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                mode.label,
                                color = if (mode == PlaylistMergeMode.Merge) p.limeInk else p.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.72f), size = 16.dp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onDismissConflict) { Text("Cancel", color = p.sub) }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        val maxHeight = (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density * 0.82f).dp
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .background(
                    Brush.verticalGradient(
                        0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.05f),
                        0.28f to Color.Transparent,
                    ),
                ),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Gut)
                    .padding(bottom = 28.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)) {
                    Heading("Import playlists", 23, Modifier.weight(1f))
                    if (state.busy) {
                        CircularProgressIndicator(color = p.limeInk, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    }
                }

                if (state.status != null && state.error == null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                            .surfacePanel(SegmentPos.Single, active = true)
                            .padding(12.dp),
                    ) {
                        Text(state.status, color = p.limeInk, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (state.error != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                            .surfacePanel(SegmentPos.Single)
                            .padding(12.dp),
                    ) {
                        Text(state.error, color = p.ink, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }

                // 1. Public Link Import (zero login required)
                Caption("Paste a playlist link", p.limeInk)
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = link,
                        onValueChange = { link = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("Spotify or YouTube Music URL", color = p.sub, fontSize = 14.sp) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.limeInk,
                            unfocusedBorderColor = p.hairlineStrong,
                            focusedTextColor = p.ink,
                            unfocusedTextColor = p.ink,
                            cursorColor = p.limeInk,
                        ),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "No sign-in needed for public playlists.",
                            color = p.sub,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .clip(EdgePill)
                                .background(if (validLink && !state.busy) p.lime else p.raised)
                                .pressScale(enabled = validLink && !state.busy, target = 0.96f) {
                                    onImportLink(link)
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                        ) {
                            Text(
                                "Import",
                                color = if (validLink && !state.busy) p.onLime else p.sub,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                // 2. YouTube Music Account
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Caption("YouTube Music", p.limeInk) }
                    if (authState is AuthState.SignedIn) {
                        TextButton(onLoadYouTube, enabled = !state.youtubeLoading) {
                            Text(if (state.youtubeLoading) "Loading…" else "Refresh", color = p.sub, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                when (authState) {
                    is AuthState.SignedIn -> {
                        if (state.youtubeLoading && state.youtubePlaylists.isEmpty()) {
                            LoadingCard("Loading your YouTube Music playlists…")
                        } else if (state.youtubePlaylists.isEmpty()) {
                            ActionCard("Load your playlists", authState.profile.name, Glyph.History, onClick = onLoadYouTube)
                        } else {
                            RemotePlaylistGroup(state.youtubePlaylists, enabled = !state.busy, onImportRemote)
                        }
                    }
                    else -> {
                        ActionCard(
                            title = "Connect YouTube Music",
                            subtitle = "Browse Liked Music and saved playlists.",
                            icon = Glyph.Heart,
                            onClick = onConnectYouTube,
                        )
                    }
                }

                // 3. Spotify Account (Native email one-time-code sign-in + spclient rootlist)
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Caption("Spotify", p.limeInk) }
                    if (spotifyAuthState is SpotifyAuthState.Connected) {
                        TextButton(onLoadSpotify, enabled = !state.spotifyLoading) {
                            Text(if (state.spotifyLoading) "Loading…" else "Refresh", color = p.sub, fontSize = 12.sp)
                        }
                        TextButton(onDisconnectSpotify) {
                            Text("Disconnect", color = p.sub, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                when (spotifyAuthState) {
                    is SpotifyAuthState.Connected -> {
                        if (state.spotifyLoading && state.spotifyPlaylists.isEmpty()) {
                            LoadingCard("Loading your Spotify playlists…")
                        } else if (state.spotifyPlaylists.isEmpty()) {
                            ActionCard("Load your playlists", spotifyAuthState.profile.displayName, Glyph.History, onClick = onLoadSpotify)
                        } else {
                            RemotePlaylistGroup(state.spotifyPlaylists, enabled = !state.busy, onImportRemote)
                        }
                    }
                    SpotifyAuthState.SendingCode -> LoadingCard("Sending sign-in code to your email…")
                    SpotifyAuthState.VerifyingCode -> LoadingCard("Verifying code and connecting Spotify…")
                    is SpotifyAuthState.AwaitingCode -> {
                        Column(
                            Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "Enter the ${spotifyAuthState.codeLength}-digit code sent to ${spotifyAuthState.email}",
                                color = p.ink,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            spotifyAuthState.error?.let { err ->
                                Text(err, color = p.limeInk, fontSize = 12.sp)
                            }
                            OutlinedTextField(
                                value = spotifyCode,
                                onValueChange = { spotifyCode = it.filter(Char::isDigit).take(spotifyAuthState.codeLength) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                placeholder = { Text("6-digit code", color = p.sub, fontSize = 14.sp) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = p.limeInk,
                                    unfocusedBorderColor = p.hairlineStrong,
                                    focusedTextColor = p.ink,
                                    unfocusedTextColor = p.ink,
                                    cursorColor = p.limeInk,
                                ),
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton({
                                    spotifyCode = ""
                                    onCancelSpotifyLogin()
                                }) { Text("Cancel", color = p.sub) }
                                Spacer(Modifier.width(8.dp))
                                val canSubmit = spotifyCode.length == spotifyAuthState.codeLength
                                Box(
                                    Modifier
                                        .clip(EdgePill)
                                        .background(if (canSubmit) p.lime else p.raised)
                                        .pressScale(enabled = canSubmit, target = 0.96f) {
                                            val code = spotifyCode
                                            spotifyCode = ""
                                            onSubmitSpotifyCode(code)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        "Verify",
                                        color = if (canSubmit) p.onLime else p.sub,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Column(
                            Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "Sign in with your Spotify email. A one-time code will be sent to your inbox — no password stored.",
                                color = p.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                            if (spotifyAuthState is SpotifyAuthState.Failed) {
                                Text(spotifyAuthState.reason, color = p.limeInk, fontSize = 12.sp)
                            }
                            OutlinedTextField(
                                value = spotifyEmail,
                                onValueChange = { spotifyEmail = it.take(120) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                placeholder = { Text("Spotify email address", color = p.sub, fontSize = 14.sp) },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = p.limeInk,
                                    unfocusedBorderColor = p.hairlineStrong,
                                    focusedTextColor = p.ink,
                                    unfocusedTextColor = p.ink,
                                    cursorColor = p.limeInk,
                                ),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Box(
                                    Modifier
                                        .clip(EdgePill)
                                        .background(if (validEmail) p.lime else p.raised)
                                        .pressScale(enabled = validEmail, target = 0.96f) {
                                            spotifyCode = ""
                                            onStartSpotifyEmailLogin(spotifyEmail.trim())
                                        }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        "Send code",
                                        color = if (validEmail) p.onLime else p.sub,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemotePlaylistGroup(
    items: List<RemotePlaylistSummary>,
    enabled: Boolean,
    onImport: (RemotePlaylistSummary) -> Unit,
) {
    val p = O
    Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
        items.forEachIndexed { idx, pl ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressScale(enabled = enabled, target = 0.98f) { onImport(pl) }
                    .surfacePanel(segmentPos(idx, items.size))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Sleeve(pl.artwork, pl.title, Modifier.size(46.dp), EdgeSmall)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(pl.title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val meta = buildList {
                        pl.trackCount?.let { add(plural(it, "track")) }
                        if (pl.subtitle.isNotBlank()) add(pl.subtitle)
                    }.joinToString(" · ").ifEmpty { pl.source.label }
                    Text(meta, color = p.sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier
                        .clip(EdgePill)
                        .background(p.raised)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Import", color = if (enabled) p.limeInk else p.sub, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun ActionCard(
    title: String,
    subtitle: String,
    icon: Glyph,
    pos: SegmentPos = SegmentPos.Single,
    onClick: () -> Unit,
) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(target = 0.98f, onClick = onClick)
            .surfacePanel(pos)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, active = false)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = p.sub, fontSize = 12.sp)
        }
        Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.72f), size = 18.dp)
    }
}

@Composable
private fun LoadingCard(text: String) {
    val p = O
    Row(
        Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(color = p.limeInk, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        Text(text, Modifier.padding(start = 12.dp), color = p.sub, fontSize = 13.sp)
    }
}
