package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.blur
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
import kotlin.math.abs

@Composable internal fun MiniPlayer(state: Playback, engine: AudioEngine, expand: () -> Unit) {
    val p = O
    val track = state.current ?: return
    val motion = LocalMotion.current
    val hasPrev = state.index > 0
    val hasNext = state.index < state.queue.lastIndex
    val density = LocalDensity.current
    val swipeThreshold = with(density) { 56.dp.toPx() }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .graphicsLayer {
                if (motion) {
                    translationX = dragX.coerceIn(-swipeThreshold * 1.4f, swipeThreshold * 1.4f) * 0.45f
                    translationY = dragY.coerceIn(-swipeThreshold * 1.2f, 0f) * 0.28f
                }
            }
            .pointerInput(state.index, state.queue.size) {
                detectDragGestures(
                    onDragStart = { dragX = 0f; dragY = 0f },
                    onDragCancel = { dragX = 0f; dragY = 0f },
                    onDragEnd = {
                        when {
                            dragY < -swipeThreshold && abs(dragY) > abs(dragX) -> expand()
                            dragX < -swipeThreshold && hasNext -> engine.jump(state.index + 1)
                            dragX > swipeThreshold && hasPrev -> engine.jump(state.index - 1)
                        }
                        dragX = 0f
                        dragY = 0f
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragX += amount.x
                        dragY += amount.y
                    },
                )
            }
            .pressScale(target = 0.98f, onClickLabel = "Expand player", onClick = expand)
            .floatingGlass(RoundedCornerShape(20.dp), elevation = if (p.dark) 12.dp else 6.dp),
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = if (hasNext) 2.dp else 8.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(track, Modifier.size(44.dp), shape = RoundedCornerShape(12.dp))
            TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 11.dp))
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(p.lime)
                    .clickable(role = Role.Button, onClick = engine::toggle),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(if (state.playing) Glyph.Pause else Glyph.Play, if (state.playing) "Pause" else "Play", p.onLime, 20.dp)
            }
            if (hasNext) Tool(Glyph.Next, "Next", p.ink, 20.dp) { engine.jump(state.index + 1) }
        }
        if (state.buffering) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(2.5.dp),
                color = p.limeInk,
                trackColor = p.raised,
            )
        } else if (state.duration > 0) {
            Box(Modifier.fillMaxWidth().height(2.5.dp).background(p.hairline)) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth((state.elapsed.toFloat() / state.duration).coerceIn(0f, 1f))
                        .background(p.limeInk)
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
    val p = O
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    val currentFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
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
                                onDragEnd = { dragging = false; onPreview(null) },
                                onDragCancel = { dragging = false; onPreview(null) },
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
            val trackH = if (dragging) 6.dp.toPx() else 4.5.dp.toPx()
            val trackY = (size.height - trackH) / 2f
            val thumbSize = if (dragging) 15.dp.toPx() else 12.dp.toPx()
            val usableW = (size.width - thumbSize).coerceAtLeast(1f)
            val thumbX = usableW * currentFraction
            drawRoundRect(
                p.raised,
                Offset(0f, trackY),
                Size(size.width, trackH),
                CornerRadius(trackH / 2f, trackH / 2f),
            )
            val fillW = (thumbX + thumbSize / 2f).coerceIn(0f, size.width)
            drawRoundRect(
                if (enabled) p.limeInk else p.sub.copy(alpha = 0.45f),
                Offset(0f, trackY),
                Size(fillW, trackH),
                CornerRadius(trackH / 2f, trackH / 2f),
            )
            if (durationMs > 0) {
                drawRoundRect(
                    if (enabled) p.limeInk else p.sub,
                    Offset(thumbX, (size.height - thumbSize) / 2f),
                    Size(thumbSize, thumbSize),
                    CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable internal fun NowPlaying(
    state: Playback, engine: AudioEngine, collapse: () -> Unit, queue: () -> Unit,
    lyrics: Lyrics?, lyricsLoading: Boolean, related: List<Track>,
) {
    val p = O
    val track = state.current ?: return
    val actions = LocalActions.current
    val s = actions.saved
    val fontScale = LocalDensity.current.fontScale
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var pickSpeed by remember { mutableStateOf(false) }
    var pickSleep by remember { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var previewMs by remember(track.id, track.provider) { mutableStateOf<Long?>(null) }
    val displayTime = previewMs ?: state.elapsed
    val fullBleed = s.playerStyle == PlayerStyle.FullBleed && !showLyrics

    val activeLyricLine = remember(lyrics, state.elapsed) {
        if (lyrics != null && lyrics.synced && lyrics.lines.isNotEmpty()) {
            lyrics.lines.lastOrNull { it.timeMs?.let { t -> t <= state.elapsed } == true }?.text
        } else null
    }

    if (pickSpeed) {
        OptionSheet(
            title = "Playback speed",
            items = PlaybackSpeeds.map { it to "${it}×" },
            selected = s.playbackSpeed,
            onSelect = { rate -> actions.change { it.copy(playbackSpeed = rate) } },
            onDismiss = { pickSpeed = false },
        )
    }
    if (pickSleep) {
        OptionSheet(
            title = "Sleep timer",
            items = SleepTimer.entries.map { it to it.label },
            selected = actions.sleepTimer,
            onSelect = { actions.setSleepTimer(it) },
            onDismiss = { pickSleep = false },
        )
    }
    if (showSignal) {
        SignalSheet(track, state.signal) { showSignal = false }
    }

    Box(Modifier.fillMaxSize()) {
        // Optional subtle blurred artwork ambient layer (Yuma-inspired, GPU-friendly static backdrop).
        if (s.ambientGlow && s.glassBlur) {
            Box(Modifier.matchParentSize()) {
                Cover(
                    track,
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (p.dark) 0.22f else 0.16f }
                        .blur(48.dp),
                    shape = RectangleShape,
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to p.bg.copy(alpha = if (p.dark) 0.62f else 0.70f),
                            0.5f to p.bg.copy(alpha = if (p.dark) 0.76f else 0.84f),
                            1f to p.bg.copy(alpha = 0.96f),
                        )
                    )
                )
            }
        }

        // Full-bleed artwork mode behind top player section.
        if (fullBleed) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.62f)) {
                Cover(track, Modifier.fillMaxSize(), shape = RectangleShape)
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to p.bg.copy(alpha = 0.65f),
                            0.25f to Color.Transparent,
                            0.62f to p.bg.copy(alpha = 0.62f),
                            1f to p.bg,
                        )
                    )
                )
            }
        }

        if (showLyrics) {
            BackHandler { showLyrics = false }
            Column(Modifier.fillMaxSize().padding(horizontal = Gut)) {
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tool(Glyph.Down, "Return to cover") { showLyrics = false }
                    Cover(track, Modifier.size(42.dp))
                    TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 12.dp))
                    Tool(Glyph.More, "Track options") { actions.options(track, null) }
                }
                LyricsPanel(lyrics, lyricsLoading, state.elapsed, s.lyricsSize,
                    Modifier.weight(1f).fillMaxWidth(), { time ->
                        if (state.seekable && state.duration > 0) engine.seek(time)
                    }) { line ->
                    actions.shareText("“$line”\n— ${track.title} · ${track.artist.name} (Orphic)")
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Tool(Glyph.CardView, "Cover") { showLyrics = false }
                    Tool(if (state.playing) Glyph.Pause else Glyph.Play, if (state.playing) "Pause" else "Play",
                        p.limeInk, 28.dp, action = engine::toggle)
                    Tool(Glyph.Queue, "Queue", action = queue)
                }
            }
            return@Box
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val inlineExtra = if (s.inlineLyrics && activeLyricLine != null) 26f else 0f
            val reserved = (376f + inlineExtra + (if (track.album != null) 18f else 0f) +
                (if (state.error != null) 54f else 0f) + (fontScale - 1f).coerceAtLeast(0f) * 85f).dp
            val coverSize = (maxHeight - reserved).coerceIn(132.dp, 384.dp)

            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                    Arrangement.SpaceBetween,
                    Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .pressScale(target = 0.94f, onClickLabel = "Collapse", onClick = collapse)
                            .glassCard(SegmentPos.Single, shape = RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Symbol(Glyph.Down, "Collapse", p.ink, 20.dp)
                    }
                    Heading("Now playing", 19)
                    Box(
                        Modifier
                            .size(40.dp)
                            .pressScale(target = 0.94f, onClickLabel = "Track options") { actions.options(track, null) }
                            .glassCard(SegmentPos.Single, shape = RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Symbol(Glyph.More, "Track options", p.ink, 20.dp)
                    }
                }
                Spacer(Modifier.height(10.dp))

                Box(Modifier.widthIn(max = 460.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    when {
                        fullBleed -> Spacer(Modifier.height((coverSize * 0.85f).coerceAtLeast(160.dp)))
                        else -> Box(
                            Modifier.size(coverSize),
                            contentAlignment = Alignment.Center,
                        ) {
                            Cover(track, Modifier.fillMaxSize(), shape = RoundedCornerShape(22.dp))
                        }
                    }
                }

                Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                    if (s.inlineLyrics && activeLyricLine != null) {
                        Text(
                            activeLyricLine,
                            color = p.limeInk,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(top = 12.dp)
                                .clip(EdgeSmall)
                                .clickable { showLyrics = true }
                                .padding(vertical = 2.dp),
                        )
                    }
                    Row(Modifier.padding(top = if (s.inlineLyrics && activeLyricLine != null) 6.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 6.dp)) {
                            Text(
                                track.title,
                                color = p.ink,
                                fontSize = 22.sp,
                                lineHeight = 26.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                track.artist.name,
                                color = p.sub,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                            track.album?.let { Label(it.title, p.sub.copy(alpha = 0.8f), Modifier.padding(top = 1.dp)) }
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
                            if (target == null && previewMs != null) engine.seek(previewMs!!)
                            previewMs = target
                        },
                    )
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Label(clock(displayTime), p.sub, tabular = true)
                        if (state.buffering) Caption("Buffering…", p.limeInk)
                        Label(if (state.duration == 0L) "–:––" else clock(state.duration), p.sub, tabular = true)
                    }

                    // Yuma-inspired pill-enclosed transport cluster flanked by Shuffle & Repeat.
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Tool(
                            Glyph.Shuffle,
                            if (state.shuffle) "Disable shuffle" else "Enable shuffle",
                            if (state.shuffle) p.limeInk else p.sub,
                            21.dp,
                            action = engine::shuffle,
                        )
                        Row(
                            Modifier
                                .floatingGlass(EdgePill, elevation = 6.dp)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Tool(Glyph.Previous, "Previous or restart", p.ink, 24.dp) {
                                if (state.elapsed > 3000 || state.index == 0) engine.seek(0) else engine.jump(state.index - 1)
                            }
                            Box(
                                Modifier
                                    .size(56.dp)
                                    .pressScale(target = 0.93f, onClick = engine::toggle)
                                    .clip(CircleShape)
                                    .background(p.lime),
                                contentAlignment = Alignment.Center,
                            ) {
                                Symbol(
                                    if (state.playing) Glyph.Pause else Glyph.Play,
                                    if (state.playing) "Pause" else "Play",
                                    p.onLime,
                                    26.dp,
                                )
                            }
                            val next = state.index < state.queue.lastIndex
                            Tool(Glyph.Next, "Next", p.ink, 24.dp, enabled = next) { engine.jump(state.index + 1) }
                        }
                        Box(contentAlignment = Alignment.Center) {
                            Tool(
                                Glyph.Repeat,
                                "Repeat ${state.repeat.name}",
                                if (state.repeat == Repeat.Off) p.sub else p.limeInk,
                                21.dp,
                                action = engine::repeat,
                            )
                            if (state.repeat == Repeat.One) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = (-6).dp, y = 7.dp)
                                        .size(13.dp)
                                        .background(p.lime, EdgeSmall),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("1", fontSize = 8.sp, lineHeight = 8.sp, color = p.onLime, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    state.error?.let {
                        Spacer(Modifier.height(4.dp))
                        Notice(it, "Retry", engine::toggle)
                        Spacer(Modifier.height(6.dp))
                    }

                    // Bottom studio utility dock: Lyrics | Card/Full toggle | Queue
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .pressScale(target = 0.95f) { showLyrics = !showLyrics }
                                .glassCard(SegmentPos.Single, active = showLyrics, shape = EdgePill)
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Symbol(Glyph.Lyrics, tint = if (showLyrics) p.limeInk else p.ink, size = 17.dp)
                                Text(
                                    if (showLyrics) "  Cover" else "  Lyrics",
                                    color = if (showLyrics) p.limeInk else p.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Box(
                            Modifier
                                .pressScale(target = 0.95f) {
                                    showLyrics = false
                                    actions.change {
                                        it.copy(playerStyle = if (it.playerStyle == PlayerStyle.Card) PlayerStyle.FullBleed else PlayerStyle.Card)
                                    }
                                }
                                .glassCard(SegmentPos.Single, shape = EdgePill)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                if (s.playerStyle == PlayerStyle.Card) "Card" else "Full",
                                color = p.sub,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Box(
                            Modifier
                                .pressScale(target = 0.95f, onClick = queue)
                                .glassCard(SegmentPos.Single, shape = EdgePill)
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Symbol(Glyph.Queue, tint = p.ink, size = 17.dp)
                                Text("  Queue", color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Secondary compact controls: Speed, Sleep Timer, Provenance
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .pressScale(target = 0.96f) { pickSpeed = true }
                                .glassCard(SegmentPos.Single, shape = EdgePill)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                "${s.playbackSpeed}×",
                                color = if (s.playbackSpeed != 1.0f) p.limeInk else p.sub,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            )
                        }
                        Box(
                            Modifier
                                .pressScale(target = 0.96f) { pickSleep = true }
                                .glassCard(SegmentPos.Single, active = actions.sleepTimer != SleepTimer.Off, shape = EdgePill)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Symbol(Glyph.Timer, tint = if (actions.sleepTimer != SleepTimer.Off) p.limeInk else p.sub, size = 14.dp)
                                if (actions.sleepTimer != SleepTimer.Off) {
                                    Text(" ${actions.sleepTimer.label}", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        state.signal.badge()?.let { badge ->
                            Box(
                                Modifier
                                    .pressScale(target = 0.96f) { showSignal = true }
                                    .glassCard(SegmentPos.Single, active = state.signal.isLossless, shape = EdgePill)
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    badge,
                                    color = if (state.signal.isLossless) p.limeInk else p.sub,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        SourceCredit(track)
                    }

                    if (related.isNotEmpty()) {
                        Section("More like this")
                        Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                            related.take(5).forEachIndexed { idx, t ->
                                TrackRow(
                                    t,
                                    t.sameAs(track),
                                    { engine.play(Playlist("More like this", related), t) },
                                    pos = segmentPos(idx, related.take(5).size),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SignalSheet(track: Track?, signal: AudioSignal, onDismiss: () -> Unit) {
    val p = O
    val rows = buildList {
        add("Source" to (track?.provider ?: "Idle"))
        signal.sourceClient?.let { add("Stream client" to it) }
        add("Quality class" to if (signal.mimeType == null) "Waiting for decoder" else if (signal.isLossless) "Lossless" else "Lossy")
        signal.mimeType?.let { add("Container / MIME" to it) }
        signal.codec?.let { add("Codec" to it) }
        signal.bitrateKbps?.takeIf { it > 0 }?.let { add("Bitrate" to "$it kbps") }
        signal.sampleRateHz?.takeIf { it > 0 }?.let { add("Sample rate" to "$it Hz") }
        signal.channels?.takeIf { it > 0 }?.let { add("Channels" to if (it == 2) "Stereo (2)" else if (it == 1) "Mono (1)" else "$it") }
        signal.loudnessDb?.let {
            val formatted = "${((it * 10).toInt()) / 10.0} dB"
            add("Source loudness" to formatted)
        }
        if (signal.audioSessionId > 0) add("Audio session" to "#${signal.audioSessionId}")
    }
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.32f), EdgePill))
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Gut, vertical = 6.dp)) {
            Heading("Signal path", 22)
            Spacer(Modifier.height(4.dp))
            Label("Reported directly by the active audio decoder.", p.sub)
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                rows.forEachIndexed { idx, (k, v) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .glassCard(segmentPos(idx, rows.size))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Text(k, color = p.sub, fontSize = 13.sp)
                        Text(
                            v,
                            color = if (k == "Quality class" && signal.isLossless) p.limeInk else p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LyricsPanel(
    lyrics: Lyrics?,
    loading: Boolean,
    elapsed: Long,
    size: LyricsSize,
    modifier: Modifier,
    onSeekLine: (Long) -> Unit,
    onShareLine: (String) -> Unit,
) {
    val p = O
    Column(modifier) {
        when {
            lyrics != null && lyrics.synced && lyrics.lines.any { it.timeMs != null } -> {
                val list = rememberLazyListState()
                val current = remember(lyrics, elapsed) {
                    lyrics.lines.indexOfLast { it.timeMs?.let { time -> time <= elapsed } == true }.coerceAtLeast(0)
                }
                val motion = LocalMotion.current
                LaunchedEffect(lyrics, current, motion) {
                    if (motion) list.animateScrollToItem(current) else list.scrollToItem(current)
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val inset = maxHeight * 0.37f
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = inset, bottom = maxHeight * 0.53f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(lyrics.lines) { index, line ->
                            val active = index == current
                            val dist = abs(index - current)
                            val time = line.timeMs
                            Text(
                                line.text,
                                color = if (active) p.limeInk else p.sub.copy(alpha = (0.85f - dist * 0.16f).coerceAtLeast(0.32f)),
                                fontSize = if (active) (size.activeSp + 9).sp else (size.inactiveSp + 6).sp,
                                lineHeight = (if (active) size.activeSp + 14 else size.inactiveSp + 12).sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .combinedClickable(
                                        onClick = { if (time != null) onSeekLine(time) },
                                        onLongClick = { onShareLine(line.text) },
                                    )
                                    .padding(vertical = 5.dp, horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
            lyrics != null && lyrics.lines.isNotEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                lyrics.lines.forEach {
                    Text(
                        it.text,
                        color = p.ink.copy(alpha = 0.86f),
                        fontSize = (size.inactiveSp + 5).sp,
                        lineHeight = (size.inactiveSp + 12).sp,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
            loading -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Lyrics, tint = p.limeInk, size = 26.dp)
                Label("Looking for lyrics…", p.sub, Modifier.padding(top = 8.dp))
            }
            else -> Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Lyrics, tint = p.sub.copy(alpha = 0.55f), size = 26.dp)
                Text("No lyrics found for this track.", color = p.sub, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}
