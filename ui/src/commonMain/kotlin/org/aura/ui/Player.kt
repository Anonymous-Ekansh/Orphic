package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

@Composable private fun Toggle(state: Playback, engine: AudioEngine, large: Boolean) {
    val icon = if (state.playing) Glyph.Pause else Glyph.Play
    val label = if (state.playing) "Pause" else "Play"
    if (large) {
        Box(
            Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Lime)
                .clickable(role = Role.Button, onClick = engine::toggle),
            contentAlignment = Alignment.Center,
        ) {
            Symbol(icon, label, Night, 28.dp)
        }
    } else {
        Tool(icon, label, Lime, 24.dp, action = engine::toggle)
    }
}

@Composable internal fun MiniPlayer(state: Playback, engine: AudioEngine, expand: () -> Unit) {
    val track = state.current ?: return
    val hasNext = state.index < state.queue.lastIndex
    Column(
        Modifier
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(Edge)
            .background(Panel)
            .border(1.dp, HairlineStrong, Edge)
            .clickable(onClickLabel = "Expand player", onClick = expand)
    ) {
        Row(Modifier.padding(start = 8.dp, end = 2.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(track, Modifier.size(42.dp))
            TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 11.dp))
            Toggle(state, engine, false)
            if (hasNext) Tool(Glyph.Next, "Next", Ink, 20.dp) { engine.jump(state.index + 1) }
        }
        if (state.buffering) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(2.dp),
                color = Lime,
                trackColor = Raised,
            )
        } else if (state.duration > 0) {
            Box(Modifier.fillMaxWidth().height(2.dp).background(Raised)) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth((state.elapsed.toFloat() / state.duration).coerceIn(0f, 1f))
                        .background(Lime)
                )
            }
        }
    }
}

@Composable
private fun OrphicSeekBar(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    onPreview: (Long?) -> Unit,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    val currentFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .semantics {
                contentDescription = "Seek position"
                progressBarRangeInfo = ProgressBarRangeInfo(currentFraction, 0f..1f)
                if (enabled) {
                    setProgress { target ->
                        onSeek((target.coerceIn(0f, 1f) * safeDuration).toLong())
                        true
                    }
                }
            }
            .then(
                if (enabled && durationMs > 0) {
                    Modifier
                        .pointerInput(durationMs) {
                            detectTapGestures { offset ->
                                val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                onSeek((f * durationMs).toLong())
                            }
                        }
                        .pointerInput(durationMs) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onPreview((f * durationMs).toLong())
                                },
                                onDragEnd = {
                                    dragging = false
                                    onPreview(null)
                                },
                                onDragCancel = {
                                    dragging = false
                                    onPreview(null)
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    onPreview((f * durationMs).toLong())
                                },
                            )
                        }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val trackH = 4.dp.toPx()
            val trackY = (size.height - trackH) / 2f
            val thumbSize = if (dragging) 15.dp.toPx() else 12.dp.toPx()
            val usableW = (size.width - thumbSize).coerceAtLeast(1f)
            val thumbX = usableW * currentFraction
            drawRoundRect(
                Raised,
                Offset(0f, trackY),
                Size(size.width, trackH),
                CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
            val fillW = (thumbX + thumbSize / 2f).coerceIn(0f, size.width)
            drawRoundRect(
                if (enabled) Lime else Sub.copy(alpha = 0.5f),
                Offset(0f, trackY),
                Size(fillW, trackH),
                CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            )
            if (durationMs > 0) {
                drawRoundRect(
                    if (enabled) Lime else Sub,
                    Offset(thumbX, (size.height - thumbSize) / 2f),
                    Size(thumbSize, thumbSize),
                    CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                )
            }
        }
    }
}

@Composable internal fun NowPlaying(
    state: Playback, engine: AudioEngine, collapse: () -> Unit, queue: () -> Unit,
    lyrics: Lyrics?, lyricsLoading: Boolean, related: List<Track>,
) {
    val track = state.current ?: return
    val actions = LocalActions.current
    val fontScale = LocalDensity.current.fontScale
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var previewMs by remember(track.id, track.provider) { mutableStateOf<Long?>(null) }
    val displayTime = previewMs ?: state.elapsed

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Reserve generous room for top bar, metadata, seekbar, transport, and Lyrics/Queue row on compact screens.
        val reserved = (348f + (if (track.album != null) 18f else 0f) + (if (state.error != null) 54f else 0f) + (fontScale - 1f).coerceAtLeast(0f) * 85f).dp
        val coverSize = (maxHeight - reserved).coerceIn(136.dp, 396.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                Arrangement.SpaceBetween,
                Alignment.CenterVertically,
            ) {
                Tool(Glyph.Down, "Collapse", action = collapse)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Heading("Now playing", 20)
                }
                Tool(Glyph.More, "Track options") { actions.options(track, null) }
            }
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (showLyrics) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(coverSize.coerceAtLeast(220.dp))
                            .clip(Edge)
                            .background(Panel)
                            .border(1.dp, HairlineStrong, Edge)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LyricsPanel(lyrics, lyricsLoading, state.elapsed, Modifier.fillMaxSize()) { seekMs ->
                            if (state.seekable && state.duration > 0) engine.seek(seekMs)
                        }
                    }
                } else {
                    Box(
                        Modifier
                            .size(coverSize)
                            .background(
                                Brush.radialGradient(
                                    0f to Lime.copy(alpha = 0.06f),
                                    0.72f to Color.Transparent,
                                )
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Cover(track, Modifier.fillMaxSize())
                    }
                }
            }
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(
                            track.title,
                            color = Ink,
                            fontSize = 21.sp,
                            lineHeight = 25.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            track.artist.name,
                            color = Sub,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                        track.album?.let { Label(it.title, Sub.copy(alpha = 0.8f), Modifier.padding(top = 1.dp)) }
                    }
                    Favourite(track)
                }
                Spacer(Modifier.height(6.dp))
                OrphicSeekBar(
                    positionMs = displayTime,
                    durationMs = state.duration,
                    enabled = state.seekable && state.duration > 0,
                    onSeek = { engine.seek(it) },
                    onPreview = { target ->
                        if (target == null && previewMs != null) {
                            engine.seek(previewMs!!)
                        }
                        previewMs = target
                    },
                )
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Label(clock(displayTime), Sub, tabular = true)
                    if (state.buffering) Caption("Buffering…", Lime)
                    Label(if (state.duration == 0L) "–:––" else clock(state.duration), Sub, tabular = true)
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Tool(
                        Glyph.Shuffle,
                        if (state.shuffle) "Disable shuffle" else "Enable shuffle",
                        if (state.shuffle) Lime else Sub,
                        21.dp,
                        action = engine::shuffle,
                    )
                    Tool(Glyph.Previous, "Previous or restart", Ink, 27.dp) {
                        if (state.elapsed > 3000 || state.index == 0) engine.seek(0) else engine.jump(state.index - 1)
                    }
                    Toggle(state, engine, true)
                    val next = state.index < state.queue.lastIndex
                    Tool(Glyph.Next, "Next", Ink, 27.dp, enabled = next) { engine.jump(state.index + 1) }
                    Box(contentAlignment = Alignment.Center) {
                        Tool(
                            Glyph.Repeat,
                            "Repeat ${state.repeat.name}",
                            if (state.repeat == Repeat.Off) Sub else Lime,
                            21.dp,
                            action = engine::repeat,
                        )
                        if (state.repeat == Repeat.One) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = (-6).dp, y = 7.dp)
                                    .size(13.dp)
                                    .background(Lime, EdgeSmall),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("1", fontSize = 8.sp, lineHeight = 8.sp, color = Night, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                state.error?.let {
                    Spacer(Modifier.height(4.dp))
                    Notice(it, "Retry", engine::toggle)
                    Spacer(Modifier.height(4.dp))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        { showLyrics = !showLyrics },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Symbol(Glyph.Lyrics, tint = if (showLyrics) Lime else Ink, size = 18.dp)
                        Text(
                            if (showLyrics) "  Artwork" else "  Lyrics",
                            color = if (showLyrics) Lime else Ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(queue, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        Symbol(Glyph.Queue, tint = Ink, size = 18.dp)
                        Text("  Queue", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SourceCredit(track)
                }
                if (related.isNotEmpty()) {
                    Section("More like this")
                    related.take(5).forEach { t ->
                        TrackRow(t, t.sameAs(track), { engine.play(Playlist("More like this", related), t) })
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun LyricsPanel(
    lyrics: Lyrics?,
    loading: Boolean,
    elapsed: Long,
    modifier: Modifier,
    onSeekLine: (Long) -> Unit,
) {
    Column(modifier) {
        when {
            lyrics != null && lyrics.synced && lyrics.lines.any { it.timeMs != null } -> {
                val list = rememberLazyListState()
                val current = remember(lyrics, elapsed) {
                    lyrics.lines.indexOfLast { it.timeMs?.let { time -> time <= elapsed } == true }.coerceAtLeast(0)
                }
                LaunchedEffect(lyrics, current) {
                    if (lyrics.lines.isNotEmpty()) list.animateScrollToItem((current - 1).coerceAtLeast(0))
                }
                LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(lyrics.lines) { index, line ->
                        val active = index == current
                        val time = line.timeMs
                        Text(
                            line.text,
                            color = if (active) Lime else Sub.copy(alpha = if (kotlin.math.abs(index - current) <= 1) 0.85f else 0.45f),
                            fontSize = if (active) 17.sp else 15.sp,
                            lineHeight = 23.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(EdgeSmall)
                                .then(if (time != null) Modifier.clickable { onSeekLine(time) } else Modifier)
                                .padding(vertical = 5.dp, horizontal = 4.dp),
                        )
                    }
                }
            }
            lyrics != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                lyrics.lines.forEach {
                    Text(it.text, color = Ink.copy(alpha = 0.86f), fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            loading -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Lyrics, tint = Lime, size = 24.dp)
                Label("Looking for lyrics…", Sub, Modifier.padding(top = 8.dp))
            }
            else -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Lyrics, tint = Sub.copy(alpha = 0.55f), size = 24.dp)
                Text("No lyrics found for this track.", color = Sub, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
