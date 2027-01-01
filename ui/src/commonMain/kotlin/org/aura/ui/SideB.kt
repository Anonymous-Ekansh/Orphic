package org.aura.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*

data class SideBActions(
    val onStart: (Track) -> Unit = {},
    val onSelectOpener: (Track) -> Unit = {},
    val onSelectCloser: (Track) -> Unit = {},
    val onChangeCloser: () -> Unit = {},
    val onSourceTab: (SideBSourceTab) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onMoveIntermediate: (Int, Int) -> Unit = { _, _ -> },
    val onRemoveIntermediate: (Int) -> Unit = {},
    val onSwap: (Int) -> Unit = {},
    val onToggleKeep: (Int) -> Unit = {},
    val onRefreshRemaining: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onToggleWhy: (Int) -> Unit = {},
    val onUpdateOptions: (SideBOptions) -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onPlay: () -> Unit = {},
    val onSave: (String) -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SideBSheet(
    state: SideBState,
    playback: Playback,
    listening: Listening,
    libraryTracks: List<Track>,
    actions: SideBActions,
) {
    val opener = state.opener ?: return
    val closer = state.closer
    val activePlan = state.plan
    val activeError = state.error
    val p = O
    val density = LocalDensity.current
    val maxHeight = (LocalWindowInfo.current.containerSize.height / density.density * 0.84f).dp
    var saving by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }
    var tuningOpen by remember { mutableStateOf(false) }
    var pickingStart by remember { mutableStateOf(false) }

    val excludedRec = remember(opener, closer, pickingStart) {
        if (pickingStart) closer?.let(DiscoveryRotation::recording) else DiscoveryRotation.recording(opener)
    }
    val localLibrary = remember(listening.favourites, listening.playlists, libraryTracks, excludedRec) {
        buildList {
            addAll(listening.favourites)
            listening.playlists.forEach { addAll(it.tracks) }
            addAll(libraryTracks)
        }
            .filter { it.hasPlaybackSource() && (excludedRec == null || DiscoveryRotation.recording(it) != excludedRec) && !listening.isHidden(it) }
            .distinctBy { it.provider to it.id }
            .take(120)
    }
    val recentTracks = remember(listening.recent, listening.pauseHistory, excludedRec) {
        if (listening.pauseHistory) emptyList()
        else listening.recent
            .filter { it.hasPlaybackSource() && (excludedRec == null || DiscoveryRotation.recording(it) != excludedRec) && !listening.isHidden(it) }
            .distinctBy { it.provider to it.id }
            .take(80)
    }
    val searchTracks = remember(state.searchResults, excludedRec) {
        state.searchResults
            .filter { it.hasPlaybackSource() && (excludedRec == null || DiscoveryRotation.recording(it) != excludedRec) }
            .distinctBy { it.provider to it.id }
    }

    if (saving && activePlan != null) {
        AlertDialog(
            onDismissRequest = { saving = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            shape = RoundedCornerShape(22.dp),
            title = { Heading("Save Mix Builder", 22) },
            text = {
                OutlinedTextField(
                    value = saveName,
                    onValueChange = { saveName = it.take(60) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Playlist name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.limeInk,
                        unfocusedBorderColor = p.hairlineStrong,
                        focusedLabelColor = p.limeInk,
                        unfocusedLabelColor = p.sub,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                    ),
                )
            },
            confirmButton = {
                val clean = saveName.trim().ifBlank { activePlan.defaultPlaylistName() }
                TextButton(onClick = {
                    actions.onSave(clean)
                    saving = false
                }) {
                    Text("Save", color = p.limeInk, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { saving = false }) {
                    Text("Cancel", color = p.sub)
                }
            },
        )
    }

    ModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .imePadding()
                .padding(horizontal = Gut)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Heading("Mix Builder", 24)
                    Text(
                        when {
                            pickingStart -> "Pick a starting song for your mix."
                            closer == null -> "Pick an ending song and we’ll bridge the two."
                            else -> "Preview and edit before you play or save."
                        },
                        color = p.sub,
                        fontSize = 13.sp,
                    )
                }
                Tool(Glyph.Remove, "Close Mix Builder", tint = p.sub, size = 20.dp, action = actions.onDismiss)
            }

            Spacer(Modifier.height(12.dp))

            EndpointRow(
                label = "Start",
                track = opener,
                trailing = {
                    TextButton(onClick = { pickingStart = !pickingStart }) {
                        Text(if (pickingStart) "Cancel" else "Change", color = p.limeInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                },
            )
            if (closer != null) {
                Spacer(Modifier.height(6.dp))
                EndpointRow(
                    label = "End",
                    track = closer,
                    trailing = {
                        TextButton(onClick = {
                            pickingStart = false
                            actions.onChangeCloser()
                        }) {
                            Text("Change", color = p.limeInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    },
                )
            }

            Spacer(Modifier.height(14.dp))

            if (pickingStart || closer == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SideBSourceTab.entries.forEach { tab ->
                        val active = state.sourceTab == tab
                        Box(
                            Modifier
                                .pressScale(target = 0.96f) { actions.onSourceTab(tab) }
                                .surfacePanel(
                                    SegmentPos.Single,
                                    shape = EdgePill,
                                    fill = if (active) p.lime else p.raised,
                                )
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            Text(
                                tab.label,
                                color = if (active) p.onLime else p.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))

                if (state.sourceTab == SideBSourceTab.Search) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = actions.onSearch,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("Search for a closing song", color = p.sub) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.limeInk,
                            unfocusedBorderColor = p.hairlineStrong,
                            focusedTextColor = p.ink,
                            unfocusedTextColor = p.ink,
                            cursorColor = p.limeInk,
                        ),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Search terms go to YouTube and Spotify.", color = p.sub, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                }

                val list = when (state.sourceTab) {
                    SideBSourceTab.Library -> localLibrary
                    SideBSourceTab.Recent -> recentTracks
                    SideBSourceTab.Search -> searchTracks
                }

                when {
                    state.sourceTab == SideBSourceTab.Search && state.searching -> {
                        Text("Searching…", color = p.sub, fontSize = 13.sp, modifier = Modifier.padding(vertical = 18.dp))
                    }
                    state.sourceTab == SideBSourceTab.Recent && listening.pauseHistory -> {
                        Text(
                            "History is paused. Choose an ending song from Library or Search.",
                            color = p.sub,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 18.dp),
                        )
                    }
                    list.isEmpty() -> {
                        Text(
                            when (state.sourceTab) {
                                SideBSourceTab.Search -> if (state.searchQuery.isBlank()) "Type a song or artist name." else "No playable matches found."
                                SideBSourceTab.Recent -> "No recent playable songs yet."
                                SideBSourceTab.Library -> "No playable songs in your library yet."
                            },
                            color = p.sub,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 18.dp),
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(SegmentGap),
                        ) {
                            itemsIndexed(list, key = { _, t -> "${t.provider}:${t.id}" }) { idx, track ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .pressScale(target = 0.98f) {
                                            if (pickingStart) {
                                                pickingStart = false
                                                actions.onSelectOpener(track)
                                            } else actions.onSelectCloser(track)
                                        }
                                        .surfacePanel(segmentPos(idx, list.size))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Cover(track, Modifier.size(44.dp), shape = RoundedCornerShape(10.dp))
                                    Box(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        TrackTitle(track, false, Modifier.fillMaxWidth())
                                    }
                                    Text("Pick", color = p.limeInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            } else if (activeError != null) {
                Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(activeError, color = p.ink, fontSize = 14.sp)
                        TextButton(onClick = actions.onChangeCloser) {
                            Text("Choose another song", color = p.limeInk, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (state.planning && activePlan == null) {
                Text("Building your mix…", color = p.sub, fontSize = 13.sp, modifier = Modifier.padding(vertical = 20.dp))
            } else if (activePlan != null) {
                val plan = activePlan
                val libraryActions = LocalActions.current
                val durationLabel = when {
                    plan.totalDurationMs <= 0L -> "duration unknown"
                    plan.hasUnknownDuration -> "at least ${clock(plan.totalDurationMs)}"
                    else -> clock(plan.totalDurationMs)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.raised)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(plan.connection.label, color = p.limeInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "${plan.tracks.size} tracks · $durationLabel" +
                            if (plan.acousticMatchCount > 0) " · ${plan.acousticMatchCount} measured" else "",
                        color = p.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { tuningOpen = !tuningOpen }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(if (tuningOpen) "Hide" else "Tune", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (state.enriching) {
                        Text("Checking links…", color = p.sub, fontSize = 12.sp)
                    }
                }
                AnimatedVisibility(visible = tuningOpen) {
                    val opt = state.options
                    Column(Modifier.padding(top = 6.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SideBOptionRow("Length", listOf(null to "10") + SideBDuration.entries.map { it to "${it.minutes}m" }, opt.duration) {
                            actions.onUpdateOptions(opt.copy(duration = it))
                        }
                        SideBOptionRow("Energy", SideBEnergyCurve.entries.map { it to it.label }, opt.energyCurve) {
                            actions.onUpdateOptions(opt.copy(energyCurve = it))
                        }
                        SideBOptionRow("Mix", SideBFamiliarity.entries.map { it to it.label }, opt.familiarity) {
                            actions.onUpdateOptions(opt.copy(familiarity = it))
                        }
                        SideBOptionRow("Source", SideBAvailability.entries.map { it to it.label }, opt.availability) {
                            actions.onUpdateOptions(opt.copy(availability = it))
                        }
                        SideBOptionRow("Language", SideBLanguageScope.entries.map { it to it.label }, opt.language) {
                            actions.onUpdateOptions(opt.copy(language = it))
                        }
                        SideBOptionRow("Flow", SideBDirection.entries.map { it to it.label }, opt.direction) {
                            actions.onUpdateOptions(opt.copy(direction = it))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(plan.note, color = p.sub, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val canRefresh = plan.intermediates.isNotEmpty() && !state.refreshing
                    Box(
                        Modifier
                            .pressScale(enabled = canRefresh, target = 0.96f, onClick = actions.onRefreshRemaining)
                            .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.raised)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            if (state.refreshing) "Refreshing…" else "Refresh remaining",
                            color = if (canRefresh) p.ink else p.sub.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (state.undo != null) {
                        Box(
                            Modifier
                                .pressScale(target = 0.96f, onClick = actions.onUndo)
                                .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.raised)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Undo", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                state.notice?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .surfacePanel(SegmentPos.Single, fill = p.raised)
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(msg, color = p.ink, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (state.undo != null) {
                            TextButton(onClick = actions.onUndo) {
                                Text("Undo", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            Tool(Glyph.Remove, "Dismiss notice", tint = p.sub, size = 16.dp, action = actions.onDismissNotice)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val mids = plan.intermediates
                val motion = LocalMotion.current
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(SegmentGap),
                ) {
                    item(key = "opener-locked") {
                        SideBTrackRow(index = 1, track = plan.opener, badge = "Start", pos = SegmentPos.First)
                    }
                    itemsIndexed(mids, key = { i, t -> "mid:$i:${t.provider}:${t.id}" }) { idx, track ->
                        val recKey = DiscoveryRotation.recording(track)
                        val kept = recKey in state.keptKeys
                        val manual = recKey in state.manualKeys
                        val whyOpen = state.expandedWhyKey == recKey
                        SideBTrackRow(
                            index = idx + 2,
                            track = track,
                            badge = null,
                            pos = SegmentPos.Middle,
                            kept = kept,
                            manual = manual,
                            whyOpen = whyOpen,
                            whyText = plan.reasonFor(track),
                            motion = motion,
                            canMoveUp = idx > 0,
                            canMoveDown = idx < mids.lastIndex,
                            onMoveUp = { actions.onMoveIntermediate(idx, idx - 1) },
                            onMoveDown = { actions.onMoveIntermediate(idx, idx + 1) },
                            onRemove = { actions.onRemoveIntermediate(idx) },
                            onSwap = { actions.onSwap(idx) },
                            onToggleKeep = { actions.onToggleKeep(idx) },
                            onToggleWhy = { actions.onToggleWhy(idx) },
                        )
                    }
                    item(key = "closer-locked") {
                        SideBTrackRow(
                            index = plan.tracks.size,
                            track = plan.closer,
                            badge = "End",
                            pos = SegmentPos.Last,
                        )
                    }
                }

                SideBPlanner.playbackNotice(playback)?.let { notice ->
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single, fill = p.raised).padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(notice, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }

                val mixName = plan.defaultPlaylistName()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DownloadListTool(mixName) { libraryActions.downloadPlaylist(Playlist(mixName, plan.tracks)) }
                    Text(if (mixName in libraryActions.playlistDownloads) "Downloading mix" else "Download mix",
                        color = p.sub, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .pressScale(target = 0.97f) {
                                saveName = listening.uniquePlaylistName(plan.defaultPlaylistName())
                                saving = true
                            }
                            .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.raised)
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Save as playlist", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .pressScale(target = 0.97f, onClick = actions.onPlay)
                            .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.lime)
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Play", color = p.onLime, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun EndpointRow(
    label: String,
    track: Track,
    trailing: (@Composable () -> Unit)?,
) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .surfacePanel(SegmentPos.Single, fill = p.raised)
            .padding(start = 10.dp, end = if (trailing == null) 12.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(track, Modifier.size(40.dp), shape = RoundedCornerShape(9.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(label, color = p.limeInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(track.title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist.name, color = p.sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
private fun SideBTrackRow(
    index: Int,
    track: Track,
    badge: String?,
    pos: SegmentPos,
    kept: Boolean = false,
    manual: Boolean = false,
    whyOpen: Boolean = false,
    whyText: String = "",
    motion: Boolean = true,
    canMoveUp: Boolean = false,
    canMoveDown: Boolean = false,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onSwap: (() -> Unit)? = null,
    onToggleKeep: (() -> Unit)? = null,
    onToggleWhy: (() -> Unit)? = null,
) {
    val p = O
    Column(
        Modifier
            .fillMaxWidth()
            .surfacePanel(pos)
            .padding(start = 10.dp, end = if (badge != null) 12.dp else 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                index.toString().padStart(2, '0'),
                color = if (badge != null || kept) p.limeInk else p.sub,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.width(24.dp),
            )
            Cover(track, Modifier.size(38.dp), shape = RoundedCornerShape(8.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(track.title, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val status = when {
                    kept && manual -> "Kept · moved"
                    kept -> "Kept"
                    manual -> "Moved"
                    else -> null
                }
                val base = if (track.durationMs > 0L) "${track.artist.name} · ${clock(track.durationMs)}" else track.artist.name
                val meta = if (status != null) "$base · $status" else base
                Text(meta, color = if (kept) p.limeInk else p.sub, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (badge != null) {
                Text(badge, color = p.limeInk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            } else {
                if (onMoveUp != null) Tool(Glyph.Up, "Move up", size = 16.dp, enabled = canMoveUp, action = onMoveUp)
                if (onMoveDown != null) Tool(Glyph.Down, "Move down", size = 16.dp, enabled = canMoveDown, action = onMoveDown)
                if (onRemove != null) Tool(Glyph.Remove, "Remove track", tint = p.sub, size = 16.dp, action = onRemove)
            }
        }
        if (badge == null && (onToggleKeep != null || onSwap != null || onToggleWhy != null)) {
            Row(
                Modifier.padding(start = 24.dp, top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onToggleKeep != null) {
                    TextButton(onClick = onToggleKeep, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(
                            if (kept) "Kept" else "Keep",
                            color = if (kept) p.limeInk else p.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (onSwap != null) {
                    TextButton(onClick = onSwap, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("Swap song", color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
                if (onToggleWhy != null) {
                    TextButton(onClick = onToggleWhy, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(
                            if (whyOpen) "Hide why" else "Why this song?",
                            color = p.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
        val showWhy = whyOpen && whyText.isNotBlank()
        if (motion) {
            AnimatedVisibility(visible = showWhy) {
                Text(
                    whyText,
                    color = p.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(start = 32.dp, end = 10.dp, bottom = 4.dp),
                )
            }
        } else if (showWhy) {
            Text(
                whyText,
                color = p.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(start = 32.dp, end = 10.dp, bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun <T> SideBOptionRow(
    label: String,
    choices: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val p = O
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = p.sub, fontSize = 11.sp, modifier = Modifier.width(56.dp))
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(choices) { _, (value, text) ->
                val active = value == selected
                Box(
                    Modifier
                        .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = if (active) p.lime else p.raised)
                        .pressScale(target = 0.96f) { onSelect(value) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text,
                        color = if (active) p.onLime else p.ink,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
