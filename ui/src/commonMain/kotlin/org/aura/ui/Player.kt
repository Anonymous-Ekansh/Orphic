package org.aura.ui

import androidx.compose.animation.*
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.animateScrollBy
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*
import kotlin.math.abs
import kotlin.math.roundToInt

// Advance at the selected speed only up to the next expected engine sample.
// Discontinuities and direct manipulation snap to the observed position.
@Composable
private fun playbackProgress(position: Long, duration: Long, running: Boolean): State<Float> {
    val motion = LocalMotion.current
    val speed = LocalActions.current.saved.playbackSpeed
    val fraction = (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
    val display = remember(duration) { Animatable(fraction) }
    LaunchedEffect(position, duration, running, motion, speed) {
        if (!running || !motion || duration <= 0L) {
            display.snapTo(fraction)
            return@LaunchedEffect
        }
        if (abs(fraction - display.value) * duration > 110f) display.snapTo(fraction)
        val advance = minOf(500, ((duration - position) / speed).toInt().coerceAtLeast(0))
        val target = ((position + advance * speed) / duration).coerceIn(0f, 1f)
        display.animateTo(target, tween(advance, easing = LinearEasing))
    }
    return display.asState()
}

/** A short flick or a deliberate pull commits exactly one action on release. */
@Composable
private fun Modifier.playerSwipes(
    state: Playback, engine: AudioEngine, up: () -> Unit, down: (() -> Unit)? = null,
    leftUp: (() -> Unit)? = null,
): Modifier {
    val motion = LocalMotion.current
    val haptics = LocalHapticFeedback.current
    val onUp by rememberUpdatedState(up)
    val onDown by rememberUpdatedState(down)
    val onLeftUp by rememberUpdatedState(leftUp)
    val density = LocalDensity.current.density
    var offset by remember(state.index) { mutableStateOf(Offset.Zero) }
    val verticalOnly = leftUp != null
    val limit = density * if (verticalOnly) 128f else 84f
    var horizontal by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf(false) }
    val tracker = remember { VelocityTracker() }
    val settle = if (offset == Offset.Zero && motion) spring<Float>(.82f, 410f) else snap()
    val x by animateFloatAsState(offset.x, settle, label = "pullX")
    val y by animateFloatAsState(offset.y, settle, label = "pullY")
    // Keep the input surface stationary while the visible layer follows the finger.
    return pointerInput(state.index, state.queue.size, state.hasNext, state.hasPrevious, density, verticalOnly) {
        fun start(point: Offset) {
            left = point.x < size.width / 2f
            tracker.resetTracking()
            offset = Offset.Zero
        }
        fun finish() {
            val velocity = tracker.calculateVelocity()
            val distance = if (horizontal) offset.x else offset.y
            val speed = if (horizontal) velocity.x else velocity.y
            offset = Offset.Zero
            val flick = abs(distance) > 13 * density && abs(speed) > 580 * density && distance * speed > 0
            if (abs(distance) < (if (verticalOnly) 64 else 48) * density && !flick) return
            val action: (() -> Unit)? = when {
                !horizontal && distance < 0 -> if (left) onLeftUp ?: onUp else onUp
                !horizontal -> onDown
                distance < 0 && state.hasNext -> ({ engine.next() })
                distance > 0 && state.hasPrevious -> ({ engine.previous() })
                else -> null
            }
            if (action != null) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                action()
            }
        }
        try {
            if (verticalOnly) {
                detectVerticalDragGestures(
                    onDragStart = { horizontal = false; start(it) },
                    onDragCancel = { offset = Offset.Zero }, onDragEnd = ::finish,
                ) { change, dy ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    offset += Offset(0f, dy)
                }
            } else {
                detectDragGestures(onDragStart = ::start,
                    onDragCancel = { offset = Offset.Zero }, onDragEnd = ::finish,
                ) { change, delta ->
                    if (offset == Offset.Zero) horizontal = abs(delta.x) > abs(delta.y)
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    offset += if (horizontal) Offset(delta.x, 0f) else Offset(0f, delta.y)
                }
            }
        } finally {
            offset = Offset.Zero
        }
    }.graphicsLayer {
        if (motion) {
            val available = if (x < 0) state.hasNext else state.hasPrevious
            translationX = x / (1 + abs(x) / limit) * if (available) .94f else .24f
            translationY = y / (1 + abs(y) / limit) * if (verticalOnly || y < 0f) .88f else .2f
            scaleX = 1f - .1f * abs(translationY) / limit
            scaleY = scaleX
        } else {
            translationX = 0f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
        }
    }
}

@Composable
private fun CoverPager(state: Playback, engine: AudioEngine, artwork: Modifier, glow: Boolean) {
    val track = state.current ?: return
    val motion = LocalMotion.current
    val order = state.order
    val currentPage = remember(order, state.index) { order.indexOf(state.index).takeIf { it >= 0 } ?: state.index }
    val pager = rememberPagerState(initialPage = currentPage) { state.queue.size }
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(state)
    LaunchedEffect(currentPage, order, motion) {
        if (motion && abs(pager.currentPage - currentPage) == 1)
            pager.animateScrollToPage(currentPage, animationSpec = spring(.88f, 370f))
        else pager.scrollToPage(currentPage)
    }
    LaunchedEffect(pager, state.queue, order, currentPage) {
        pager.interactionSource.interactions.collectLatest { interaction ->
            if (interaction is DragInteraction.Stop || interaction is DragInteraction.Cancel) {
                withFrameNanos { }
                snapshotFlow { pager.isScrollInProgress }.first { !it }
                val page = pager.settledPage
                val target = order.getOrNull(page) ?: page
                if (target == current.index || target !in current.queue.indices) return@collectLatest
                if (interaction is DragInteraction.Stop && current.index == state.index &&
                    current.queue[target].sameAs(state.queue.getOrNull(target))) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    engine.jump(target)
                } else pager.scrollToPage(currentPage)
            }
        }
    }
    val scale by animateFloatAsState(if (state.playing || !motion) 1f else .94f,
        if (motion) spring(.82f, 320f) else snap(), label = "coverScale")
    Box(Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center) {
        if (glow) {
            PlayerArt(track, Modifier.fillMaxSize(.25f)
                .graphicsLayer {
                    translationY = size.height * .24f
                    scaleX = 4.1f
                    scaleY = 4.1f
                    alpha = .42f * (1f - abs(pager.currentPageOffsetFraction))
                }
                .blur(13.dp, androidx.compose.ui.draw.BlurredEdgeTreatment.Unbounded), EdgeSmall)
        }
        HorizontalPager(pager, Modifier.fillMaxSize().then(artwork).shadow(14.dp, EdgeCover),
            pageSpacing = 10.dp, beyondViewportPageCount = if (motion) 1 else 0) { page ->
            val song = state.queue[order.getOrNull(page) ?: page]
            PlayerArt(song, Modifier.fillMaxSize().graphicsLayer {
                if (motion) {
                    val distance = abs(pager.currentPage - page + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                    scaleX = 1f - distance * .085f
                    scaleY = scaleX
                    alpha = 1f - distance * .32f
                } else {
                    scaleX = 1f
                    scaleY = 1f
                    alpha = 1f
                }
            }, EdgeCover)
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

@Composable
private fun TrackChange(track: Track, index: Int, modifier: Modifier, content: @Composable (Track) -> Unit) {
    val motion = LocalMotion.current
    AnimatedContent(index to track, modifier, contentKey = { (_, item) -> item.provider to item.id },
        transitionSpec = {
            val direction = if (targetState.first < initialState.first) -1 else 1
            if (!motion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
            else ((fadeIn(tween(180, 55)) + slideInVertically(tween(265)) { direction * it / 4 })
                togetherWith (fadeOut(tween(115)) + slideOutVertically(tween(175)) { -direction * it / 5 }))
                .using(SizeTransform { _, _ -> spring(.95f, 450f) })
        }, label = "trackTitle") { (_, item) -> content(item) }
}

@Composable
internal fun PlaybackGlyph(playing: Boolean, tint: Color, size: Dp) {
    val motion = LocalMotion.current
    val label = if (playing) "Pause" else "Play"
    AnimatedContent(playing, Modifier.size(size).clearAndSetSemantics { contentDescription = label },
        transitionSpec = {
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (scaleIn(tween(145, 45), .68f) + fadeIn(tween(125, 45))) togetherWith
                (scaleOut(tween(95), .68f) + fadeOut(tween(85)))
        }, label = "transport") {
        Symbol(if (it) Glyph.Pause else Glyph.Play, tint = tint, size = size)
    }
}

@Composable internal fun MiniPlayer(state: Playback, engine: AudioEngine, artwork: Modifier, queue: () -> Unit, expand: () -> Unit) {
    val p = O
    val track = state.current ?: return
    val motion = LocalMotion.current
    val hasNext = state.hasNext
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .playerSwipes(state, engine, expand)
            .dockSurface(RoundedCornerShape(23.dp))
            .combinedClickable(onClickLabel = "Expand player", onClick = expand,
                onLongClickLabel = "Open queue", onLongClick = queue),
    ) {
        Box(Modifier.fillMaxWidth().padding(top = 5.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(32.dp, 3.dp).clip(EdgePill).background(p.ink.copy(alpha = if (p.dark) 0.18f else 0.14f)))
        }
        Row(
            Modifier.padding(start = 8.dp, end = 5.dp, top = 3.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerArt(track, Modifier.size(46.dp).then(artwork), Edge)
            TrackChange(track, state.index, Modifier.weight(1f).padding(start = 11.dp, end = 4.dp)) {
                TrackTitle(it, false, Modifier.fillMaxWidth(), marquee = true)
            }
            Tool(Glyph.Previous, "Previous", p.ink, 21.dp, enabled = state.hasPrevious) { engine.previous() }
            Box(
                Modifier
                    .size(46.dp).clip(CircleShape).background(p.ink.copy(alpha = .09f)).pressScale(target = .88f, onClick = engine::toggle),
                contentAlignment = Alignment.Center,
            ) {
                PlaybackGlyph(state.playing, p.ink, 24.dp)
            }
            Tool(Glyph.Next, "Next", p.ink, 21.dp, enabled = hasNext) { engine.next() }
        }
        Box(Modifier.padding(horizontal = 20.dp).padding(bottom = 5.dp).fillMaxWidth()
            .height(14.dp)) {
            if (state.buffering) {
                TwinHarmonicBar(
                    fraction = 0f,
                    color = p.limeInk,
                    trackColor = p.ink.copy(alpha = 0.16f),
                    thumbColor = p.ink,
                    running = motion,
                    buffering = true,
                    expanded = false,
                    maxAmp = 3.2.dp,
                    strokeWidth = 2.dp,
                    thumbSize = 3.2.dp,
                    waveFreq = 0.042f,
                    showThumb = false,
                )
            } else if (state.duration > 0) {
                val progress by key(track.provider, track.id) {
                    playbackProgress(state.elapsed, state.duration, state.playing && !state.buffering)
                }
                TwinHarmonicBar(
                    fraction = progress,
                    color = p.limeInk,
                    trackColor = p.ink.copy(alpha = 0.16f),
                    thumbColor = p.ink,
                    running = motion && state.playing && !state.buffering,
                    buffering = false,
                    expanded = false,
                    maxAmp = 3.0.dp,
                    strokeWidth = 2.0.dp,
                    thumbSize = 3.2.dp,
                    waveFreq = 0.042f,
                )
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
    accent: Color? = null,
) {
    val p = O
    val barColor = if (enabled) (accent ?: p.limeInk) else p.sub
    val safeDuration = durationMs.coerceAtLeast(1L)
    var dragging by remember { mutableStateOf(false) }
    val seek by rememberUpdatedState(onSeek)
    val preview by rememberUpdatedState(onPreview)
    val progress by playbackProgress(positionMs, durationMs, running && !dragging)
    val stretch by animateFloatAsState(if (dragging) 1f else 0f,
        tween(if (LocalMotion.current) 140 else 0), label = "seekStretch")
    val currentFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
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
                                seek((f * durationMs).toLong())
                            }
                        }
                        .pointerInput(durationMs) {
                            var target = 0L
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    target = (f * durationMs).toLong()
                                    preview(target)
                                },
                                onDragEnd = { dragging = false; preview(null); seek(target) },
                                onDragCancel = { dragging = false; preview(null) },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    target = (f * durationMs).toLong()
                                    preview(target)
                                },
                            )
                        }
                } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        TwinHarmonicBar(
            fraction = if (dragging) currentFraction else progress,
            color = barColor,
            trackColor = p.ink.copy(alpha = 0.18f),
            thumbColor = if (enabled) p.ink else p.sub,
            running = LocalMotion.current && running && !dragging,
            buffering = false,
            expanded = dragging,
            maxAmp = (5.6f + 1.2f * stretch).dp,
            strokeWidth = (2.8f + 0.6f * stretch).dp,
            thumbSize = (4.8f + 2.0f * stretch).dp,
            waveFreq = 0.032f,
            showThumb = enabled,
        )
    }
}

/**
 * Silky Twin-Harmonic Ribbon progress indicator rendered with quadratic midpoint Bézier smoothing.
 * Two slow counter-phasing waves taper organically from the start cap into a glowing diamond thumb.
 */
@Composable
private fun TwinHarmonicBar(
    fraction: Float,
    color: Color,
    trackColor: Color,
    thumbColor: Color,
    running: Boolean,
    buffering: Boolean,
    expanded: Boolean,
    maxAmp: Dp,
    strokeWidth: Dp,
    thumbSize: Dp,
    waveFreq: Float = 0.032f,
    showThumb: Boolean = true,
) {
    val motion = LocalMotion.current
    val ampFactor by animateFloatAsState(
        targetValue = if (running || buffering) 1f else if (motion) 0.12f else 0.30f,
        animationSpec = tween(if (motion) 420 else 0),
        label = "harmonicAmp",
    )
    val phase = if (running || buffering) {
        val transition = rememberInfiniteTransition(label = "harmonicPhase")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (kotlin.math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (buffering) 2200 else 4400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "harmonicAngle",
        ).value
    } else 0f
    val safeFraction = fraction.coerceIn(0f, 1f)
    val ghostColor = color.copy(alpha = 0.32f)

    Canvas(Modifier.fillMaxSize()) {
        val pad = (thumbSize.toPx() * 1.6f).coerceAtLeast(5f)
        val span = (size.width - pad * 2f).coerceAtLeast(1f)
        val cy = center.y
        val amp = maxAmp.toPx() * ampFactor
        val primaryStroke = Stroke(strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val ghostStroke = Stroke((strokeWidth.toPx() * 0.88f).coerceAtLeast(1.4f), cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun smoothPath(length: Float, freq: Float, phaseShift: Float, envFn: (Float) -> Float): Path {
            val samples = (length / 4f).toInt().coerceIn(8, 180)
            val dx = length / samples
            val path = Path()
            var prevX = pad
            var prevY = cy + kotlin.math.sin(-phaseShift).toFloat() * amp * envFn(0f)
            path.moveTo(prevX, prevY)
            for (i in 1..samples) {
                val x = i * dx
                val t = (x / length).coerceIn(0f, 1f)
                val cx = pad + x
                val y = cy + kotlin.math.sin(x * freq + phaseShift).toFloat() * amp * envFn(t)
                val midX = (prevX + cx) * 0.5f
                val midY = (prevY + y) * 0.5f
                path.quadraticTo(prevX, prevY, midX, midY)
                prevX = cx
                prevY = y
            }
            path.lineTo(pad + length, cy)
            return path
        }

        if (buffering) {
            val env: (Float) -> Float = { t -> kotlin.math.sin(t * kotlin.math.PI).toFloat() }
            drawPath(smoothPath(span, waveFreq, phase, env), ghostColor, style = ghostStroke)
            drawPath(smoothPath(span, waveFreq, -phase * 2f, env), color.copy(alpha = 0.78f), style = primaryStroke)
            return@Canvas
        }

        val endX = pad + span * safeFraction

        // Subtle unplayed track
        if (endX < pad + span) {
            drawLine(
                color = trackColor,
                start = Offset(endX, cy),
                end = Offset(pad + span, cy),
                strokeWidth = (strokeWidth.toPx() * 0.72f).coerceAtLeast(1.8f),
                cap = StrokeCap.Round,
            )
        }

        // Smoothly tapered dual counter-phasing waves
        val playedLen = endX - pad
        if (playedLen > 3f) {
            val taperGhost: (Float) -> Float = { t ->
                val s = kotlin.math.sin(t * kotlin.math.PI).toFloat()
                s * s
            }
            val taperPrimary: (Float) -> Float = { t ->
                val s = kotlin.math.sin(t * kotlin.math.PI).toFloat()
                0.15f * s + 0.85f * s * s
            }
            drawPath(smoothPath(playedLen, waveFreq, phase, taperGhost), ghostColor, style = ghostStroke)
            drawPath(smoothPath(playedLen, waveFreq, -phase * 2f, taperPrimary), color, style = primaryStroke)
        }

        // Luminous soft-edged rotated diamond thumb
        if (showThumb) {
            val r = thumbSize.toPx()
            val auraR = r * (if (expanded) 2.5f else 2.0f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to color.copy(alpha = if (expanded) 0.45f else 0.30f),
                    1f to Color.Transparent,
                    center = Offset(endX, cy),
                    radius = auraR,
                ),
                radius = auraR,
                center = Offset(endX, cy),
            )
            rotate(degrees = 45f, pivot = Offset(endX, cy)) {
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(endX - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    cornerRadius = CornerRadius(r * 0.28f, r * 0.28f),
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
@Composable internal fun NowPlaying(
    state: Playback, engine: AudioEngine, collapse: () -> Unit, queue: () -> Unit,
    lyrics: Lyrics?, lyricsLoading: Boolean, related: List<Track>, artwork: Modifier,
    dynamicAccent: Int? = null,
    videoStage: @Composable () -> Unit,
    fullscreenVideo: Boolean,
    lyricsTranslation: LyricsTranslationResult? = null,
    lyricsTranslating: Boolean = false,
    onRetryTranslation: () -> Unit = {},
    setFullscreen: (Boolean) -> Unit,
) {
    val p = O
    val track = state.current ?: return
    val actions = LocalActions.current
    val s = actions.saved
    val fontScale = LocalDensity.current.fontScale
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    val showTranslation = (showLyrics || s.inlineLyrics) && !fullscreenVideo
    DisposableEffect(showTranslation) {
        actions.showTranslation(showTranslation)
        onDispose { actions.showTranslation(false) }
    }
    val latestStage by rememberUpdatedState(videoStage)
    val sharedStage = remember { movableContentOf { latestStage() } }
    var tools by remember { mutableStateOf(false) }
    var pickSpeed by remember { mutableStateOf(false) }
    var pickSleep by remember { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var pickLyricsTranslation by remember { mutableStateOf(false) }
    var previewMs by remember(track.id, track.provider) { mutableStateOf<Long?>(null) }
    val displayTime = previewMs ?: state.elapsed
    LaunchedEffect(showLyrics, state.seekable, state.duration) { previewMs = null }
    val motion = LocalMotion.current
    val glow = supportsBlur && motion && s.ambientGlow && s.glassBlur && s.themeMode != ThemeMode.Amoled
    val rawDynamic = dynamicAccent?.takeIf { s.ambientGlow && s.themeMode != ThemeMode.Amoled }?.let { Color(it) }
    val targetGlow = rawDynamic ?: p.lime
    val animatedGlow by animateColorAsState(targetGlow, tween(if (motion) 420 else 0), label = "ambientAccent")
    val seekTint = remember(rawDynamic, p.dark, p.limeInk) {
        if (rawDynamic == null) p.limeInk
        else if (p.dark) lerp(rawDynamic, Color.White, 0.28f)
        else lerp(rawDynamic, Color.Black, 0.30f)
    }
    val animatedAccent by animateColorAsState(seekTint, tween(if (motion) 420 else 0), label = "playerAccent")

    val activeIndex = timedLine(lyrics, displayTime, s.playbackSpeed,
        state.playing && !state.buffering && previewMs == null && (showLyrics || s.inlineLyrics))
    val activeSourceLyric = lyrics?.lines?.getOrNull(activeIndex)?.text
    val activeTranslatedLyric = (lyricsTranslation as? LyricsTranslationResult.Translated)
        ?.lines?.getOrNull(activeIndex)?.takeIf { it.isNotBlank() && it != activeSourceLyric }
    val activeLyricLine = activeTranslatedLyric ?: activeSourceLyric
    val firstLine = remember(lyrics) { lyrics?.lines?.indexOfFirst { it.text.isNotBlank() } ?: -1 }
    val shareIndex = if (!activeSourceLyric.isNullOrBlank()) activeIndex else firstLine
    var cardStart by rememberSaveable(track.provider, track.id, lyrics) { mutableIntStateOf(-1) }
    if (lyrics != null && cardStart in lyrics.lines.indices && firstLine >= 0) {
        LyricCardSheet(track, lyrics, cardStart, onDismiss = { cardStart = -1 }) { quote ->
            cardStart = -1
            actions.shareLyricCard(track, quote)
        }
    }

    if (tools) {
        ModalBottomSheet(
            onDismissRequest = { tools = false },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = p.sheetBg,
            contentColor = p.ink,
            dragHandle = {
                Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
            },
        ) {
            Box(
                Modifier.fillMaxWidth().background(
                    Brush.verticalGradient(
                        0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.06f),
                        0.35f to Color.Transparent,
                    )
                )
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Gut),
                    verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    Heading("Playback", 24, Modifier.padding(bottom = 10.dp))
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
    if (pickLyricsTranslation) {
        LyricsLanguageSheet(
            current = s.lyricsTranslationLanguage,
            defaultLanguage = actions.defaultLyricsLanguage,
            options = actions.translationOptions,
            onSelect = actions.chooseTranslation,
            onDismiss = { pickLyricsTranslation = false },
        )
    }

    Box(
        Modifier.fillMaxSize().background(p.bg).drawBehind {
            if (s.ambientGlow && s.themeMode != ThemeMode.Amoled) {
                val strength = if (p.dark) {
                    if (rawDynamic != null) 0.24f else 0.08f
                } else {
                    if (rawDynamic != null) 0.16f else 0.07f
                }
                drawRect(
                    Brush.radialGradient(
                        0f to animatedGlow.copy(alpha = strength),
                        0.55f to animatedGlow.copy(alpha = strength * 0.28f),
                        1f to Color.Transparent,
                        center = Offset(size.width * 0.5f, size.height * 0.26f),
                        radius = size.maxDimension * 0.62f,
                    )
                )
            }
        }
    ) {
        BackHandler(fullscreenVideo) { setFullscreen(false) }
        BackHandler(showLyrics && !fullscreenVideo) { showLyrics = false }
        if (fullscreenVideo) {
            VideoModeScreen(
                track = track,
                state = state,
                engine = engine,
                accent = animatedAccent,
                videoStage = sharedStage,
                onExitFullscreen = { setFullscreen(false) },
                onSwitchToSong = {
                    setFullscreen(false)
                    engine.setVideoMode(false)
                },
            )
            return@Box
        }
        AnimatedContent(showLyrics, Modifier.fillMaxSize(), transitionSpec = {
            val sign = if (targetState) 1 else -1
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(190, 55)) + slideInVertically(tween(305)) { sign * it / 12 }) togetherWith
                (fadeOut(tween(145)) + slideOutVertically(tween(230)) { -sign * it / 18 })
        }, label = "lyricsMode") { reading ->
            if (reading) {
                Column(Modifier.fillMaxSize().padding(horizontal = Gut)) {
                    Row(Modifier.padding(vertical = 8.dp)
                        .pointerInput(Unit) {
                            var distance = 0f
                            detectVerticalDragGestures(onDragStart = { distance = 0f },
                                onDragEnd = { if (distance > 38.dp.toPx()) showLyrics = false }
                            ) { change, dy -> change.consume(); distance += dy }
                        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Tool(Glyph.Down, "Close lyrics") { showLyrics = false }
                        PlayerArt(track, Modifier.size(42.dp), Edge)
                        TrackTitle(track, false, Modifier.weight(1f).padding(horizontal = 12.dp), marquee = true)
                        if (shareIndex >= 0) {
                            Tool(Glyph.Share, "Share lyrics card", tint = p.limeInk, size = 20.dp) {
                                cardStart = shareIndex
                            }
                        }
                        Tool(Glyph.More, "Track options") { actions.options(track, null) }
                    }
                    LyricsPanel(
                        lyrics, lyricsLoading, activeIndex, displayTime, s.playbackSpeed, previewMs != null,
                        state.seekable && state.duration > 0, state.playing && !state.buffering, s.lyricsSize,
                        accent = animatedAccent,
                        translation = lyricsTranslation,
                        translating = lyricsTranslating,
                        translationLanguage = s.lyricsTranslationLanguage,
                        onChooseTranslation = { pickLyricsTranslation = true },
                        onRetryTranslation = onRetryTranslation,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        onSeekLine = { time ->
                            if (state.seekable && state.duration > 0) engine.seek(time)
                        },
                        onShareLine = { index -> cardStart = index },
                    )
                    if (state.duration > 0) OrphicSeekBar(
                        displayTime, state.duration, state.playing && !state.buffering, state.seekable,
                        engine::seek, { previewMs = it }, accent = animatedAccent,
                    )
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Favourite(track)
                        Label(clock(displayTime), tabular = true)
                        Box(Modifier.size(52.dp).clip(CircleShape).background(p.ink)
                            .pressScale(target = .9f, onClick = engine::toggle), contentAlignment = Alignment.Center) {
                            PlaybackGlyph(state.playing, p.bg, 25.dp)
                        }
                        Label(if (state.duration > 0) clock(state.duration) else "–:––", tabular = true)
                        Tool(Glyph.Queue, "Queue", action = queue)
                    }
                }
                return@AnimatedContent
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth >= 592.dp && maxWidth > maxHeight
                val smallTransport = maxWidth < 330.dp || wide
                val extra = (if (s.inlineLyrics) 28 else 0) +
                    (if (track.album != null) 18 else 0)
                val reserve = (424 + extra + (fontScale - 1f).coerceAtLeast(0f) * 105).dp
                val side = if (wide) minOf(maxHeight - 88.dp, maxWidth * .43f).coerceAtLeast(100.dp)
                    else minOf(maxWidth - 56.dp, 444.dp, (maxHeight - reserve).coerceAtLeast(160.dp))
                val canPlayVideo = !s.offlineMode && state.queueMode != QueueMode.Offline && track.provider != "Device" && track.availability == Availability.Stream
                val showVideoStage = state.videoMode && canPlayVideo
                val cover: @Composable () -> Unit = {
                    AnimatedContent(
                        targetState = showVideoStage,
                        transitionSpec = {
                            if (!motion) EnterTransition.None togetherWith ExitTransition.None
                            else (fadeIn(tween(260)) + scaleIn(tween(300), initialScale = 0.94f)) togetherWith
                                (fadeOut(tween(200)) + scaleOut(tween(220), targetScale = 0.96f))
                        },
                        label = "songVideoStage",
                    ) { isVideo ->
                        if (isVideo) {
                            Box(
                                Modifier
                                    .widthIn(max = 460.dp)
                                    .fillMaxWidth()
                                    .aspectRatio(4f / 3f)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(Color(0xFF0A0B0F))
                                    .border(1.dp, p.ink.copy(alpha = 0.14f), RoundedCornerShape(22.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.aspectRatio(state.videoAspectRatio), propagateMinConstraints = true) { sharedStage() }
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !state.videoRendered,
                                    enter = if (motion) fadeIn(tween(180)) else EnterTransition.None,
                                    exit = if (motion) fadeOut(tween(260)) else ExitTransition.None,
                                ) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Cover(track, Modifier.fillMaxSize(), RoundedCornerShape(22.dp))
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .background(Color(0xFF050508).copy(alpha = 0.35f)),
                                        )
                                        Row(
                                            Modifier
                                                .align(Alignment.TopCenter)
                                                .padding(top = 12.dp)
                                                .clip(EdgePill)
                                                .background(Color(0xD9111216))
                                                .clickable(enabled = state.videoError != null) { engine.setVideoMode(false) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            val err = state.videoError
                                            if (err == null) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(13.dp),
                                                    color = p.limeInk,
                                                    strokeWidth = 2.dp,
                                                )
                                                Text("Loading video…", color = Color(0xFFEAF6FF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            } else {
                                                Text(err, color = Color(0xFFEAF6FF), fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("Song", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                                if (state.videoRendered) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp)
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xB30B0C0E))
                                            .clickable { setFullscreen(true) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Symbol(Glyph.Fullscreen, "Fullscreen video", Color(0xFFEAF6FF), 18.dp)
                                    }
                                }
                            }
                        } else {
                            Box(
                                Modifier.size(side).playerSwipes(state, engine, queue, collapse, { showLyrics = true }),
                                contentAlignment = Alignment.Center,
                            ) {
                                CoverPager(state, engine, artwork, glow)
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxSize().padding(horizontal = if (wide) 18.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(38.dp, 4.dp).clip(EdgePill).background(p.ink.copy(alpha = if (p.dark) 0.16f else 0.12f)))
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically,
                    ) {
                        Tool(Glyph.Down, "Collapse", action = collapse)
                        if (canPlayVideo) {
                            Row(
                                Modifier
                                    .clip(EdgePill)
                                    .background(p.panelFill)
                                    .border(1.dp, p.ink.copy(alpha = 0.10f), EdgePill)
                                    .padding(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf(false to "Song", true to "Video").forEach { (videoOption, label) ->
                                    val selected = state.videoMode == videoOption
                                    val bg by animateColorAsState(
                                        if (selected) p.ink else Color.Transparent,
                                        tween(if (motion) 200 else 0),
                                        label = "modeBg",
                                    )
                                    val fg by animateColorAsState(
                                        if (selected) p.bg else p.sub,
                                        tween(if (motion) 200 else 0),
                                        label = "modeFg",
                                    )
                                    Box(
                                        Modifier
                                            .clip(EdgePill)
                                            .background(bg)
                                            .clickable { engine.setVideoMode(videoOption) }
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        } else {
                            Caption(
                                if (state.buffering) "Buffering" else if (state.playing) "Now playing" else "Paused",
                                p.sub,
                            )
                        }
                        Tool(Glyph.More, "Track options") { actions.options(track, null) }
                    }
                    Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        if (wide) {
                            cover()
                            Spacer(Modifier.width(26.dp))
                        }
                        Column(Modifier.weight(1f, fill = false).widthIn(max = 460.dp).fillMaxWidth()
                            .verticalScroll(rememberScrollState())) {
                            if (!wide) {
                                Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
                                    contentAlignment = Alignment.Center) { cover() }
                            }
                            if (s.inlineLyrics) {
                                Box(Modifier.fillMaxWidth().height(28.dp).padding(top = 6.dp), contentAlignment = Alignment.CenterStart) {
                                    activeLyricLine?.let { lyric ->
                                        Crossfade(lyric, animationSpec = tween(if (motion) 180 else 0), label = "inlineLine") { line ->
                                            Text(
                                                line,
                                                color = p.limeInk,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .clip(EdgeSmall)
                                                    .clickable { showLyrics = true }
                                                    .padding(vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            var showVolume by rememberSaveable { mutableStateOf(false) }
                            var draggingVolume by remember { mutableStateOf<Float?>(null) }
                            var lastNonZeroVolume by remember { mutableFloatStateOf(if (s.appVolume > 0.05f) s.appVolume else 1f) }
                            val appVol = (draggingVolume ?: s.appVolume).coerceIn(0f, 1f)
                            val volMuted = appVol <= 0.001f
                            Row(Modifier.padding(top = if (s.inlineLyrics) 4.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                TrackChange(track, state.index, Modifier.weight(1f).padding(end = 6.dp)) { item ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            item.title,
                                            color = p.ink,
                                            fontSize = 25.sp,
                                            letterSpacing = (-.6).sp,
                                            lineHeight = 29.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            item.artist.name,
                                            color = p.sub,
                                            fontSize = 17.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                        item.album?.let { Label(it.title, p.sub.copy(alpha = 0.8f), Modifier.padding(top = 1.dp)) }
                                    }
                                }
                                Tool(
                                    if (volMuted) Glyph.VolumeMute else Glyph.Volume,
                                    if (showVolume) "Hide app volume" else "App volume ${(appVol * 100).roundToInt()}%",
                                    if (showVolume || appVol < 0.995f) p.limeInk else p.sub,
                                    20.dp,
                                ) { showVolume = !showVolume }
                                Favourite(track)
                            }
                            androidx.compose.animation.AnimatedVisibility(
                                visible = showVolume,
                                enter = if (motion) fadeIn(tween(150)) + expandVertically(tween(200)) else EnterTransition.None,
                                exit = if (motion) fadeOut(tween(120)) + shrinkVertically(tween(160)) else ExitTransition.None,
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                        .background(p.panelFill, EdgePill)
                                        .padding(start = 4.dp, end = 14.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Tool(
                                        if (volMuted) Glyph.VolumeMute else Glyph.Volume,
                                        if (volMuted) "Unmute app volume" else "Mute app volume",
                                        if (volMuted) p.limeInk else p.ink,
                                        19.dp,
                                    ) {
                                        val next = if (volMuted) lastNonZeroVolume.coerceIn(0.05f, 1f) else {
                                            lastNonZeroVolume = appVol
                                            0f
                                        }
                                        draggingVolume = null
                                        engine.setVolume(next)
                                        actions.change { it.copy(appVolume = next) }
                                    }
                                    Slider(
                                        value = appVol,
                                        onValueChange = { value ->
                                            val clamped = value.coerceIn(0f, 1f)
                                            draggingVolume = clamped
                                            if (clamped > 0.05f) lastNonZeroVolume = clamped
                                            engine.setVolume(clamped)
                                        },
                                        onValueChangeFinished = {
                                            draggingVolume?.let { committed ->
                                                actions.change { it.copy(appVolume = committed.coerceIn(0f, 1f)) }
                                            }
                                            draggingVolume = null
                                        },
                                        valueRange = 0f..1f,
                                        modifier = Modifier.weight(1f).semantics {
                                            contentDescription = "Orphic app volume"
                                        },
                                        colors = SliderDefaults.colors(
                                            thumbColor = p.lime,
                                            activeTrackColor = p.lime,
                                            inactiveTrackColor = p.ink.copy(alpha = 0.16f),
                                        ),
                                    )
                                    Text(
                                        if (volMuted) "Muted" else "${(appVol * 100).roundToInt()}%",
                                        color = if (appVol < 0.995f) p.limeInk else p.sub,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.widthIn(min = 42.dp),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            OrphicSeekBar(
                                positionMs = displayTime,
                                durationMs = state.duration,
                                running = state.playing && !state.buffering,
                                enabled = state.seekable && state.duration > 0,
                                onSeek = { engine.seek(it) },
                                onPreview = { previewMs = it },
                                accent = animatedAccent,
                            )
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Label(clock(displayTime), p.sub, tabular = true)
                                if (state.buffering) Caption("Buffering…", p.limeInk)
                                Label(if (state.duration == 0L) "–:––" else clock(state.duration), p.sub, tabular = true)
                            }

                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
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
                                    Modifier.weight(1f).padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                ) {
                                    Tool(Glyph.Previous, "Previous or restart", p.ink, 29.dp,
                                        enabled = state.seekable || state.hasPrevious) {
                                        if (state.hasPrevious && (!state.seekable || state.elapsed <= 3000)) engine.previous()
                                        else engine.seek(0)
                                    }
                                    Box(
                                        Modifier
                                            .size(if (smallTransport) 62.dp else 72.dp)
                                            .clip(CircleShape)
                                            .background(p.ink)
                                            .pressScale(target = 0.9f, onClick = engine::toggle),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PlaybackGlyph(state.playing, p.bg, 32.dp)
                                    }
                                    val next = state.hasNext
                                    Tool(Glyph.Next, "Next", p.ink, 29.dp, enabled = next) { engine.next() }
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

                            Row(Modifier.fillMaxWidth().background(p.panelFill, EdgePill).padding(3.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly) {
                                PlayerLink(Glyph.Lyrics, "Lyrics") { showLyrics = true }
                                PlayerLink(
                                    Glyph.Share,
                                    "Card",
                                    accent = shareIndex >= 0,
                                ) {
                                    if (shareIndex >= 0) cardStart = shareIndex
                                    else showLyrics = true
                                }
                                PlayerLink(Glyph.Speed, "Tools") { tools = true }
                                PlayerLink(Glyph.Queue, "Queue", onClick = queue)
                            }

                            val activeTools = listOfNotNull(
                                if (s.playbackSpeed != 1f) "${s.playbackSpeed}×" else null,
                                if (appVol < 0.995f) (if (volMuted) "Muted" else "Vol ${(appVol * 100).roundToInt()}%") else null,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SignalSheet(track: Track?, signal: AudioSignal, onDismiss: () -> Unit) {
    val p = O
    val rows = buildList {
        if (signal.localCopy) add("Playback source" to "Downloaded file")
        signal.sourceClient?.let { add("Stream client" to it) }
        add("Quality class" to signal.qualityClass)
        signal.mimeType?.let { add("Container / MIME" to it) }
        signal.codec?.let { add("Codec" to it) }
        signal.bitrateKbps?.takeIf { it > 0 }?.let { add("Bitrate" to "$it kbps") }
        signal.sampleRateHz?.takeIf { it > 0 }?.let { add("Sample rate" to "$it Hz") }
        signal.channels?.takeIf { it > 0 }?.let { add("Channels" to if (it == 2) "Stereo (2)" else if (it == 1) "Mono (1)" else "$it") }
        signal.bitDepth?.let { add("Reported PCM depth" to if (signal.floatPcm) "$it-bit float" else "$it-bit") }
        add("Tone controls" to if (signal.eqActive) "Enabled" else "Flat")
        signal.outputDevice?.takeIf { it.isNotBlank() }?.let { add("Output device" to it) }
        signal.outputFormatLabel()?.let { add("Output format" to it) }
        if (signal.bitPerfect || signal.outputDevice?.startsWith("USB DAC") == true) {
            add(
                "USB mixer" to when {
                    signal.bitPerfect && signal.outputMixerVerified -> "Bit-perfect verified"
                    signal.bitPerfect -> "Bit-perfect requested"
                    else -> "Standard mixer"
                },
            )
        }
        signal.loudnessDb?.let {
            val formatted = "${((it * 10).toInt()) / 10.0} dB"
            add("Source loudness" to formatted)
        }
        signal.replayGainDb?.let { add("ReplayGain track tag" to "$it dB") }
        signal.normalization?.let { add("Normalization" to it) }
        if (signal.audioSessionId > 0) add("Audio session" to "#${signal.audioSessionId}")
    }
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(
                    0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.06f),
                    0.35f to Color.Transparent,
                )
            )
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
                                .surfacePanel(segmentPos(idx, rows.size))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            Arrangement.SpaceBetween,
                            Alignment.CenterVertically,
                        ) {
                            Text(k, color = p.sub, fontSize = 13.sp)
                            Text(
                                v,
                                color = if ((k == "Quality class" && signal.isLossless) || (k == "USB mixer" && signal.bitPerfect)) p.limeInk else p.ink,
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
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricCardSheet(
    track: Track, lyrics: Lyrics, initialIndex: Int, onDismiss: () -> Unit, onShare: (String) -> Unit,
) {
    val p = O
    val indices = remember(lyrics) { lyrics.lines.indices.filter { lyrics.lines[it].text.isNotBlank() } }
    if (indices.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var start by rememberSaveable(lyrics, initialIndex) {
        mutableIntStateOf(indices.indexOfFirst { it >= initialIndex }.takeIf { it >= 0 } ?: indices.lastIndex)
    }
    var count by rememberSaveable(lyrics, initialIndex) { mutableIntStateOf(1) }
    val available = minOf(MAX_LYRIC_CARD_LINES, indices.size - start)
    val quote = remember(lyrics, start, count) { lyrics.cardLines(indices[start], count).joinToString("\n") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.sheetBg, contentColor = p.ink,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Gut).padding(bottom = 24.dp)) {
            Heading("Share lyrics card", 23)
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(lerp(p.panel, p.lime, 0.13f), p.panel)))
                .padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Cover(track, Modifier.size(48.dp), EdgeSmall)
                    TrackTitle(track, false, Modifier.weight(1f).padding(start = 12.dp))
                }
                Spacer(Modifier.height(16.dp))
                Box(Modifier.size(40.dp, 3.dp).background(p.limeInk, EdgePill))
                Text(quote, Modifier.padding(top = 14.dp), color = p.ink, fontWeight = FontWeight.SemiBold,
                    fontSize = if (count <= 3) 21.sp else 17.sp, lineHeight = if (count <= 3) 28.sp else 23.sp)
            }
            Spacer(Modifier.height(12.dp))
            CardLineControl("First line", start + 1, indices.size - count + 1, "Previous line", "Next line") {
                start = it - 1
            }
            CardLineControl("Number of lines", count, available, "One fewer line", "One more line") { count = it }
            Spacer(Modifier.height(12.dp))
            Button(onClick = { onShare(quote) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = p.lime, contentColor = p.onLime)) {
                Symbol(Glyph.Share, tint = p.onLime, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("Share card", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun CardLineControl(
    label: String, value: Int, maximum: Int, less: String, more: String, change: (Int) -> Unit,
) {
    val p = O
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        IconButton(enabled = value > 1, onClick = { change(value - 1) },
            modifier = Modifier.semantics { contentDescription = less }) {
            Text("−", color = if (value > 1) p.limeInk else p.sub.copy(alpha = 0.45f), fontSize = 24.sp)
        }
        Text(value.toString(), Modifier.widthIn(min = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = p.ink, fontWeight = FontWeight.SemiBold)
        IconButton(enabled = value < maximum, onClick = { change(value + 1) },
            modifier = Modifier.semantics { contentDescription = more }) {
            Symbol(Glyph.Add, tint = if (value < maximum) p.limeInk else p.sub.copy(alpha = 0.45f), size = 19.dp)
        }
    }
}

// A line may begin between the engine's half-second position updates. Predict only
// inside that interval. Any seek, pause or new sample cancels the pending change.
@Composable
private fun timedLine(lyrics: Lyrics?, elapsed: Long, speed: Float, advancing: Boolean): Int {
    if (lyrics == null || !lyrics.synced) return -1
    val lines = lyrics.lines
    val anchor = remember(lines, elapsed) {
        lines.indexOfLast { line -> line.timeMs?.let { it <= elapsed } == true }
    }
    var index by remember(lines, elapsed, speed, advancing) { mutableIntStateOf(anchor) }
    LaunchedEffect(lines, elapsed, speed, advancing) {
        if (!advancing || speed <= 0) return@LaunchedEffect
        var waited = 0L
        for (i in anchor + 1 until lines.size) {
            val timestamp = lines[i].timeMs ?: continue
            val due = ((timestamp - elapsed) / speed).toLong()
            if (due > 500L) break
            if (due > waited) delay(due - waited)
            waited = due
            index = i
        }
    }
    return index
}

/** Highlights only the active line using real word timestamps, sleeping directly until each word boundary. */
@Composable
private fun ActiveWordLyricText(
    line: LyricLine,
    elapsed: Long,
    speed: Float,
    advancing: Boolean,
    accent: Color,
    upcoming: Color,
    fontSizeSp: Float,
    lineHeightSp: Float,
) {
    val initial = remember(line, elapsed) { line.reachedCharOffset(elapsed) }
    var reached by remember(line, elapsed, speed, advancing) { mutableIntStateOf(initial) }
    LaunchedEffect(line, elapsed, speed, advancing) {
        if (!advancing || speed <= 0f) return@LaunchedEffect
        var waited = 0L
        for (word in line.words) {
            if (word.timeMs <= elapsed) continue
            val due = ((word.timeMs - elapsed) / speed).toLong()
            if (due > 500L) break
            if (due > waited) delay(due - waited)
            waited = due
            reached = maxOf(reached, word.end).coerceIn(0, line.text.length)
        }
    }
    val annotated = remember(line.text, reached, accent, upcoming) {
        androidx.compose.ui.text.buildAnnotatedString {
            append(line.text)
            if (reached > 0) {
                addStyle(androidx.compose.ui.text.SpanStyle(color = accent), 0, reached)
            }
            if (reached < line.text.length) {
                addStyle(androidx.compose.ui.text.SpanStyle(color = upcoming), reached, line.text.length)
            }
        }
    }
    // Color-only spans keep glyph shaping, line wrapping and RTL ordering identical with zero width jitter.
    Text(
        annotated,
        fontSize = fontSizeSp.sp,
        lineHeight = lineHeightSp.sp,
        fontWeight = FontWeight.Bold,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RomanizeChip(active: Boolean, onClick: () -> Unit) {
    val p = O
    Row(
        Modifier
            .clip(EdgePill)
            .background(if (active) p.lime.copy(alpha = if (p.dark) 0.16f else 0.24f) else p.raised)
            .border(0.8.dp, if (active) p.limeInk.copy(alpha = 0.36f) else p.hairlineStrong, EdgePill)
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = if (active) "Hide pronunciation" else "Show pronunciation", onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (active) "Romanized" else "Romanize",
            color = if (active) p.limeInk else p.ink,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun LyricsPanel(
    lyrics: Lyrics?,
    loading: Boolean,
    current: Int,
    elapsedMs: Long,
    speed: Float,
    scrubbing: Boolean,
    seekable: Boolean,
    playing: Boolean,
    size: LyricsSize,
    accent: Color,
    translation: LyricsTranslationResult?,
    translating: Boolean,
    translationLanguage: String?,
    onChooseTranslation: () -> Unit,
    onRetryTranslation: () -> Unit,
    modifier: Modifier,
    onSeekLine: (Long) -> Unit,
    onShareLine: (Int) -> Unit,
) {
    val p = O
    val translatedLines = (translation as? LyricsTranslationResult.Translated)?.lines
    val statusText = lyricsTranslationStatus(translationLanguage, translating, translation)
    val canRomanize = remember(lyrics) { lyrics != null && LyricRomanizer.hasNonLatinScript(lyrics) }
    var romanize by remember { mutableStateOf(false) }
    val romanizedLines = remember(lyrics, romanize) {
        if (!romanize || lyrics == null) null
        else lyrics.lines.map { l -> LyricRomanizer.romanize(l.text).takeIf { it.isNotBlank() && it != l.text } }
    }
    Column(modifier) {
        when {
            lyrics != null && lyrics.synced && lyrics.lines.any { it.timeMs != null } -> {
                val list = key(lyrics) { rememberLazyListState() }
                val dragging by list.interactionSource.collectIsDraggedAsState()
                var following by remember(lyrics) { mutableStateOf(true) }
                LaunchedEffect(dragging) { if (dragging) following = false }
                val motion = LocalMotion.current
                val haptics = LocalHapticFeedback.current
                LaunchedEffect(lyrics, current, motion, following, scrubbing) {
                    if (!following || dragging) return@LaunchedEffect
                    val target = current.coerceAtLeast(0)
                    val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
                    if (!motion || scrubbing || row == null) {
                        list.scrollToItem(target)
                    } else if (row.offset != 0) {
                        val here = lyrics.lines[target].timeMs
                        val next = lyrics.lines.getOrNull(target + 1)?.timeMs
                        val duration = if (next != null && here != null)
                            ((next - here) / 3).coerceIn(110L, 345L).toInt() else 310
                        list.animateScrollBy(row.offset.toFloat(), tween(duration))
                    }
                }
                val shareableLine = lyrics.lines.getOrNull(current.coerceAtLeast(0))?.text
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val inset = maxHeight * .34f
                    LazyColumn(state = list, modifier = Modifier.fillMaxSize()
                        .drawWithCache {
                            val edge = if (following) 1f else (1f - 55.dp.toPx() / this.size.height.coerceAtLeast(1f)).coerceIn(.6f, 1f)
                            val fade = Brush.verticalGradient(
                                0f to p.bg.copy(alpha = 0.92f), .09f to Color.Transparent,
                                (edge - .13f) to Color.Transparent, edge to p.bg.copy(alpha = 0.92f),
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(fade)
                            }
                        },
                        contentPadding = PaddingValues(top = inset, bottom = maxHeight * .63f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(lyrics.lines) { index, line ->
                            val active = index == current
                            val dist = if (following) abs(index - current) else 1
                            val time = line.timeMs
                            val tint by animateColorAsState(
                                if (active) accent
                                else p.ink.copy(alpha = (.84f - dist * .16f).coerceAtLeast(.24f)),
                                tween(if (motion) 260 else 0), label = "lyricTint")
                            val scale by animateFloatAsState(
                                if (active || !motion || !following) 1f
                                else (.955f - (dist * .014f).coerceAtMost(.06f)),
                                tween(if (motion) 240 else 0), label = "lyricScale")
                            val translated = translatedLines?.getOrNull(index)?.takeIf { it.isNotBlank() && it != line.text }
                            val romanized = romanizedLines?.getOrNull(index)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        transformOrigin = TransformOrigin(0f, 0.5f)
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .combinedClickable(
                                        onClickLabel = if (seekable && time != null) "Seek to " + clock(time) else "Share lyric card",
                                        onLongClickLabel = "Share lyric card",
                                        onClick = {
                                            if (seekable && time != null) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                following = true
                                                onSeekLine(time)
                                            } else onShareLine(index)
                                        },
                                        onLongClick = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onShareLine(index)
                                        },
                                    )
                                    .padding(vertical = 5.dp, horizontal = 6.dp),
                            ) {
                                if (active && line.words.isNotEmpty()) {
                                    ActiveWordLyricText(
                                        line = line,
                                        elapsed = elapsedMs,
                                        speed = speed,
                                        advancing = playing && !scrubbing,
                                        accent = accent,
                                        upcoming = p.ink.copy(alpha = 0.58f),
                                        fontSizeSp = (size.activeSp + 7).toFloat(),
                                        lineHeightSp = (size.activeSp + 14).toFloat(),
                                    )
                                } else {
                                    Text(
                                        line.text,
                                        color = tint,
                                        fontSize = (size.activeSp + 7).sp,
                                        lineHeight = (size.activeSp + 14).sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                                    )
                                }
                                if (romanized != null) {
                                    Text(
                                        romanized,
                                        color = tint.copy(alpha = (tint.alpha * 0.76f).coerceAtLeast(0.28f)),
                                        fontSize = (if (active) size.activeSp + 1 else size.inactiveSp + 1).sp,
                                        lineHeight = (if (active) size.activeSp + 6 else size.inactiveSp + 7).sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                                if (translated != null) {
                                    Text(
                                        translated,
                                        color = tint.copy(alpha = (tint.alpha * 0.78f).coerceAtLeast(0.28f)),
                                        fontSize = (if (active) size.activeSp + 1 else size.inactiveSp + 1).sp,
                                        lineHeight = (if (active) size.activeSp + 6 else size.inactiveSp + 7).sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(top = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                    Column(
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LyricsTranslationStatus(
                            statusText,
                            translation is LyricsTranslationResult.Unavailable ||
                                translation is LyricsTranslationResult.RateLimited,
                            onRetryTranslation,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.animation.AnimatedVisibility(!following,
                                enter = if (motion) fadeIn() + slideInVertically { it / 3 } else EnterTransition.None,
                                exit = if (motion) fadeOut() else ExitTransition.None) {
                                Row(Modifier
                                    .clip(EdgePill).background(p.lime).clickable { following = true }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("Follow", color = p.onLime, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                            }
                            if (canRomanize) RomanizeChip(romanize) { romanize = !romanize }
                            LyricsTranslateChip(translationLanguage, translating) { onChooseTranslation() }
                            if (!shareableLine.isNullOrBlank()) {
                                Row(Modifier
                                    .clip(EdgePill)
                                    .background(p.lime.copy(alpha = if (p.dark) 0.16f else 0.24f))
                                    .border(0.8.dp, p.limeInk.copy(alpha = 0.36f), EdgePill)
                                    .clickable { onShareLine(current.coerceAtLeast(0)) }
                                    .padding(horizontal = 15.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Symbol(Glyph.Share, tint = p.limeInk, size = 15.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share card", color = p.limeInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
            lyrics != null && lyrics.lines.isNotEmpty() -> Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(lyrics.lines) { index, line ->
                        val translated = translatedLines?.getOrNull(index)?.takeIf { it.isNotBlank() && it != line.text }
                        val romanized = romanizedLines?.getOrNull(index)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(
                                    onClickLabel = "Share lyric card",
                                    onLongClickLabel = "Share lyric card",
                                    onClick = { onShareLine(index) },
                                    onLongClick = { onShareLine(index) },
                                )
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                        ) {
                            Text(
                                line.text,
                                color = p.ink.copy(alpha = 0.86f),
                                fontSize = (size.inactiveSp + 5).sp,
                                lineHeight = (size.inactiveSp + 12).sp,
                            )
                            if (romanized != null) {
                                Text(
                                    romanized,
                                    color = p.sub,
                                    fontSize = (size.inactiveSp + 1).sp,
                                    lineHeight = (size.inactiveSp + 7).sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (translated != null) {
                                Text(
                                    translated,
                                    color = p.sub,
                                    fontSize = (size.inactiveSp + 1).sp,
                                    lineHeight = (size.inactiveSp + 7).sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LyricsTranslationStatus(
                        statusText,
                        translation is LyricsTranslationResult.Unavailable ||
                            translation is LyricsTranslationResult.RateLimited,
                        onRetryTranslation,
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canRomanize) RomanizeChip(romanize) { romanize = !romanize }
                        LyricsTranslateChip(translationLanguage, translating) { onChooseTranslation() }
                    }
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

@Composable
private fun RowScope.PlayerLink(
    icon: Glyph,
    text: String,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(EdgePill).pressScale(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, tint = if (accent) O.limeInk else O.sub, size = 17.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text,
            color = if (accent) O.limeInk else O.ink,
            fontSize = 12.5.sp,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal expect val supportsBlur: Boolean

@Composable
private fun VideoModeScreen(
    track: Track,
    state: Playback,
    engine: AudioEngine,
    accent: Color,
    videoStage: @Composable () -> Unit,
    onExitFullscreen: () -> Unit,
    onSwitchToSong: () -> Unit,
) {
    val motion = LocalMotion.current
    var controlsVisible by remember { mutableStateOf(true) }
    var previewMs by remember(track.id, track.provider) { mutableStateOf<Long?>(null) }
    val displayTime = previewMs ?: state.elapsed
    LaunchedEffect(controlsVisible, state.playing, previewMs) {
        if (controlsVisible && state.playing && previewMs == null) {
            delay(3500L)
            controlsVisible = false
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF050508))
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
            ) { controlsVisible = !controlsVisible },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .aspectRatio(state.videoAspectRatio),
            propagateMinConstraints = true,
            contentAlignment = Alignment.Center,
        ) {
            videoStage()
            if (!state.videoRendered) {
                Cover(track, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                Box(Modifier.fillMaxSize().background(Color(0x80050508)))
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = state.videoError != null,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 54.dp),
            enter = if (motion) fadeIn(tween(180)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(180)) else ExitTransition.None,
        ) {
            Row(
                Modifier
                    .clip(EdgePill)
                    .background(Color(0xE614161D))
                    .clickable(onClick = onSwitchToSong)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(state.videoError.orEmpty(), color = Color(0xFFEAF6FF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("Song", color = LimeFill, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.fillMaxSize(),
            enter = if (motion) fadeIn(tween(200)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(260)) else ExitTransition.None,
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0xB8050508),
                            0.25f to Color.Transparent,
                            0.68f to Color.Transparent,
                            1f to Color(0xD9050508),
                        ),
                    ),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Tool(Glyph.Down, "Exit fullscreen", Color(0xFFEAF6FF), 24.dp, action = onExitFullscreen)
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(track.title, color = Color(0xFFEAF6FF), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist.name, color = Color(0xFFC2C6D6), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier
                            .clip(EdgePill)
                            .background(Color(0x801C1E26))
                            .clickable(onClick = onSwitchToSong)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Song", color = Color(0xFFEAF6FF), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                ) {
                    OrphicSeekBar(
                        positionMs = displayTime,
                        durationMs = state.duration,
                        running = state.playing && !state.buffering,
                        enabled = state.seekable && state.duration > 0,
                        onSeek = { engine.seek(it) },
                        onPreview = { previewMs = it },
                        accent = accent,
                    )
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        Text(clock(displayTime), color = Color(0xFFC8CCE0), fontSize = 12.sp)
                        Text(if (state.duration > 0) clock(state.duration) else "–:––", color = Color(0xFFC8CCE0), fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        Arrangement.Center,
                        Alignment.CenterVertically,
                    ) {
                        Tool(Glyph.Previous, "Previous", Color(0xFFEAF6FF), 28.dp, enabled = state.hasPrevious || state.seekable) {
                            if (state.hasPrevious && state.elapsed <= 3000) engine.previous() else engine.seek(0)
                        }
                        Spacer(Modifier.width(24.dp))
                        Box(
                            Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .background(LimeFill)
                                .pressScale(target = 0.9f, onClick = engine::toggle),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlaybackGlyph(state.playing, Color(0xFF0B0C0E), 28.dp)
                        }
                        Spacer(Modifier.width(24.dp))
                        Tool(Glyph.Next, "Next", Color(0xFFEAF6FF), 28.dp, enabled = state.hasNext) {
                            engine.next()
                        }
                    }
                }
            }
        }
    }
}
