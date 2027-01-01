package org.aura.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import org.aura.core.*
import org.aura.resources.*
import org.jetbrains.compose.resources.Font
import androidx.compose.ui.draw.drawWithCache
import org.jetbrains.compose.resources.imageResource
import kotlin.math.*

/**
 * Orphic's signature palette (kept intact in Dark, paired with a crisp high-contrast Light theme).
 */
internal val LimeFill = Color(0xffb6ff3b)
internal val OnLime = Color(0xff050508)

@Immutable
internal data class OrphicPalette(
    val dark: Boolean,
    val bg: Color,
    val panel: Color,
    val raised: Color,
    val ink: Color,
    val sub: Color,
    val lime: Color,        // accent fill (always #B6FF3B)
    val limeInk: Color,     // readable accent for text/icons on bg/panel surfaces
    val onLime: Color,      // text/icons on top of lime fill
    val panelFill: Color,       // translucent card fill (segmented lists)
    val dock: Color, // frosted floating bar / pill fill
    val sheetBg: Color,     // elevated modal/sheet container
    val hairline: Color,
    val hairlineStrong: Color,
    val shadowColor: Color,
)

private val DarkPalette = OrphicPalette(
    dark = true,
    bg = Color(0xff0b0c0e),
    panel = Color(0xff151619),
    raised = Color(0xff27292d),
    ink = Color(0xfffafaf9),
    sub = Color(0xffa6a8ae),
    lime = LimeFill,
    limeInk = LimeFill,
    onLime = OnLime,
    panelFill = Color(0xff1b1c20).copy(alpha = 0.84f),
    dock = Color(0xff212226),
    sheetBg = Color(0xff191a1e),
    hairline = Color(0xfffafaf9).copy(alpha = 0.08f),
    hairlineStrong = Color(0xfffafaf9).copy(alpha = 0.14f),
    shadowColor = Color.Black.copy(alpha = 0.55f),
)

private val LightPalette = OrphicPalette(
    dark = false,
    bg = Color(0xfff6f6f4),
    panel = Color(0xffffffff),
    raised = Color(0xffe9e9e7),
    ink = Color(0xff0c0d12),
    sub = Color(0xff616266),
    lime = LimeFill,
    limeInk = Color(0xff416c00), // WCAG AA (>4.8:1) on light surfaces
    onLime = OnLime,
    panelFill = Color(0xffffffff).copy(alpha = 0.88f),
    dock = Color(0xffffffff),
    sheetBg = Color(0xfff8f9fc),
    hairline = Color(0xff0c0d12).copy(alpha = 0.08f),
    hairlineStrong = Color(0xff0c0d12).copy(alpha = 0.14f),
    shadowColor = Color(0xff0c0d12).copy(alpha = 0.12f),
)

private val AmoledPalette = DarkPalette.copy(
    bg = Color(0xff000000),
    panel = Color(0xff050507),
    raised = Color(0xff111116),
    panelFill = Color(0xff07070b).copy(alpha = 0.96f),
    dock = Color(0xff09090e),
    sheetBg = Color(0xff07070b),
    hairline = Color(0xfffafaf9).copy(alpha = 0.08f),
    hairlineStrong = Color(0xfffafaf9).copy(alpha = 0.14f),
)

private fun Color.relLuminance(): Double {
    fun chan(v: Float): Double {
        val d = v.toDouble()
        return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * chan(red) + 0.7152 * chan(green) + 0.0722 * chan(blue)
}

private fun contrastRatio(a: Color, b: Color): Double {
    val la = a.relLuminance()
    val lb = b.relLuminance()
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

internal fun pickOnAccent(accent: Color): Color =
    if (contrastRatio(accent, OnLime) >= contrastRatio(accent, Color.White)) OnLime else Color(0xFFFAFAFA)

private fun ensureReadableAccent(accent: Color, bg: Color, dark: Boolean): Color {
    if (contrastRatio(accent, bg) >= 4.5) return accent
    val pole = if (dark) Color.White else Color(0xFF0C0D12)
    var t = 0.12f
    while (t <= 0.92f) {
        val candidate = lerp(accent, pole, t)
        if (contrastRatio(candidate, bg) >= 4.6) return candidate
        t += 0.08f
    }
    return lerp(accent, pole, 0.75f)
}

internal fun paletteWithAccent(base: OrphicPalette, accent: Color): OrphicPalette =
    base.copy(
        lime = accent,
        limeInk = ensureReadableAccent(accent, base.panel, base.dark),
        onLime = pickOnAccent(accent),
    )

internal val LocalPalette = staticCompositionLocalOf { DarkPalette }
internal val LocalMotion = staticCompositionLocalOf { true }
internal val LocalMarquee = staticCompositionLocalOf { true }
private object DisabledHaptics : androidx.compose.ui.hapticfeedback.HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: androidx.compose.ui.hapticfeedback.HapticFeedbackType) = Unit
}
internal val LocalGlass = staticCompositionLocalOf { true }

internal val O: OrphicPalette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

internal val Gut = 20.dp
internal val SegmentGap = 3.dp
internal val SegmentLarge = 21.dp
internal val SegmentSmall = 5.dp
internal val Edge = RoundedCornerShape(12.dp)
internal val EdgeCover = RoundedCornerShape(16.dp)
internal val EdgeSmall = RoundedCornerShape(9.dp)
internal val EdgePill = RoundedCornerShape(50)

internal enum class SegmentPos { Single, First, Middle, Last }

internal fun segmentPos(index: Int, count: Int): SegmentPos = when {
    count <= 1 -> SegmentPos.Single
    index == 0 -> SegmentPos.First
    index == count - 1 -> SegmentPos.Last
    else -> SegmentPos.Middle
}

internal fun segmentShape(pos: SegmentPos): RoundedCornerShape = when (pos) {
    SegmentPos.Single -> RoundedCornerShape(SegmentLarge)
    SegmentPos.First -> RoundedCornerShape(topStart = SegmentLarge, topEnd = SegmentLarge, bottomStart = SegmentSmall, bottomEnd = SegmentSmall)
    SegmentPos.Middle -> RoundedCornerShape(SegmentSmall)
    SegmentPos.Last -> RoundedCornerShape(topStart = SegmentSmall, topEnd = SegmentSmall, bottomStart = SegmentLarge, bottomEnd = SegmentLarge)
}

/**
 * Tactile whole-card press compression (spring-damped when motion is allowed; instant snap otherwise).
 * Place BEFORE [surfacePanel] so background, border and content scale together cleanly.
 */
@Composable
internal fun Modifier.pressScale(
    enabled: Boolean = true,
    target: Float = 0.97f,
    onClickLabel: String? = null,
    onClick: () -> Unit,
): Modifier {
    val motion = LocalMotion.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) target else 1f,
        animationSpec = if (motion) spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium) else snap(),
        label = "pressScale",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            enabled = enabled,
            onClickLabel = onClickLabel,
            onClick = onClick,
        )
}

private fun segmentAlphas(pos: SegmentPos, dark: Boolean): Pair<Float, Float> {
    val boost = if (dark) 1f else 0.72f
    return when (pos) {
        SegmentPos.Single -> (0.20f * boost) to (0.04f * boost)
        SegmentPos.First -> (0.20f * boost) to (0.08f * boost)
        SegmentPos.Middle -> (0.08f * boost) to (0.08f * boost)
        SegmentPos.Last -> (0.08f * boost) to (0.04f * boost)
    }
}

@Composable
internal fun Modifier.surfacePanel(
    pos: SegmentPos = SegmentPos.Single,
    active: Boolean = false,
    shape: Shape = segmentShape(pos),
    fill: Color? = null,
    bordered: Boolean = true,
): Modifier {
    val p = O
    val glass = LocalGlass.current
    val fallbackFill = if (glass) p.panelFill else p.panel
    val baseFill = fill ?: if (active) p.lime.copy(alpha = if (p.dark) 0.13f else 0.22f) else fallbackFill
    val base = clip(shape).background(baseFill)
    if (!bordered) return base
    val (topA, botA) = segmentAlphas(pos, p.dark)
    val rimColor = if (active) p.limeInk else if (p.dark) p.ink else Color(0xff0c0d12)
    val rimBrush = Brush.verticalGradient(
        0f to rimColor.copy(alpha = if (active) topA.coerceAtLeast(0.28f) else topA),
        1f to rimColor.copy(alpha = if (active) botA.coerceAtLeast(0.12f) else botA),
    )
    return base.border(0.7.dp, rimBrush, shape)
}

@Composable
internal fun Modifier.dockSurface(shape: Shape = EdgePill, elevation: Dp = 8.dp): Modifier {
    val p = O
    val glass = LocalGlass.current
    val surfaceAlpha = if (!glass) 1f else if (p.dark) .985f else .99f
    val sheenTop = if (!glass) 0f else if (p.dark) .09f else .52f
    val sheenBot = if (!glass) 0f else if (p.dark) .16f else .03f
    return shadow(elevation, shape, ambientColor = p.shadowColor, spotColor = p.shadowColor)
        .clip(shape).background(p.dock.copy(alpha = surfaceAlpha))
        .background(
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = sheenTop),
                0.5f to Color.Transparent,
                1f to Color.Black.copy(alpha = sheenBot),
            )
        )
        .border(
            0.8.dp,
            Brush.verticalGradient(
                0f to p.ink.copy(alpha = if (p.dark) .22f else .14f),
                1f to p.ink.copy(alpha = if (p.dark) .06f else .08f),
            ),
            shape,
        )
}

@Composable
internal fun IconBadge(
    icon: Glyph,
    active: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 42.dp,
) {
    val p = O
    val shape = RoundedCornerShape(13.dp)
    val tint = when {
        !enabled -> p.sub.copy(alpha = 0.42f)
        active -> p.limeInk
        else -> p.ink.copy(alpha = 0.88f)
    }
    val bg = when {
        active -> p.lime.copy(alpha = if (p.dark) 0.14f else 0.24f)
        else -> p.raised.copy(alpha = if (p.dark) 0.72f else 0.85f)
    }
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .border(0.7.dp, if (active) p.limeInk.copy(alpha = 0.26f) else p.hairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(icon, tint = tint, size = size * 0.48f)
    }
}

internal fun plural(count: Long, singular: String, pluralForm: String = "${singular}s"): String =
    "$count ${if (count == 1L) singular else pluralForm}"

internal fun plural(count: Int, singular: String, pluralForm: String = "${singular}s"): String =
    plural(count.toLong(), singular, pluralForm)

@Composable internal fun Theme(
    dark: Boolean,
    motion: Boolean,
    amoled: Boolean = false,
    marquee: Boolean = true,
    accent: AccentPreset = AccentPreset.Lime,
    customAccentHex: String? = null,
    glass: Boolean = true,
    haptics: Boolean = true,
    content: @Composable () -> Unit,
) {
    val accentColor = remember(accent, customAccentHex) { Color(resolveAccentArgb(accent, customAccentHex)) }
    val palette = remember(dark, amoled, accentColor) {
        val base = when {
            dark && amoled -> AmoledPalette
            dark -> DarkPalette
            else -> LightPalette
        }
        paletteWithAccent(base, accentColor)
    }
    val scheme = if (dark) {
        darkColorScheme(
            primary = palette.lime, onPrimary = palette.onLime, background = palette.bg,
            surface = palette.panel, onSurface = palette.ink, onBackground = palette.ink,
            onSurfaceVariant = palette.sub, surfaceContainer = palette.raised,
            secondaryContainer = palette.raised, secondary = palette.sub, onSecondary = palette.onLime,
            surfaceVariant = palette.raised, outline = palette.sub.copy(alpha = 0.45f),
            outlineVariant = palette.hairline, surfaceContainerHigh = palette.sheetBg,
            error = palette.ink, primaryContainer = palette.lime, onPrimaryContainer = palette.onLime,
        )
    } else {
        lightColorScheme(
            primary = palette.limeInk, onPrimary = Color.White, background = palette.bg,
            surface = palette.panel, onSurface = palette.ink, onBackground = palette.ink,
            onSurfaceVariant = palette.sub, surfaceContainer = palette.raised,
            secondaryContainer = palette.raised, secondary = palette.sub, onSecondary = Color.White,
            surfaceVariant = palette.raised, outline = palette.sub.copy(alpha = 0.4f),
            outlineVariant = palette.hairline, surfaceContainerHigh = palette.sheetBg,
            error = palette.ink, primaryContainer = palette.lime, onPrimaryContainer = palette.onLime,
        )
    }
    val family = FontFamily(Font(Res.font.outfit), Font(Res.font.outfit_semibold, FontWeight.SemiBold))
    val style = TextStyle(fontFamily = family, fontSize = 15.sp, lineHeight = 20.sp)
    val label = style.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalMotion provides motion,
        LocalMarquee provides marquee,
        androidx.compose.ui.platform.LocalHapticFeedback provides
            if (haptics) androidx.compose.ui.platform.LocalHapticFeedback.current else DisabledHaptics,
        LocalGlass provides glass,
        LocalContentColor provides palette.ink,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(
                bodyLarge = style,
                bodyMedium = style,
                labelLarge = label,
                labelMedium = label,
                titleLarge = style.copy(fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
            ),
            content = content,
        )
    }
}

@Composable internal fun Heading(text: String, size: Int = 27, modifier: Modifier = Modifier, pixel: Boolean = false) {
    Text(
        text,
        modifier.semantics { heading() },
        fontFamily = if (pixel) FontFamily(Font(Res.font.pixelifysans)) else null,
        fontWeight = if (pixel) FontWeight.Bold else FontWeight.SemiBold,
        letterSpacing = if (pixel) 0.4.sp else (-0.022f * size).sp,
        color = O.ink,
        fontSize = size.sp,
        lineHeight = (size + 4).sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable internal fun Label(
    text: String,
    color: Color = O.sub,
    modifier: Modifier = Modifier,
    tabular: Boolean = false,
) {
    Text(
        text,
        modifier,
        color,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = if (tabular) LocalTextStyle.current.copy(fontFeatureSettings = "tnum") else LocalTextStyle.current,
    )
}

@Composable internal fun Caption(text: String, color: Color = O.sub, tabular: Boolean = false) {
    Text(
        text.uppercase(),
        color = color,
        fontFamily = FontFamily(Font(Res.font.pixelifysans)),
        letterSpacing = 1.sp,
        fontSize = 13.sp,
        lineHeight = 14.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = if (tabular) LocalTextStyle.current.copy(fontFeatureSettings = "tnum") else LocalTextStyle.current,
    )
}

@Composable internal fun Badge(text: String, color: Color? = null, background: Color? = null) {
    val p = O
    Text(
        text.uppercase(),
        modifier = Modifier
            .background(background ?: p.raised, EdgeSmall)
            .border(0.8.dp, p.hairline, EdgeSmall)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = color ?: p.sub,
        fontSize = 9.sp,
        lineHeight = 12.sp,
        letterSpacing = 1.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// Draw directly from the supplied brand sheet; tint the white lettering to dark ink on Light theme.
@Composable internal fun Brand(overArt: Boolean = false) {
    val dark = O.dark || overArt
    val sheet = imageResource(Res.drawable.orphic)
    val note = imageResource(Res.drawable.note)
    val p = O
    if (dark) {
        Canvas(Modifier.size(111.dp, 30.dp).semantics { contentDescription = "Orphic" }) {
            drawImage(
                note, IntOffset(317, 252), IntSize(390, 520), IntOffset(0, 3.dp.roundToPx()),
                IntSize(18.dp.roundToPx(), 24.dp.roundToPx()), filterQuality = FilterQuality.Medium, blendMode = BlendMode.Screen,
            )
            drawImage(
                sheet, IntOffset(1188, 340), IntSize(864, 210), IntOffset(26.dp.roundToPx(), 5.dp.roundToPx()),
                IntSize(85.dp.roundToPx(), 21.dp.roundToPx()), filterQuality = FilterQuality.Medium, blendMode = BlendMode.Screen,
            )
        }
    } else {
        // On Light theme render the crisp pixel note badge + Pixelify Sans wordmark with lime dot for clean contrast.
        Row(
            Modifier.height(38.dp).semantics { contentDescription = "Orphic" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xff050508)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(16.dp, 22.dp)) {
                    drawImage(
                        note, IntOffset(317, 252), IntSize(390, 520), IntOffset.Zero,
                        IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium,
                    )
                }
            }
            Spacer(Modifier.width(9.dp))
            Text(
                "orphic",
                fontFamily = FontFamily(Font(Res.font.pixelifysans)),
                color = p.ink,
                fontSize = 26.sp,
                lineHeight = 28.sp,
            )
            Box(
                Modifier
                    .padding(start = 2.dp, top = 12.dp)
                    .size(5.dp)
                    .background(p.limeInk, RoundedCornerShape(1.dp))
            )
        }
    }
}

internal enum class Glyph {
    Play, Pause, Previous, Next, Add, Remove, Library, Queue, Down, Up, Search,
    Home, Gear, Heart, Saved, More, Back, Right, Repeat, Shuffle, Lyrics, Bars, Folder,
    Check, History, Sun, Moon, Spark, Timer, Speed, Fullscreen, CardView, Volume, VolumeMute,
    Edit, Drag, Trash, Tune, Share, Mail, Download
}

@Composable internal fun Tool(
    icon: Glyph,
    description: String,
    tint: Color = O.ink,
    size: Dp = 22.dp,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    IconButton(action, enabled = enabled) {
        Symbol(icon, description, if (enabled) tint else O.sub.copy(alpha = 0.35f), size)
    }
}

@Composable internal fun Symbol(icon: Glyph, description: String = "", tint: Color = O.ink, size: Dp = 24.dp) {
    Canvas(
        Modifier.size(size).then(
            if (description.isBlank()) Modifier else Modifier.semantics { contentDescription = description }
        )
    ) {
        val u = this.size.width / 24
        scale(u, u, Offset.Zero) {
            val stroke = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun path(vararg points: Float, solid: Boolean = false, close: Boolean = false) {
                val p = Path().apply {
                    moveTo(points[0], points[1])
                    for (i in 2 until points.size step 2) lineTo(points[i], points[i + 1])
                    if (close) close()
                }
                drawPath(p, tint, style = if (solid) Fill else stroke)
            }
            fun circle(x: Float, y: Float, r: Float) = drawCircle(tint, r, Offset(x, y), style = stroke)
            when (icon) {
                Glyph.Play -> path(6.5f, 3.5f, 19.5f, 12f, 6.5f, 20.5f, solid = true, close = true)
                Glyph.Pause -> {
                    drawRoundRect(tint, Offset(5.5f, 4f), Size(4.5f, 16f), CornerRadius(1.4f, 1.4f))
                    drawRoundRect(tint, Offset(14f, 4f), Size(4.5f, 16f), CornerRadius(1.4f, 1.4f))
                }
                Glyph.Previous -> {
                    path(5.5f, 5f, 5.5f, 19f)
                    path(18.5f, 4.5f, 7.5f, 12f, 18.5f, 19.5f, solid = true, close = true)
                }
                Glyph.Next -> {
                    path(18.5f, 5f, 18.5f, 19f)
                    path(5.5f, 4.5f, 16.5f, 12f, 5.5f, 19.5f, solid = true, close = true)
                }
                Glyph.Add -> { path(12f, 5f, 12f, 19f); path(5f, 12f, 19f, 12f) }
                Glyph.Remove -> { path(6.5f, 6.5f, 17.5f, 17.5f); path(6.5f, 17.5f, 17.5f, 6.5f) }
                Glyph.Down -> path(5.5f, 9f, 12f, 15.5f, 18.5f, 9f)
                Glyph.Up -> path(5.5f, 15f, 12f, 8.5f, 18.5f, 15f)
                Glyph.Back -> { path(10f, 5.5f, 3.5f, 12f, 10f, 18.5f); path(3.5f, 12f, 20.5f, 12f) }
                Glyph.Right -> path(9f, 5.5f, 15.5f, 12f, 9f, 18.5f)
                Glyph.Library -> { path(4f, 4.5f, 4f, 19.5f); path(9f, 4.5f, 9f, 19.5f); path(14f, 5.5f, 19.5f, 19.5f) }
                Glyph.Queue -> {
                    path(3f, 5.5f, 21f, 5.5f)
                    path(3f, 12f, 11.5f, 12f)
                    path(3f, 18.5f, 11.5f, 18.5f)
                    path(15.5f, 10.5f, 21.5f, 15f, 15.5f, 19.5f, solid = true, close = true)
                }
                Glyph.Search -> { circle(10.5f, 10.5f, 6.5f); path(15.5f, 15.5f, 20.5f, 20.5f) }
                Glyph.Home -> path(3.5f, 10.5f, 12f, 3.5f, 20.5f, 10.5f, 20.5f, 20.5f, 14.5f, 20.5f, 14.5f, 14f, 9.5f, 14f, 9.5f, 20.5f, 3.5f, 20.5f, close = true)
                Glyph.Gear -> {
                    circle(12f, 12f, 3.1f)
                    circle(12f, 12f, 7.0f)
                    repeat(8) { i ->
                        val angle = i * PI / 4.0
                        val x1 = 12f + cos(angle).toFloat() * 7.2f
                        val y1 = 12f + sin(angle).toFloat() * 7.2f
                        val x2 = 12f + cos(angle).toFloat() * 9.8f
                        val y2 = 12f + sin(angle).toFloat() * 9.8f
                        drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = 2.3f, cap = StrokeCap.Round)
                    }
                }
                Glyph.Heart, Glyph.Saved -> drawPath(
                    Path().apply {
                        moveTo(12f, 20.5f)
                        lineTo(4.2f, 12.8f)
                        cubicTo(-1.2f, 6f, 6.8f, 0.5f, 12f, 7f)
                        cubicTo(17.2f, 0.5f, 25.2f, 6f, 19.8f, 12.8f)
                        close()
                    },
                    tint,
                    style = if (icon == Glyph.Saved) Fill else stroke,
                )
                Glyph.More -> repeat(3) { drawCircle(tint, 1.55f, Offset(12f, 5.5f + 6.5f * it)) }
                Glyph.Repeat -> {
                    path(3.5f, 11f, 3.5f, 6.5f, 20f, 6.5f, 17f, 3.5f)
                    path(20f, 6.5f, 17f, 9.5f)
                    path(20.5f, 13f, 20.5f, 17.5f, 4f, 17.5f, 7f, 20.5f)
                    path(4f, 17.5f, 7f, 14.5f)
                }
                Glyph.Shuffle -> {
                    path(3f, 6.5f, 7.5f, 6.5f, 16f, 17.5f, 20.5f, 17.5f)
                    path(17.5f, 14.5f, 20.5f, 17.5f, 17.5f, 20.5f)
                    path(3f, 17.5f, 7.5f, 17.5f, 10.2f, 14f)
                    path(13.8f, 10f, 16f, 6.5f, 20.5f, 6.5f)
                    path(17.5f, 3.5f, 20.5f, 6.5f, 17.5f, 9.5f)
                }
                Glyph.Lyrics -> {
                    path(3.5f, 4f, 20.5f, 4f, 20.5f, 16.5f, 10f, 16.5f, 5.5f, 20.5f, 5.5f, 16.5f, 3.5f, 16.5f, close = true)
                    path(7.5f, 8.8f, 16.5f, 8.8f)
                    path(7.5f, 12.6f, 13.5f, 12.6f)
                }
                Glyph.Bars -> listOf(6, 14, 20, 10, 16).forEachIndexed { i, h ->
                    drawRoundRect(
                        tint,
                        Offset(2f + i * 4.5f, 12f - h / 2f),
                        Size(2.6f, h.toFloat()),
                        CornerRadius(1.2f, 1.2f),
                    )
                }
                Glyph.Folder -> path(2.5f, 5.5f, 9.5f, 5.5f, 11.8f, 8.2f, 21.5f, 8.2f, 21.5f, 19.5f, 2.5f, 19.5f, close = true)
                Glyph.Check -> path(4.5f, 12.5f, 10f, 18f, 20f, 6.5f)
                Glyph.History -> {
                    drawArc(tint, -45f, 300f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    path(4f, 4.5f, 4f, 9.5f, 9f, 9.5f)
                    path(12f, 8f, 12f, 12.5f, 15.2f, 14.5f)
                }
                Glyph.Sun -> {
                    circle(12f, 12f, 4.2f)
                    repeat(8) { i ->
                        val a = i * PI / 4.0
                        drawLine(
                            tint,
                            Offset(12f + cos(a).toFloat() * 6.8f, 12f + sin(a).toFloat() * 6.8f),
                            Offset(12f + cos(a).toFloat() * 9.5f, 12f + sin(a).toFloat() * 9.5f),
                            strokeWidth = 1.8f, cap = StrokeCap.Round,
                        )
                    }
                }
                Glyph.Moon -> {
                    val p = Path().apply {
                        moveTo(19.5f, 14.5f)
                        cubicTo(15f, 15f, 10f, 10f, 10.5f, 4.5f)
                        cubicTo(5.5f, 5.5f, 3f, 10.5f, 4.8f, 15.2f)
                        cubicTo(6.6f, 19.8f, 12f, 21.5f, 16.5f, 19f)
                        cubicTo(18f, 18f, 19f, 16.4f, 19.5f, 14.5f)
                        close()
                    }
                    drawPath(p, tint, style = stroke)
                }
                Glyph.Spark -> {
                    val p = Path().apply {
                        moveTo(12f, 2.5f)
                        lineTo(14.5f, 9.5f)
                        lineTo(21.5f, 12f)
                        lineTo(14.5f, 14.5f)
                        lineTo(12f, 21.5f)
                        lineTo(9.5f, 14.5f)
                        lineTo(2.5f, 12f)
                        lineTo(9.5f, 9.5f)
                        close()
                    }
                    drawPath(p, tint, style = stroke)
                }
                Glyph.Timer -> {
                    circle(12f, 13f, 7.5f)
                    path(9.5f, 2.5f, 14.5f, 2.5f)
                    path(12f, 2.5f, 12f, 5.5f)
                    path(12f, 9.5f, 12f, 13.2f, 14.8f, 14.8f)
                }
                Glyph.Speed -> {
                    drawArc(tint, 140f, 260f, false, Offset(3.5f, 4.5f), Size(17f, 17f), style = stroke)
                    path(12f, 13f, 16.5f, 8.5f)
                    drawCircle(tint, 1.5f, Offset(12f, 13f))
                }
                Glyph.Fullscreen -> {
                    path(4f, 9f, 4f, 4f, 9f, 4f)
                    path(15f, 4f, 20f, 4f, 20f, 9f)
                    path(20f, 15f, 20f, 20f, 15f, 20f)
                    path(9f, 20f, 4f, 20f, 4f, 15f)
                }
                Glyph.CardView -> {
                    drawRoundRect(tint, Offset(4f, 3.5f), Size(16f, 12f), CornerRadius(2.5f, 2.5f), style = stroke)
                    path(6f, 19.5f, 18f, 19.5f)
                }
                Glyph.Volume -> {
                    path(3.5f, 9.5f, 7.5f, 9.5f, 12f, 5.5f, 12f, 18.5f, 7.5f, 14.5f, 3.5f, 14.5f, close = true)
                    drawArc(tint, -45f, 90f, false, Offset(11.5f, 8.5f), Size(6f, 7f), style = stroke)
                    drawArc(tint, -50f, 100f, false, Offset(13.5f, 6f), Size(7f, 12f), style = stroke)
                }
                Glyph.VolumeMute -> {
                    path(3.5f, 9.5f, 7.5f, 9.5f, 12f, 5.5f, 12f, 18.5f, 7.5f, 14.5f, 3.5f, 14.5f, close = true)
                    path(15.5f, 9f, 21f, 15f)
                    path(21f, 9f, 15.5f, 15f)
                }
                Glyph.Tune -> {
                    path(3f, 7f, 6f, 7f)
                    path(12f, 7f, 21f, 7f)
                    circle(9f, 7f, 3f)
                    path(3f, 17f, 12f, 17f)
                    path(18f, 17f, 21f, 17f)
                    circle(15f, 17f, 3f)
                }
                Glyph.Share -> {
                    path(12f, 14f, 12f, 4f)
                    path(8f, 8f, 12f, 4f, 16f, 8f)
                    path(5f, 13f, 5f, 19f, 19f, 19f, 19f, 13f)
                }
                Glyph.Mail -> {
                    drawRoundRect(tint, Offset(3.5f, 5.5f), Size(17f, 13f), CornerRadius(2.4f, 2.4f), style = stroke)
                    path(4f, 6.5f, 12f, 13f, 20f, 6.5f)
                }
                Glyph.Download -> {
                    path(12f, 4f, 12f, 14.5f)
                    path(7.5f, 10.5f, 12f, 15f, 16.5f, 10.5f)
                    path(4.5f, 19.5f, 19.5f, 19.5f)
                }
                Glyph.Edit -> {
                    path(4f, 20f, 8.5f, 19f, 19.5f, 8f, 16f, 4.5f, 5f, 15.5f, close = true)
                    path(13.5f, 7f, 17f, 10.5f)
                }
                Glyph.Drag -> {
                    path(5f, 8f, 19f, 8f)
                    path(5f, 12f, 19f, 12f)
                    path(5f, 16f, 19f, 16f)
                }
                Glyph.Trash -> {
                    path(4f, 7f, 20f, 7f)
                    path(9f, 7f, 9f, 4.5f, 15f, 4.5f, 15f, 7f)
                    path(6.5f, 7f, 7.5f, 19.5f, 16.5f, 19.5f, 17.5f, 7f)
                    path(10.5f, 11f, 10.5f, 16f)
                    path(13.5f, 11f, 13.5f, 16f)
                }
            }
        }
    }
}

@Composable internal fun Cover(track: Track, modifier: Modifier, shape: Shape = Edge) =
    Sleeve(track.artwork, track.title, modifier, shape)

@Composable internal fun Sleeve(url: String?, key: String, modifier: Modifier, shape: Shape = Edge) {
    val p = O
    Box(modifier.clip(shape).background(p.raised).border(0.8.dp, p.hairline, shape)) {
        var failed by remember(url) { mutableStateOf(false) }
        // Draw CoverPrint behind AsyncImage so loading or slow thumbnails never look like blank grey boxes.
        CoverPrint(key.hashCode().ushr(1), Modifier.matchParentSize())
        if (!url.isNullOrBlank() && !failed) {
            AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                onError = { failed = true })
        }
    }
}

internal fun clock(ms: Long) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"

@Composable internal fun Section(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Heading(title, 22, Modifier.weight(1f))
        if (action != null && onAction != null) {
            TextButton(onAction, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text(action, color = O.limeInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable internal fun Empty(
    icon: Glyph,
    title: String,
    detail: String,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = O
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp).background(p.panelFill, EdgePill), contentAlignment = Alignment.Center) {
            Symbol(icon, tint = p.limeInk, size = 28.dp)
        }
        Heading(title, 22, Modifier.padding(top = 16.dp, bottom = 6.dp))
        Text(detail, color = p.sub, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .pressScale(onClick = onAction)
                    .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.lime)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(action, color = p.onLime, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }
}

@Composable internal fun Notice(text: String, action: String, click: () -> Unit) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .dockSurface(RoundedCornerShape(16.dp), elevation = 6.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                .width(3.5.dp)
                .fillMaxHeight()
                .clip(EdgePill)
                .background(p.lime)
        )
        Text(
            text,
            Modifier.weight(1f).padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            color = p.ink,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        TextButton(click, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(action, color = p.limeInk, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

/**
 * Shared setting with a full-width toggle target, matte squircle icon badge and YDS group lighting.
 */
@Composable internal fun SettingsSwitchRow(
    icon: Glyph,
    title: String,
    subtitle: String,
    checked: Boolean,
    pos: SegmentPos,
    onChange: (Boolean) -> Unit,
) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 70.dp)
            .surfacePanel(pos)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, active = checked)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            Text(title, color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        val position by animateFloatAsState(if (checked) 1f else 0f,
            tween(if (LocalMotion.current) 160 else 0), label = "switchPosition")
        Canvas(Modifier.size(44.dp, 26.dp)) {
            val radius = size.height / 2f
            val fraction = if (layoutDirection == LayoutDirection.Rtl) 1f - position else position
            drawRoundRect(lerp(p.raised, p.lime, position), cornerRadius = CornerRadius(radius))
            drawRoundRect(
                if (checked) Color.Transparent else p.hairlineStrong,
                cornerRadius = CornerRadius(radius),
                style = Stroke(0.8.dp.toPx()),
            )
            drawCircle(lerp(p.sub, p.onLime, position), radius - 3.5.dp.toPx(),
                Offset(radius + (size.width - size.height) * fraction, radius))
        }
    }
}

/**
 * Reusable segmented glass navigation/action row displaying a matte icon badge, value + chevron.
 */
@Composable internal fun SettingsValueRow(
    icon: Glyph,
    title: String,
    subtitle: String,
    value: String? = null,
    pos: SegmentPos,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = O
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 70.dp)
            .pressScale(enabled = enabled, target = 0.965f, onClick = onClick)
            .surfacePanel(pos)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, active = false, enabled = enabled)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            Text(title, color = if (enabled) p.ink else p.sub, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (value != null) {
            Text(
                value,
                color = if (enabled) p.limeInk else p.sub.copy(alpha = 0.5f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(end = 6.dp),
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            )
        }
        Symbol(Glyph.Right, tint = p.sub.copy(alpha = if (enabled) 0.72f else 0.3f), size = 18.dp)
    }
}

/**
 * Single-choice YDS segmented glass sheet with subtle top accent wash.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun <T> OptionSheet(
    title: String,
    items: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Box(
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(
                    0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.06f),
                    0.35f to Color.Transparent,
                )
            )
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Gut).padding(bottom = 26.dp)) {
                Heading(title, 22, Modifier.padding(vertical = 10.dp))
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    items.forEachIndexed { idx, (value, label) ->
                        val isSelected = value == selected
                        val pos = segmentPos(idx, items.size)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressScale(target = 0.97f) { onSelect(value); onDismiss() }
                                .surfacePanel(pos, active = isSelected)
                                .padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                label,
                                Modifier.weight(1f),
                                color = p.ink,
                                fontSize = 15.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            if (isSelected) Symbol(Glyph.Check, "Selected", p.limeInk, 19.dp)
                        }
                    }
                }
            }
        }
    }
}

// Original abstract prints for unillustrated music and browsing by mood.
// Build paths at the actual display size and reuse them between frames.
private val inks = listOf(
    listOf(Color(0xff651435), Color(0xfff5503d), Color(0xffffdf86)),
    listOf(Color(0xff102843), Color(0xff3671ff), Color(0xff96fff2)),
    listOf(Color(0xff2d195e), Color(0xff816de5), Color(0xffffccec)),
    listOf(Color(0xff003532), Color(0xff00b58c), Color(0xffd3ff62)),
    listOf(Color(0xff580731), Color(0xffec4381), Color(0xffffb6a0)),
    listOf(Color(0xff260e4a), Color(0xff9136ca), Color(0xffff9064)),
)

@Composable internal fun CoverPrint(seed: Int, modifier: Modifier) {
    Box(modifier.clip(RectangleShape).drawWithCache {
        val colors = inks[seed % inks.size]
        val ground = Brush.linearGradient(colors.reversed(), Offset.Zero, Offset(size.width, size.height))
        val w = size.width
        val h = size.height
        val waves = List(4) { index ->
            val y = h * (.18f + index * .21f)
            val depth = h * (.42f + (seed % 9) * .055f)
            val wave = Path().apply {
                moveTo(-w * .1f, y)
                cubicTo(w * .35f, y + depth, w * .5f, y - depth, w * 1.1f, y - h * .08f)
                lineTo(w * 1.1f, h * 1.2f)
                lineTo(-w * .1f, h * 1.2f)
                close()
            }
            wave to Brush.linearGradient(listOf(colors[0], colors[1], colors[2], colors[0]),
                Offset(0f, y), Offset(w, y + h * (.4f - .21f * index)))
        }
        onDrawBehind {
            drawRect(ground)
            waves.forEach { (path, brush) -> drawPath(path, brush) }
        }
    })
}
