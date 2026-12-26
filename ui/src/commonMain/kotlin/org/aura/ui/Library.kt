package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

@Composable internal fun TrackTitle(track: Track, active: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(
            track.title,
            color = if (active) Lime else Ink,
            maxLines = 1,
            fontWeight = FontWeight.SemiBold,
            overflow = TextOverflow.Ellipsis,
            fontSize = 15.sp,
            lineHeight = 19.sp,
        )
        Label(track.artist.name, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable internal fun SourceCredit(track: Track) {
    val links = LocalUriHandler.current
    val credit = track.credit
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (credit != null) {
            TextButton(
                { runCatching { links.openUri(credit.page) } },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Text(
                    listOfNotNull(track.provider, credit.license).joinToString(" · ") + " ↗",
                    color = Sub,
                    fontSize = 12.sp,
                )
            }
            credit.licenseUrl?.let { url ->
                TextButton(
                    { runCatching { links.openUri(url) } },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text("Licence", color = Lime, fontSize = 12.sp)
                }
            }
        } else {
            Badge(track.provider, Sub, Raised)
        }
    }
}

@Composable internal fun TrackRow(
    track: Track,
    active: Boolean,
    play: () -> Unit,
    playlist: String? = null,
    remove: (() -> Unit)? = null,
) {
    val actions = LocalActions.current
    val playable = track.availability != Availability.MetadataOnly
    val rowClick: () -> Unit = if (playable) play else ({ actions.options(track, playlist) })
    Row(
        Modifier
            .padding(bottom = 6.dp)
            .fillMaxWidth()
            .clip(Edge)
            .background(if (active) Raised else Panel)
            .border(1.dp, if (active) Lime.copy(alpha = 0.28f) else Hairline, Edge)
            .clickable(onClickLabel = if (playable) "Play ${track.title}" else "Details for ${track.title}", onClick = rowClick)
            .padding(start = 9.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Cover(track, Modifier.size(50.dp))
            if (active) Box(
                Modifier.size(50.dp).background(Night.copy(alpha = 0.68f), Edge),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(Glyph.Bars, "Current track", Lime, 22.dp)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 11.dp)) {
            TrackTitle(track, active, Modifier.fillMaxWidth())
            if (!playable) {
                Spacer(Modifier.height(3.dp))
                Badge("Metadata only", Sub, Raised)
            } else if (track.credit != null) {
                Text(
                    listOfNotNull(track.provider, track.credit?.license).joinToString(" · "),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = Sub.copy(alpha = 0.8f),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        if (track.durationMs > 0) Label(clock(track.durationMs), Sub, Modifier.padding(end = 2.dp), tabular = true)
        if (remove != null) Tool(Glyph.Remove, "Remove ${track.title} from queue", Sub, 19.dp, action = remove)
        else Tool(Glyph.More, "Options for ${track.title}", Sub, 20.dp) { actions.options(track, playlist) }
    }
}

@Composable internal fun Favourite(track: Track) {
    val actions = LocalActions.current
    val liked = actions.saved.favourite(track)
    Tool(
        if (liked) Glyph.Saved else Glyph.Heart,
        if (liked) "Remove favourite" else "Add favourite",
        if (liked) Lime else Ink,
        22.dp,
    ) { actions.change { it.toggle(track) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TrackOptions(
    track: Track,
    origin: String?,
    state: Playback,
    forget: (Track) -> Unit,
    close: () -> Unit,
) {
    val a = LocalActions.current
    var choosing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val playable = track.availability != Availability.MetadataOnly
    fun save(title: String) {
        a.change { it.save(title, track) }
        close()
    }
    ModalBottomSheet(
        close,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        containerColor = Raised,
        contentColor = Ink,
        dragHandle = {
            Box(
                Modifier.padding(top = 10.dp, bottom = 6.dp).size(36.dp, 4.dp)
                    .background(Sub.copy(alpha = 0.35f), EdgeSmall)
            )
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Gut)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Cover(track, Modifier.size(56.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    TrackTitle(track, false, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    SourceCredit(track)
                }
                if (playable) Favourite(track)
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
            Spacer(Modifier.height(10.dp))
            if (choosing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tool(Glyph.Back, "Back", size = 20.dp) { choosing = false }
                    Heading("Add to playlist", 21)
                }
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        name,
                        { name = it.take(60) },
                        Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("New playlist") },
                        shape = Edge,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Lime,
                            unfocusedBorderColor = HairlineStrong,
                            focusedLabelColor = Lime,
                            unfocusedLabelColor = Sub,
                            focusedTextColor = Ink,
                            unfocusedTextColor = Ink,
                            cursorColor = Lime,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    val valid = name.isNotBlank() && a.saved.playlists.none { it.name == name.trim() }
                    TextButton({ save(name.trim()) }, enabled = valid) {
                        Text("Create", color = if (valid) Lime else Sub.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
                    }
                }
                a.saved.playlists.forEach { list ->
                    val added = list.tracks.any(track::sameAs)
                    DropdownMenuItem(
                        { Text(list.name, color = if (added) Sub else Ink) },
                        { save(list.name) },
                        enabled = !added,
                        leadingIcon = { Symbol(Glyph.Library, tint = Sub, size = 19.dp) },
                        trailingIcon = { if (added) Symbol(Glyph.Check, "Already added", Lime, 18.dp) },
                    )
                }
            } else {
                if (playable) {
                    DropdownMenuItem(
                        { Text("Add to queue", color = Ink) },
                        { a.engine.append(track); close() },
                        leadingIcon = { Symbol(Glyph.Queue, size = 20.dp) },
                    )
                    DropdownMenuItem(
                        { Text("Add to playlist", color = Ink) },
                        { choosing = true },
                        leadingIcon = { Symbol(Glyph.Add, size = 20.dp) },
                    )
                } else {
                    Text(
                        "This listing provides metadata only and cannot be played directly.",
                        color = Sub,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                if (origin != null) {
                    DropdownMenuItem(
                        { Text("Remove from playlist", color = Ink) },
                        { a.change { it.remove(track, origin) }; close() },
                        leadingIcon = { Symbol(Glyph.Remove, size = 20.dp) },
                    )
                }
                if (track.provider == "Device") {
                    val queued = state.queue.any(track::sameAs)
                    DropdownMenuItem(
                        { Text(if (queued) "Remove from queue first" else "Remove from library", color = if (queued) Sub else Ink) },
                        { forget(track); close() },
                        enabled = !queued,
                        leadingIcon = { Symbol(Glyph.Folder, tint = if (queued) Sub else Ink, size = 20.dp) },
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable internal fun Library(page: Page, state: Playback, add: () -> Unit, more: () -> Unit) {
    val a = LocalActions.current
    var section by rememberSaveable { mutableStateOf("Local") }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val list = a.saved.playlists.find { it.name == opened }
    var confirm by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    BackHandler(list != null) { opened = null }
    if (confirm && list != null) {
        AlertDialog(
            { confirm = false },
            containerColor = Raised,
            titleContentColor = Ink,
            textContentColor = Sub,
            title = { Heading("Delete playlist?", 22) },
            text = { Text("Your audio files will stay on this device.") },
            shape = Edge,
            confirmButton = {
                TextButton({
                    a.change { it.copy(playlists = it.playlists.filterNot { p -> p.name == list.name }) }
                    confirm = false
                    opened = null
                }) { Text("Delete", color = Lime, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel", color = Sub) } },
        )
    }
    if (creating) {
        val trimmed = newName.trim()
        val valid = trimmed.isNotEmpty() && a.saved.playlists.none { it.name == trimmed }
        AlertDialog(
            { creating = false; newName = "" },
            containerColor = Raised,
            titleContentColor = Ink,
            textContentColor = Sub,
            title = { Heading("New playlist", 22) },
            text = {
                OutlinedTextField(
                    newName,
                    { newName = it.take(60) },
                    singleLine = true,
                    shape = Edge,
                    placeholder = { Text("Playlist name", color = Sub) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Lime,
                        unfocusedBorderColor = HairlineStrong,
                        focusedTextColor = Ink,
                        unfocusedTextColor = Ink,
                        cursorColor = Lime,
                    ),
                )
            },
            shape = Edge,
            confirmButton = {
                TextButton({
                    a.change { it.copy(playlists = it.playlists + Playlist(trimmed, emptyList())) }
                    creating = false
                    newName = ""
                }, enabled = valid) { Text("Create", color = if (valid) Lime else Sub.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ creating = false; newName = "" }) { Text("Cancel", color = Sub) } },
        )
    }
    val tracks = list?.tracks ?: when (section) {
        "Favourites" -> a.saved.favourites
        "Recent" -> a.saved.recent
        else -> page.tracks
    }
    key(section, opened) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Gut, end = Gut, top = 12.dp, bottom = 22.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (list != null) Tool(Glyph.Back, "All playlists") { opened = null }
                    Column(Modifier.weight(1f)) {
                        Heading(list?.name ?: "Library", if (list != null) 24 else 27)
                        if (list != null) Label(plural(list.tracks.size, "track"), tabular = true)
                    }
                    when {
                        list != null -> {
                            if (list.tracks.isNotEmpty()) {
                                TextButton({ a.engine.play(list, list.tracks.first()) }) {
                                    Text("Play", color = Lime, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            TextButton({ confirm = true }) { Text("Delete", color = Sub) }
                        }
                        section == "Local" -> TextButton(add, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Symbol(Glyph.Add, tint = Lime, size = 18.dp)
                            Text(" Add", color = Lime, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        section == "Playlists" -> TextButton({ creating = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Symbol(Glyph.Add, tint = Lime, size = 18.dp)
                            Text(" New", color = Lime, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        else -> Label(plural(tracks.size, "track"), Sub, tabular = true)
                    }
                }
                if (list == null) {
                    Spacer(Modifier.height(6.dp))
                    Choices(listOf("Local", "Favourites", "Playlists", "Recent"), section) { section = it }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (section == "Playlists" && list == null) {
                if (a.saved.playlists.isEmpty()) item {
                    Empty(
                        Glyph.Library,
                        "Your first playlist",
                        "Create a playlist here or from any song’s menu.",
                        "New playlist",
                    ) { creating = true }
                }
                items(a.saved.playlists, key = { it.name }) { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(Edge)
                            .background(Panel)
                            .border(1.dp, Hairline, Edge)
                            .clickable { opened = p.name }
                            .padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Sleeve(p.tracks.firstOrNull()?.artwork, p.name, Modifier.size(54.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.name, color = Ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Label(plural(p.tracks.size, "track"), Sub, Modifier.padding(top = 2.dp), tabular = true)
                        }
                        Symbol(Glyph.Right, tint = Sub, size = 18.dp)
                    }
                }
            } else {
                if (tracks.isEmpty()) item {
                    when {
                        list != null -> Empty(Glyph.Library, "Empty playlist", "Add songs from their track menus.")
                        section == "Local" -> Empty(Glyph.Folder, "Your music lives here", "Import audio files stored on this device.", "Add audio", add)
                        section == "Favourites" -> Empty(Glyph.Heart, "No favourites yet", "Tap the heart on a song to save it here.")
                        else -> Empty(Glyph.History, "No listening history", "Tracks you play will appear here.")
                    }
                }
                items(tracks, key = { it.provider + ":" + it.id }) { t ->
                    TrackRow(t, t.sameAs(state.current), { a.engine.play(Playlist(list?.name ?: section, tracks), t) }, list?.name)
                }
                if (section == "Local" && page.next != null) item {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        TextButton(more) { Text("Load more", color = Lime, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

@Composable internal fun Queue(state: Playback, engine: AudioEngine) {
    LazyColumn(contentPadding = PaddingValues(start = Gut, end = Gut, top = 12.dp, bottom = 22.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading("Queue", 27, Modifier.weight(1f))
                if (state.queue.isNotEmpty()) Label("${state.index + 1} / ${state.queue.size}", Sub, tabular = true)
            }
            Spacer(Modifier.height(14.dp))
            if (state.queue.isEmpty()) Empty(Glyph.Queue, "Nothing queued", "Play a song or add one from its menu.")
        }
        itemsIndexed(state.queue) { i, t ->
            if (i == state.index) {
                Spacer(Modifier.height(4.dp))
                Caption("Now playing", Lime)
                Spacer(Modifier.height(8.dp))
            } else if (i == state.index + 1) {
                Spacer(Modifier.height(10.dp))
                Caption("Up next")
                Spacer(Modifier.height(8.dp))
            }
            TrackRow(t, i == state.index, { engine.jump(i) }, remove = { engine.remove(i) })
        }
    }
}

@Composable internal fun Settings(motion: Boolean, back: () -> Unit) {
    val a = LocalActions.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Gut, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Glyph.Back, "Back", action = back)
            Heading("Settings", 26)
        }
        Section("Appearance")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(Edge)
                .background(Panel)
                .border(1.dp, Hairline, Edge)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Pixel snowfall", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(
                    if (motion) "Gentle motion behind the music." else "Paused by battery saver or system motion settings.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = Sub,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Switch(
                a.saved.snow,
                { value -> a.change { it.copy(snow = value) } },
                Modifier.semantics { contentDescription = "Pixel snowfall" },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Night,
                    checkedTrackColor = Lime,
                    checkedBorderColor = Lime,
                    uncheckedThumbColor = Sub,
                    uncheckedTrackColor = Raised,
                    uncheckedBorderColor = Sub.copy(alpha = 0.45f),
                ),
            )
        }
        Section("Listening history")
        Row(
            Modifier
                .fillMaxWidth()
                .clip(Edge)
                .background(Panel)
                .border(1.dp, Hairline, Edge)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Recent tracks", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(
                    if (a.saved.recent.isEmpty()) "No tracks saved on this device."
                    else "${plural(a.saved.recent.size, "track")} of 20 kept locally.",
                    color = Sub,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(
                { a.change { it.copy(recent = emptyList()) } },
                enabled = a.saved.recent.isNotEmpty(),
            ) {
                Text(
                    "Clear",
                    color = if (a.saved.recent.isNotEmpty()) Lime else Sub.copy(alpha = 0.38f),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        Spacer(Modifier.height(22.dp))
        Brand()
        Heading("Fall under the sound.", 21, Modifier.padding(top = 10.dp, bottom = 6.dp))
        Label("Free and open-source  ·  Pixelify Sans & Outfit")
        Spacer(Modifier.height(10.dp))
        Text(
            "Local files stay on your device. Online discovery uses YouTube, Spotify metadata (via YouTube playback), and LRCLIB synced lyrics.",
            color = Sub.copy(alpha = 0.85f),
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(18.dp))
    }
}
