package org.aura.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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

// Interpolate only normal playback ticks. Discontinuities and direct manipulation snap.
@Composable
private fun playbackProgress(position: Long, duration: Long, running: Boolean): State<Float> {
    val motion = LocalMotion.current
    val fraction = (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val display = remember(duration) { Animatable(fraction) }
    LaunchedEffect(position, duration, running, motion) {
        val advance = (fraction - display.value) * duration
        if (motion && running && advance > 0f && advance <= 1300f) {
            display.animateTo(fraction, tween(480, easing = LinearEasing))
        } else display.snapTo(fraction)
    }
    return display.asState()
}

/** A short flick or a deliberate pull commits exactly one action on release. */
@Composable
private fun Modifier.playerSwipes(
    state: Playback, engine: AudioEngine, up: () -> Unit, down: (() -> Unit)? = null,
    leftUp: (() -> Unit)? = null, pull: MutableState<Offset>? = null,
): Modifier {
    val motion = LocalMotion.current
    val onUp by rememberUpdatedState(up)
    val onDown by rememberUpdatedState(down)
    val onLeftUp by rememberUpdatedState(leftUp)
    val density = LocalDensity.current.density
    val internalOffset = remember(state.index) { mutableStateOf(Offset.Zero) }
    var offset by (pull ?: internalOffset)
    val settle = if (offset == Offset.Zero && motion) spring<Float>(0.84f, 460f) else snap()
    val x by animateFloatAsState(offset.x, settle, label = "coverX")
    val y by animateFloatAsState(offset.y, settle, label = "coverY")
    return graphicsLayer {
        if (motion) {
            val limit = 90f * density
            translationX = x.coerceIn(-limit, limit) * 0.48f
            translationY = y.coerceIn(-limit, limit) * 0.38f
            scaleX = 1f - 0.036f * (abs(translationY) / (limit * 0.38f))
            scaleY = scaleX
        }
    }.pointerInput(state.index, state.queue.size, density) {
        var left = false
        val tracker = VelocityTracker()
        detectDragGestures(
            onDragStart = { left = it.x < size.width / 2f; tracker.resetTracking(); offset = Offset.Zero },
            onDragCancel = { offset = Offset.Zero },
            onDragEnd = {
                val velocity = tracker.calculateVelocity()
                val horizontal = abs(offset.x) > abs(offset.y)
                val distance = if (horizontal) offset.x else offset.y
                val speed = if (horizontal) velocity.x else velocity.y
                val flick = abs(distance) > 14 * density && abs(speed) > 650 * density && distance * speed > 0
                offset = Offset.Zero
                if (abs(distance) > 56 * density || flick) {
                    when {
                        !horizontal && distance < 0 -> if (left) (onLeftUp ?: onUp)() else onUp()
                        !horizontal -> onDown?.invoke()
                        distance < 0 && state.index < state.queue.lastIndex -> engine.jump(state.index + 1)
                        distance > 0 && state.index > 0 -> engine.jump(state.index - 1)
                    }
                }
            },
        ) { change, delta ->
            tracker.addPosition(change.uptimeMillis, change.position)
            change.consume()
            offset += delta
        }
    }
}

@Composable
private fun PlayerArt(track: Track, modifier: Modifier, shape: Shape = RectangleShape) {
    val motion = LocalMotion.current
    Crossfade(track, modifier.clip(shape), animationSpec = tween(if (motion) 310 else 0),
        label = "playerArtwork") { item ->
        Cover(item, Modifier.fillMaxSize(), RectangleShape)
    }
}

@Composable internal fun MiniPlayer(state: Playback, engine: AudioEngine, artwork: Modifier, expand: () -> Unit) {
    val p = O
    val track = state.current ?: return
    val motion = LocalMotion.current
    val hasNext = state.index < state.queue.lastIndex
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .playerSwipes(state, engine, expand)
            .pressScale(target = 0.98f, onClickLabel = "Expand player", onClick = expand)
            .floatingGlass(RoundedCornerShape(20.dp), elevation = if (p.dark) 12.dp else 6.dp),
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = if (hasNext) 2.dp else 8.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerArt(track, Modifier.size(46.dp).then(artwork), RoundedCornerShape(12.dp))
            Crossfade(track, Modifier.weight(1f).padding(horizontal = 11.dp),
                animationSpec = tween(if (motion) 190 else 0), label = "miniTitle") {
                TrackTitle(it, false, Modifier.fillMaxWidth())
            }
            if (state.index > 0) Tool(Glyph.Previous, "Previous", p.ink, 20.dp) { engine.jump(state.index - 1) }
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(p.lime)
                    .clickable(role = Role.Button, onClick = engine::toggle),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(if (state.playing) Glyph.Pause else Glyph.Play, if (state.playing) "Pause" else "Play", p.onLime, 20.dp)
            }
            if (hasNext) Tool(Glyph.Next, "Next", p.ink, 20.dp) { engine.jump(state.index + 1) }
        }
        if (state.buffering) {
            if (!motion) Box(Modifier.fillMaxWidth().height(2.5.dp).background(p.limeInk))
            else LinearProgressIndicator(
                Modifier.fillMaxWidth().height(2.5.dp),
                color = p.limeInk,
                trackColor = p.raised,
            )
        } else if (state.duration > 0) {
            val progress by key(track.provider, track.id) {
                playbackProgress(state.elapsed, state.duration, state.playing)
            }
            Canvas(Modifier.fillMaxWidth().height(2.5.dp).background(p.hairline)) {
                drawRect(p.limeInk, size = Size(size.width * progress, size.height))
            }
        }
    }
}

@Composable
private fun OrphicSeekBar(
    positionMs: Long,
    durationMs: Long,
    running: Boolean,
    enabled: Boolean,
    onSeek: (Long) -> Unit,
    onPreview: (Long?) -> Unit,
) {
    val p = O
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    val progress by playbackProgress(positionMs, durationMs, running && !dragging)
    val stretch by animateFloatAsState(if (dragging) 1f else 0f,
        tween(if (LocalMotion.current) 140 else 0), label = "seekStretch")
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
            val trackH = (6f + stretch * 4f).dp.toPx()
            val trackY = (size.height - trackH) / 2f
            val thumbSize = (6f + stretch * 10f).dp.toPx()
            val usableW = (size.width - thumbSize).coerceAtLeast(1f)
            val thumbX = usableW * if (dragging) currentFraction else progress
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

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable internal fun NowPlaying(
    state: Playback, engine: AudioEngine, collapse: () -> Unit, queue: () -> Unit,
    lyrics: Lyrics?, lyricsLoading: Boolean, related: List<Track>, artwork: Modifier,
) {
    val p = O
    val track = state.current ?: return
    val actions = LocalActions.current
    val s = actions.saved
    val fontScale = LocalDensity.current.fontScale
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    var tools by remember { mutableStateOf(false) }
    var pickSpeed by remember { mutableStateOf(false) }
    var pickSleep by remember { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var previewMs by remember(track.id, track.provider) { mutableStateOf<Long?>(null) }
    val displayTime = previewMs ?: state.elapsed
    val fullBleed = s.playerStyle == PlayerStyle.FullBleed
    val pull = remember(track) { mutableStateOf(Offset.Zero) }
    val motion = LocalMotion.current
    val transitionMs = if (motion) 240 else 0

    val activeLyricLine = remember(lyrics, state.elapsed) {
        if (lyrics != null && lyrics.synced && lyrics.lines.isNotEmpty()) {
            lyrics.lines.lastOrNull { it.timeMs?.let { t -> t <= state.elapsed } == true }?.text
        } else null
    }

    if (tools) {
        ModalBottomSheet(onDismissRequest = { tools = false }, containerColor = p.sheetBg, contentColor = p.ink) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Gut),
                verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                Heading("Playback", 24, Modifier.padding(bottom = 14.dp))
                SettingsValueRow(Glyph.Speed, "Speed", "Playback rate", "${s.playbackSpeed}×", SegmentPos.First) {
                    tools = false
                    pickSpeed = true
                }
                SettingsValueRow(Glyph.Timer, "Sleep timer", "Stop playback automatically", actions.sleepTimer.label, SegmentPos.Middle) {
                    tools = false
                    pickSleep = true
                }
                SettingsValueRow(Glyph.Bars, "Signal path", "Audio format and output", state.signal.badge(), SegmentPos.Last) {
                    tools = false
                    showSignal = true
                }
                Box(Modifier.padding(vertical = 16.dp)) { SourceCredit(track) }
            }
        }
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

    Box(Modifier.fillMaxSize().background(p.bg)) {
        // Optional subtle blurred artwork ambient layer (Yuma-inspired, GPU-friendly static backdrop).
        if (s.ambientGlow && s.glassBlur && s.themeMode != ThemeMode.Amoled) {
            Box(Modifier.matchParentSize()) {
                PlayerArt(
                    track,
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = if (p.dark) 0.78f else 0.52f }
                        .blur(48.dp),
                    shape = RectangleShape,
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to p.bg.copy(alpha = if (p.dark) 0.62f else 0.70f),
                            0.5f to p.bg.copy(alpha = if (p.dark) 0.58f else 0.77f),
                            1f to p.bg.copy(alpha = 0.86f),
                        )
                    )
                )
            }
        }

        // Full-bleed artwork mode behind top player section.
        AnimatedVisibility(fullBleed && !showLyrics, enter = fadeIn(tween(transitionMs)),
            exit = fadeOut(tween(transitionMs))) {
            val drag by animateFloatAsState(if (motion) pull.value.x else 0f,
                if (pull.value == Offset.Zero && motion) spring(0.86f, 440f) else snap(), label = "bleedPan")
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.68f)
                .then(if (fullBleed) artwork else Modifier)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0.69f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn)
                }) {
                PlayerArt(track, Modifier.fillMaxSize().graphicsLayer {
                    val pan = drag.coerceIn(-size.width * 0.4f, size.width * 0.4f) * 0.20f
                    translationX = pan
                    scaleX = 1f + abs(pan) * 2f / size.width.coerceAtLeast(1f)
                    scaleY = scaleX
                })
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to p.bg.copy(alpha = 0.94f),
                            0.10f to p.bg.copy(alpha = 0.78f),
                            0.30f to Color.Transparent,
                            0.62f to p.bg.copy(alpha = 0.62f),
                            1f to p.bg,
                        )
                    )
                )
            }
        }

        BackHandler(showLyrics) { showLyrics = false }
        Crossfade(showLyrics, Modifier.fillMaxSize(), animationSpec = tween(if (LocalMotion.current) 220 else 0),
            label = "lyricsMode") { reading ->
            if (reading) {
                Column(Modifier.fillMaxSize().padding(horizontal = Gut)) {
                    Row(Modifier.padding(vertical = 10.dp).background(p.raised.copy(alpha = 0.74f), EdgeCover)
                        .pointerInput(Unit) {
                            var distance = 0f
                            detectVerticalDragGestures(onDragStart = { distance = 0f },
                                onDragEnd = { if (distance > 38.dp.toPx()) showLyrics = false }
                            ) { change, dy -> change.consume(); distance += dy }
                        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Tool(Glyph.Down, "Return to cover") { showLyrics = false }
                        PlayerArt(track, Modifier.size(42.dp), Edge)
                        TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 12.dp))
                        Tool(Glyph.More, "Track options") { actions.options(track, null) }
                    }
                    LyricsPanel(lyrics, lyricsLoading, state.elapsed, s.lyricsSize,
                        Modifier.weight(1f).fillMaxWidth(), { time ->
                            if (state.seekable && state.duration > 0) engine.seek(time)
                        }) { line ->
                        actions.shareText("“$line”\n— ${track.title} · ${track.artist.name} (Orphic)")
                    }
                    if (state.duration > 0) OrphicSeekBar(
                        displayTime, state.duration, state.playing && !state.buffering, state.seekable,
                        engine::seek, { target ->
                            if (target == null) previewMs?.let(engine::seek)
                            previewMs = target
                        },
                    )
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Tool(Glyph.CardView, "Cover") { showLyrics = false }
                        Label(clock(displayTime), tabular = true)
                        Tool(if (state.playing) Glyph.Pause else Glyph.Play, if (state.playing) "Pause" else "Play",
                            p.limeInk, 28.dp, action = engine::toggle)
                        Label(clock(state.duration), tabular = true)
                        Tool(Glyph.Queue, "Queue", action = queue)
                    }
                }
                return@Crossfade
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val inlineExtra = if (s.inlineLyrics && activeLyricLine != null) 26f else 0f
                val reserved = (376f + inlineExtra + (if (track.album != null) 18f else 0f) +
                    (if (state.error != null) 54f else 0f) + (fontScale - 1f).coerceAtLeast(0f) * 85f).dp
                val coverSize = (maxHeight - reserved).coerceIn(132.dp, 384.dp).coerceAtMost(maxWidth - 40.dp)

                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Tool(Glyph.Down, "Collapse", action = collapse)
                        Column(Modifier.weight(1f).pressScale(onClickLabel = "Playback controls") { tools = true },
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Heading("Now playing", 18)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Label(track.provider, p.sub)
                                Spacer(Modifier.width(6.dp))
                                Symbol(Glyph.Down, "Playback controls", p.sub, 13.dp)
                            }
                        }
                        Tool(Glyph.More, "Track options") { actions.options(track, null) }
                    }
                    Spacer(Modifier.height(10.dp))

                    val coverScale by animateFloatAsState(
                        if (state.playing || !motion) 1f else 0.94f,
                        if (motion) spring(0.85f, 320f) else snap(), label = "coverBreath")
                    val shape = RoundedCornerShape(21.dp)
                    Box(Modifier.widthIn(max = 460.dp).fillMaxWidth()
                        .playerSwipes(state, engine, queue, collapse, { showLyrics = true }, pull), contentAlignment = Alignment.Center) {
                        if (fullBleed) {
                            // Let the pull direction preview the destination before release.
                            Box(Modifier.fillMaxWidth().height((coverSize * 0.94f).coerceAtLeast(150.dp)),
                                contentAlignment = Alignment.BottomCenter) {
                                if (motion && pull.value.y < -25f && -pull.value.y > abs(pull.value.x)) {
                                    Symbol(Glyph.Up, tint = p.limeInk, size = 22.dp)
                                }
                            }
                        } else {
                            PlayerArt(track, Modifier.size(coverSize).then(artwork).graphicsLayer {
                                scaleX = coverScale
                                scaleY = coverScale
                            }.shadow(14.dp, shape), shape)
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
                            running = state.playing && !state.buffering,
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
                                    .background(p.ink.copy(alpha = 0.09f), CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Tool(Glyph.Previous, "Previous or restart", p.ink, 24.dp) {
                                    if (state.elapsed > 3000 || state.index == 0) engine.seek(0) else engine.jump(state.index - 1)
                                }
                                Box(
                                    Modifier
                                        .size(60.dp)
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

                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Tool(Glyph.Lyrics, "Lyrics", action = { showLyrics = true })
                            val card = s.playerStyle == PlayerStyle.Card
                            Row(Modifier.clip(EdgePill).pressScale(onClickLabel = "Change player style") {
                                actions.change { it.copy(playerStyle = if (card) PlayerStyle.FullBleed else PlayerStyle.Card) }
                            }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Symbol(if (card) Glyph.CardView else Glyph.Fullscreen, tint = p.sub, size = 16.dp)
                                Spacer(Modifier.width(7.dp))
                                Label(if (card) "Cover" else "Full bleed")
                            }
                            Tool(Glyph.Queue, "Queue", action = queue)
                        }

                        val activeTools = listOfNotNull(
                            if (s.playbackSpeed != 1f) "${s.playbackSpeed}×" else null,
                            actions.sleepTimer.takeUnless { it == SleepTimer.Off }?.label,
                            state.signal.badge(),
                        )
                        if (activeTools.isNotEmpty()) {
                            Box(Modifier.fillMaxWidth().pressScale { tools = true }.padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center) {
                                Label(activeTools.joinToString("  ·  "), p.limeInk)
                            }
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
                val list = key(lyrics) { rememberLazyListState() }
                val dragging by list.interactionSource.collectIsDraggedAsState()
                var following by remember(lyrics) { mutableStateOf(true) }
                LaunchedEffect(dragging) { if (dragging) following = false }
                val current = remember(lyrics, elapsed) {
                    lyrics.lines.indexOfLast { it.timeMs?.let { time -> time <= elapsed } == true }
                }
                val motion = LocalMotion.current
                LaunchedEffect(lyrics, current, motion, following) {
                    if (!following) return@LaunchedEffect
                    val target = current.coerceAtLeast(0)
                    if (motion && abs(list.firstVisibleItemIndex - target) <= 5) list.animateScrollToItem(target)
                    else list.scrollToItem(target)
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val inset = maxHeight * 0.37f
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize()
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val edge = if (following) 1f else (1f - 55.dp.toPx() / this.size.height.coerceAtLeast(1f)).coerceIn(0.6f, 1f)
                            drawRect(Brush.verticalGradient(
                                0f to Color.Transparent, 0.07f to Color.Black,
                                (edge - 0.11f) to Color.Black, edge to Color.Transparent,
                            ), blendMode = BlendMode.DstIn)
                        },
                        contentPadding = PaddingValues(top = inset, bottom = maxHeight * 0.53f),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(lyrics.lines) { index, line ->
                            val active = index == current
                            val dist = if (following) abs(index - current) else 1
                            val time = line.timeMs
                            val tint by animateColorAsState(
                                if (active) p.limeInk else p.ink.copy(alpha = (0.83f - dist * 0.15f).coerceAtLeast(0.34f)),
                                tween(if (motion) 240 else 0), label = "lyricTint")
                            val scale by animateFloatAsState(if (active) 1f else 0.91f,
                                tween(if (motion) 220 else 0), label = "lyricScale")
                            Text(
                                line.text,
                                color = tint,
                                fontSize = (size.activeSp + 7).sp,
                                lineHeight = (size.activeSp + 14).sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .combinedClickable(
                                        onClick = { if (time != null) { following = true; onSeekLine(time) } },
                                        onLongClick = { onShareLine(line.text) },
                                    )
                                    .padding(vertical = 5.dp, horizontal = 6.dp),
                            )
                        }
                    }
                    if (!following) {
                        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)
                            .clip(EdgePill).background(p.lime).clickable { following = true }
                            .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Symbol(Glyph.Bars, tint = p.onLime, size = 16.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Follow lyrics", color = p.onLime, fontWeight = FontWeight.SemiBold)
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
                Symbol(Glyph.Lyrics, tint = p.limeInk, size = 36.dp)
                Heading("No lyrics found", 23, Modifier.padding(top = 14.dp))
                Label("Try another track in the queue.")
            }
        }
    }
}
