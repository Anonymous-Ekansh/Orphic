package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*

private fun clock(ms: Long) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"

@Composable
internal fun TrackTitle(track: Track, active: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(track.title, color = if (active) Violet else Ink, maxLines = 1,
            fontWeight = FontWeight.SemiBold, overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
        Text(track.artist.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Sub, fontSize = 13.sp)
    }
}

@Composable
private fun Toggle(state: Playback, engine: AudioEngine, large: Boolean) {
    val icon = if (state.playing) Glyph.Pause else Glyph.Play
    val label = if (state.playing) "Pause" else "Play"
    if (large) FilledIconButton(engine::toggle, Modifier.size(74.dp)) {
        Symbol(icon, label, Night, 34.dp)
    } else IconButton(engine::toggle) { Symbol(icon, label, Ink, 28.dp) }
}

@Composable
internal fun MiniPlayer(state: Playback, engine: AudioEngine, expand: () -> Unit) {
    val track = state.current ?: return
    Column(Modifier.padding(horizontal = 12.dp).clip(RoundedCornerShape(17.dp))
        .background(Panel).clickable(onClick = expand)) {
        Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track, Modifier.size(46.dp))
            TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 12.dp))
            Toggle(state, engine, false)
            if (state.index < state.queue.lastIndex) IconButton({ engine.jump(state.index + 1) }) {
                Symbol(Glyph.Next, "Next")
            }
        }
        if (state.buffering) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        else if (state.duration > 0) LinearProgressIndicator(
            progress = { state.elapsed.toFloat() / state.duration },
            modifier = Modifier.fillMaxWidth().height(2.dp))
    }
}

@Composable
internal fun NowPlaying(
    state: Playback,
    engine: AudioEngine,
    collapse: () -> Unit,
    queue: () -> Unit,
    lyrics: Lyrics?,
    lyricsLoading: Boolean,
    related: List<Track>,
) {
    val track = state.current ?: return
    var showLyrics by remember(track.provider, track.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton(collapse) { Symbol(Glyph.Down, "Collapse") }
            Label("NOW PLAYING", Violet)
            IconButton(queue) { Symbol(Glyph.Queue, "Show queue") }
        }
        Cover(track, Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f), 24.dp)
        Spacer(Modifier.height(24.dp))
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
            SourceCredit(track, expanded = true)
            Spacer(Modifier.height(6.dp))
            Heading(track.title, 24)
            Text(track.artist.name, color = Sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
            track.album?.let { Text(it.title, color = Sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Spacer(Modifier.height(12.dp))
            var drag by remember(track.id) { mutableStateOf<Float?>(null) }
            val time = drag ?: state.elapsed.toFloat()
            Slider(time.coerceIn(0f, state.duration.toFloat()), { drag = it },
                enabled = state.seekable && state.duration > 0,
                valueRange = 0f..state.duration.coerceAtLeast(1).toFloat(),
                onValueChangeFinished = { drag?.let { engine.seek(it.toLong()) }; drag = null })
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Label(clock(time.toLong()))
                if (state.buffering) Label("Buffering…", Violet)
                Label(if (state.duration == 0L) "–:––" else clock(state.duration))
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                IconButton({ if (state.elapsed > 3000 || state.index == 0) engine.seek(0) else engine.jump(state.index - 1) }) {
                    Symbol(Glyph.Previous, "Previous or restart", size = 30.dp)
                }
                Toggle(state, engine, true)
                val next = state.index < state.queue.lastIndex
                IconButton({ engine.jump(state.index + 1) }, enabled = next) {
                    Symbol(Glyph.Next, "Next", if (next) Ink else Sub.copy(alpha = .35f), 30.dp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Text(
                    "Shuffle", fontSize = 12.sp, color = if (state.shuffle) Violet else Sub,
                    modifier = Modifier.clickable { engine.shuffle() }.padding(8.dp),
                )
                val repeatLabel = when (state.repeat) {
                    Repeat.Off -> "Repeat off"
                    Repeat.All -> "Repeat all"
                    Repeat.One -> "Repeat one"
                }
                Text(
                    repeatLabel, fontSize = 12.sp, color = if (state.repeat == Repeat.Off) Sub else Violet,
                    modifier = Modifier.clickable { engine.repeat() }.padding(8.dp),
                )
                Text(
                    if (showLyrics) "Hide lyrics" else "Lyrics", fontSize = 12.sp,
                    color = if (showLyrics) Violet else Ink,
                    modifier = Modifier.clickable { showLyrics = !showLyrics }.padding(8.dp),
                )
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (showLyrics) {
                LyricsPanel(lyrics, lyricsLoading, state.elapsed, Modifier.fillMaxWidth().padding(bottom = 12.dp))
            }
            if (related.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Label("MORE LIKE THIS", Violet)
                Spacer(Modifier.height(4.dp))
                val playlist = Playlist("More like this", related)
                related.take(5).forEach { item ->
                    TrackRow(item, state.current?.id == item.id && state.current?.provider == item.provider,
                        { engine.play(playlist, item) }) {
                        IconButton({ engine.append(item) }) { Symbol(Glyph.Add, "Add to queue", Sub) }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun LyricsPanel(lyrics: Lyrics?, loading: Boolean, elapsed: Long, modifier: Modifier) {
    Column(modifier) {
        when {
            lyrics != null && lyrics.synced && lyrics.lines.any { it.timeMs != null } -> {
                val list = rememberLazyListState()
                val current = remember(lyrics, elapsed) {
                    lyrics.lines.indexOfLast { it.timeMs?.let { time -> time <= elapsed } == true }.coerceAtLeast(0)
                }
                LaunchedEffect(lyrics, current) {
                    if (lyrics.lines.isNotEmpty()) list.animateScrollToItem(current)
                }
                LazyColumn(state = list, modifier = Modifier.fillMaxWidth().height(210.dp)) {
                    itemsIndexed(lyrics.lines) { index, line ->
                        val active = index == current
                        Text(
                            line.text, color = if (active) Violet else Sub, fontSize = 15.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        )
                    }
                }
            }
            lyrics != null -> Column(
                Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())
            ) {
                lyrics.lines.forEach {
                    Text(it.text, color = Sub, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp))
                }
            }
            loading -> Text("Looking for lyrics…", color = Sub, fontSize = 13.sp)
            else -> Text("No lyrics found for this track.", color = Sub, fontSize = 13.sp)
        }
    }
}
