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
import org.jetbrains.compose.resources.painterResource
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
    bg = Color(0xff090912),
    panel = Color(0xff131320),
    raised = Color(0xff202033),
    ink = Color(0xfff6f5ff),
    sub = Color(0xffafadc8),
    lime = LimeFill,
    limeInk = LimeFill,
    onLime = OnLime,
    panelFill = Color(0xff161623).copy(alpha = 0.84f),
    dock = Color(0xff141421),
    sheetBg = Color(0xff16161e),
    hairline = Color(0xfff6f5ff).copy(alpha = 0.08f),
    hairlineStrong = Color(0xfff6f5ff).copy(alpha = 0.14f),
    shadowColor = Color.Black.copy(alpha = 0.55f),
)

private val LightPalette = OrphicPalette(
    dark = false,
    bg = Color(0xfff3f4f8),
    panel = Color(0xffffffff),
    raised = Color(0xffe7e9f2),
    ink = Color(0xff0c0d12),
    sub = Color(0xff595570),
    lime = LimeFill,
    limeInk = Color(0xff4c7c00), // WCAG AA (>4.8:1) on light surfaces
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
    panel = Color(0xff08080b),
    raised = Color(0xff14141a),
    panelFill = Color(0xff09090d).copy(alpha = 0.94f),
    dock = Color(0xff0c0c12),
    sheetBg = Color(0xff0b0b10),
    hairline = Color(0xfff6f5ff).copy(alpha = 0.07f),
    hairlineStrong = Color(0xfff6f5ff).copy(alpha = 0.12f),
)

// Illustration colours only. All interactive elements use the theme's fixed lime.
private val sleeveTints = listOf(LimeFill, Color(0xff46e8ff), Color(0xffff786b), Color(0xffb794ff))
internal fun artworkTint(index: Int) = sleeveTints[index % sleeveTints.size]

internal val LocalPalette = staticCompositionLocalOf { DarkPalette }
internal val LocalMotion = staticCompositionLocalOf { true }
internal val LocalMarquee = staticCompositionLocalOf { true }

internal val O: OrphicPalette
    @Composable @ReadOnlyComposable get() = LocalPalette.current

// Geometry tokens (YDS-inspired segmented glass structure with Orphic restraint)
internal val Gut = 18.dp
internal val SegmentGap = 3.dp
internal val SegmentLarge = 12.dp
internal val SegmentSmall = 3.dp
internal val Edge = RoundedCornerShape(6.dp)
internal val EdgeCover = RoundedCornerShape(7.dp)
internal val EdgeSmall = RoundedCornerShape(5.dp)
internal val EdgePill = RoundedCornerShape(12.dp)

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
        animationSpec = if (motion) spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium) else snap(),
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

@Composable
internal fun Modifier.surfacePanel(
    pos: SegmentPos = SegmentPos.Single,
    active: Boolean = false,
    shape: Shape = segmentShape(pos),
    fill: Color? = null,
): Modifier {
    val p = O
    return clip(shape).background(fill ?: if (active) p.lime.copy(alpha = 0.12f) else p.panelFill)
}

@Composable
internal fun Modifier.dockSurface(shape: Shape = EdgePill, elevation: Dp = 8.dp): Modifier {
    val p = O
    return shadow(elevation, shape, ambientColor = p.shadowColor, spotColor = p.shadowColor)
        .clip(shape).background(p.dock)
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
    content: @Composable () -> Unit,
) {
    val palette = when {
        dark && amoled -> AmoledPalette
        dark -> DarkPalette
        else -> LightPalette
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

@Composable internal fun Heading(text: String, size: Int = 27, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.semantics { heading() },
        fontFamily = FontFamily(Font(Res.font.pixelifysans)),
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
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.5.sp,
        fontSize = 10.sp,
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
    Check, History, Sun, Moon, Spark, Timer, Speed, Fullscreen, CardView, Volume,
    Edit, Drag, Trash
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
        // Seed each missing sleeve with its own clean twilight landscape (zero subpixel striping).
        val seed = (key.hashCode() * 2654435761L).ushr(16).toInt().ushr(1)
        val dusk = artworkTint(key.hashCode().ushr(1) xor seed)
        Canvas(Modifier.matchParentSize().graphicsLayer()) {
            val cols = 64
            val step = size.maxDimension / cols.toFloat()
            val left = (size.width - step * cols) / 2f
            val overlap = 1.35f
            fun block(x: Int, y: Int, w: Int, h: Int, color: Color) {
                if (w <= 0 || h <= 0) return
                drawRect(
                    color,
                    Offset(left + x * step - 0.25f, y * step - 0.25f),
                    Size(w * step + overlap, h * step + overlap),
                )
            }
            drawRect(
                Brush.verticalGradient(
                    0f to Color(0xff0d0d16),
                    0.55f to lerp(Color(0xff19192b), dusk, 0.32f),
                    1f to Color(0xff08080e),
                )
            )
            repeat(32) { i ->
                val sx = (seed % 67 + i * 29) % cols
                val sy = (seed % 19 + i * i * 3) % 30
                val alpha = if (i % 5 == 0) 0.78f else 0.35f
                block(sx, sy, 1, 1, Color(0xfff6f5ff).copy(alpha = alpha))
            }
            val moon = 14 + seed / 31 % 36
            for (y in -12..12) {
                val half = sqrt((144 - y * y).coerceAtLeast(0).toFloat()).toInt()
                block(moon - half, 19 + y, half * 2, 1, Color(0xfff6f5ff).copy(alpha = 0.08f))
            }
            for (y in -8..8) {
                val half = sqrt((68 - y * y).coerceAtLeast(0).toFloat()).toInt()
                block(moon - half, 19 + y, half * 2, 1, lerp(Color(0xfff6f5ff), dusk, 0.32f))
            }
            for (x in 0 until cols) {
                val ridge = 27 + (6 * sin(x * 0.16 + seed % 17) + 2 * sin(x * 0.49)).toInt()
                block(x, ridge, 1, 46 - ridge, lerp(Color(0xff19192b), dusk, 0.20f))
            }
            for (x in 0 until cols) {
                val near = 34 + (5 * cos(x * 0.15 + seed % 11) + 2 * sin(x * 0.31)).toInt()
                block(x, near, 1, 46 - near, lerp(Color(0xff131320), dusk, 0.09f))
            }
            block(0, 44, cols, 21, Color(0xff0b0b12))
            repeat(9) { i ->
                val w = (10 - i).coerceAtLeast(2)
                val shift = ((seed + i * 3) % 3) - 1
                block(moon - w / 2 + shift, 46 + i * 2, w, 1, Color(0xffafadc8).copy(alpha = 0.52f - i * 0.045f))
            }
            for (x in 0 until cols) {
                val shore = 63 - abs(x - cols / 2) / 3 + (1.5f * sin(x * 0.29)).toInt()
                block(x, shore, 1, 65 - shore, Color(0xff050508))
            }
            for (x in listOf(4, 9, 14, 52, 57, 61)) {
                val y = 32 + (seed % 11 + x * 3) % 9
                for (level in 0..4) block(x - level, y + level * 3, 1 + level * 2, 3, Color(0xff050508))
                block(x, y + 14, 1, 12, Color(0xff050508))
            }
            val beaconX = if (moon < cols / 2) 44 else 14
            block(beaconX, 46, 4, 1, LimeFill)
            block(beaconX + 1, 45, 2, 1, LimeFill.copy(alpha = 0.8f))
        }
        if (url != null) AsyncImage(url, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
    }
}

internal fun clock(ms: Long) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}"

@Composable internal fun Section(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Heading(title, 23, Modifier.weight(1f))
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
        Box(
            Modifier.size(72.dp).surfacePanel(SegmentPos.Single, shape = RoundedCornerShape(22.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(44.dp).background(p.raised, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(icon, tint = p.limeInk, size = 22.dp)
            }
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
 * Reusable segmented glass toggle row (YDS-inspired, zero dividers, spring press feedback).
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
            .surfacePanel(pos)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(icon, tint = if (checked) p.limeInk else p.sub, size = 22.dp)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            Text(title, color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
        }
        val position by animateFloatAsState(if (checked) 1f else 0f,
            tween(if (LocalMotion.current) 160 else 0), label = "switchPosition")
        Canvas(Modifier.size(42.dp, 24.dp)) {
            val radius = size.height / 2f
            val fraction = if (layoutDirection == LayoutDirection.Rtl) 1f - position else position
            drawRoundRect(lerp(p.raised, p.lime, position), cornerRadius = CornerRadius(radius))
            drawCircle(lerp(p.sub, p.onLime, position), radius - 3.dp.toPx(),
                Offset(radius + (size.width - size.height) * fraction, radius))
        }
    }
}

/**
 * Reusable segmented glass navigation/action row displaying a current value + chevron.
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
            .pressScale(enabled = enabled, target = 0.98f, onClick = onClick)
            .surfacePanel(pos)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Symbol(icon, tint = if (enabled) p.limeInk else p.sub.copy(alpha = 0.5f), size = 22.dp)
        Column(Modifier.weight(1f).padding(horizontal = 13.dp)) {
            Text(title, color = if (enabled) p.ink else p.sub, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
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
        Symbol(Glyph.Right, tint = p.sub.copy(alpha = if (enabled) 0.7f else 0.3f), size = 18.dp)
    }
}

/**
 * Segmented glass single-choice selector modal sheet.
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
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.32f), EdgePill))
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Gut).padding(bottom = 24.dp)) {
            Heading(title, 22, Modifier.padding(vertical = 10.dp))
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                items.forEachIndexed { idx, (value, label) ->
                    val isSelected = value == selected
                    val pos = segmentPos(idx, items.size)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .pressScale(target = 0.98f) { onSelect(value); onDismiss() }
                            .surfacePanel(pos, active = isSelected, fill = if (isSelected) p.lime.copy(alpha = if (p.dark) 0.14f else 0.28f) else p.panelFill)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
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

@Composable internal fun Skyline(modifier: Modifier) {
    Box(modifier) {
        Image(painterResource(Res.drawable.after_hours), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .36f), .36f to Color.Transparent,
            .68f to Color.Transparent, 1f to O.bg
        )))
    }
}

@Composable internal fun RecordSleeve(url: String?, title: String, side: Dp) {
    Box(Modifier.size(side * 1.27f, side)) {
        Canvas(Modifier.align(Alignment.CenterEnd).size(side * .97f)) {
            val rim = size.minDimension / 2
            val black = Color(0xff0a0910)
            val light = Color(0xff514e67)
            drawCircle(Brush.sweepGradient(listOf(black, light, black, black, light, black, black)))
            for (i in 8..22) drawCircle(Color.White.copy(alpha = if (i % 4 == 0) .18f else .07f),
                rim * i / 22, style = Stroke(1.dp.toPx()))
            drawCircle(LimeFill, rim * .33f)
            drawCircle(black, rim * .055f)
        }
        Sleeve(url, title, Modifier.size(side), EdgeSmall)
    }
}

// Ten cells per side. One palette per mood, shared with library index marks.
internal val posterColors = listOf(Color(0xffffc45c), LimeFill, Color(0xffb2a0ff),
    Color(0xff67d9ff), Color(0xffff87ae), Color(0xffff965a))

private val stamps = listOf(
    "078/0fc/1fe/3ff/399/399/3ff/1ce/0fc/078",
    "000/030/0b4/1b6/3ff/3ff/1b6/0b4/030/000",
    "030/070/0e2/1c7/1c2/1e0/0f1/0ff/07e/01c",
    "01e/03c/078/0f0/1fe/03c/078/070/060/040",
    "000/0cc/1fe/3ff/3ff/1fe/0fc/078/030/000",
    "020/022/077/0fa/3fe/0f8/070/022/027/002"
).map { mask -> mask.split('/').map { it.toInt(16) } }

@Composable internal fun Stamp(index: Int, modifier: Modifier) {
    val color = posterColors[index]
    Canvas(modifier) {
        val unit = size.minDimension / 11
        stamps[index].forEachIndexed { row, bits ->
            for (x in 0..9) if (bits and (512 shr x) != 0) {
                drawRect(color, Offset(unit * x, unit * row), Size(unit + .5f, unit + .5f))
            }
        }
    }
}
