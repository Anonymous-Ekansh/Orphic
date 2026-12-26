package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.aura.core.*
import org.aura.resources.*
import org.jetbrains.compose.resources.Font

private enum class Tab(val icon: Glyph) { Discover(Glyph.Discover), Library(Glyph.Library), Queue(Glyph.Queue) }

@Composable
fun Aura(
    feed: Feed,
    sources: List<String>,
    selectSource: (String?) -> Unit,
    selectFilter: (SearchFilter) -> Unit,
    search: (String) -> Unit,
    moreResults: () -> Unit,
    openCollection: (MusicCollection) -> Unit,
    closeCollection: () -> Unit,
    library: Page,
    state: Playback,
    engine: AudioEngine,
    expanded: Boolean,
    expand: (Boolean) -> Unit,
    add: () -> Unit,
    forget: (Track) -> Unit,
    more: () -> Unit,
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    related: List<Track>,
    message: String?,
    dismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Discover) }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(
                fontFamily = FontFamily(Font(Res.font.inter_regular))
            )) {
                Column(Modifier.safeDrawingPadding().imePadding()) {
                    if (expanded && state.current != null) {
                        NowPlaying(state, engine, { expand(false) }, { tab = Tab.Queue; expand(false) },
                            lyrics, lyricsLoading, related)
                    } else {
                        Box(Modifier.weight(1f)) {
                            when (tab) {
                                Tab.Discover -> Discover(
                                    feed, sources, selectSource, selectFilter, search, moreResults,
                                    openCollection, closeCollection, state, engine,
                                )
                                Tab.Library -> Library(library, engine, state, add, forget, more)
                                Tab.Queue -> Queue(state, engine)
                            }
                        }
                        val notice = message ?: state.error
                        if (notice != null) Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(notice, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                            if (message != null) TextButton(dismiss) { Text("OK") }
                            else TextButton(engine::toggle) { Text("Retry") }
                        }
                        MiniPlayer(state, engine) { expand(true) }
                        NavigationBar(containerColor = Night, windowInsets = WindowInsets(0)) {
                            Tab.entries.forEach { item ->
                                NavigationBarItem(tab == item, { tab = item }, {
                                    Symbol(item.icon, item.name, if (tab == item) Violet else Sub)
                                }, label = { Text(item.name) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Library(page: Page, engine: AudioEngine, state: Playback, add: () -> Unit,
                    forget: (Track) -> Unit, more: () -> Unit) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
        item {
            Label("AURA   /   ON THIS DEVICE", Violet)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading("Library")
                Button(add) { Text("Add audio") }
            }
        }
        if (page.tracks.isEmpty()) item {
            Spacer(Modifier.height(32.dp))
            Heading("Bring your music", 22)
            Text("Choose audio files to listen here. Your originals stay where they are.", color = Sub)
        }
        items(page.tracks) { track ->
            var menu by remember(track.id) { mutableStateOf(false) }
            TrackRow(track, state.current?.id == track.id && state.current?.provider == track.provider,
                { engine.play(Playlist("Library", page.tracks), track) }) {
                Box {
                    IconButton({ menu = true }) { Text("•••") }
                    DropdownMenu(menu, { menu = false }) {
                        if (track.availability != Availability.MetadataOnly) DropdownMenuItem(
                            { Text("Add to queue") }, { engine.append(track); menu = false })
                        DropdownMenuItem({ Text("Remove from library") }, {
                            menu = false
                            forget(track)
                        }, enabled = state.queue.none { it.id == track.id })
                    }
                }
            }
        }
        if (page.next != null) item { TextButton(more) { Text("Load more") } }
    }
}

@Composable
private fun Queue(state: Playback, engine: AudioEngine) {
    LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
        item {
            Label("AURA   /   ${state.queue.size} TRACKS", Violet)
            Heading("Queue", modifier = Modifier.padding(vertical = 12.dp))
            if (state.queue.isEmpty()) Text("Play a track or add one to your queue.", color = Sub)
        }
        itemsIndexed(state.queue) { i, track ->
            TrackRow(track, i == state.index, { engine.jump(i) }) {
                IconButton({ engine.remove(i) }) { Symbol(Glyph.Remove, "Remove from queue", Sub) }
            }
        }
    }
}

@Composable
internal fun TrackRow(track: Track, active: Boolean, play: () -> Unit, action: @Composable () -> Unit) {
    val playable = track.availability != Availability.MetadataOnly
    Row(Modifier.fillMaxWidth().clickable(enabled = playable, onClick = play).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(track, Modifier.size(54.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            TrackTitle(track, active, Modifier.fillMaxWidth())
            SourceCredit(track)
            if (!playable) Label("Metadata only", MaterialTheme.colorScheme.error)
        }
        action()
    }
}
