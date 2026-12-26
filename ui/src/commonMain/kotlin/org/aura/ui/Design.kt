package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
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
import org.jetbrains.compose.resources.imageResource
import kotlin.math.*

internal val Night = Color(0xff050508)
internal val Panel = Color(0xff101014)
internal val Raised = Color(0xff1c1c24)
internal val Ink = Color(0xffeaf6ff)
internal val Sub = Color(0xffa7a3c2)
internal val Lime = Color(0xffb6ff3b)
internal val Hairline = Ink.copy(alpha = 0.08f)
internal val HairlineStrong = Ink.copy(alpha = 0.14f)
internal val Edge = RoundedCornerShape(6.dp)
internal val EdgeSmall = RoundedCornerShape(4.dp)
internal val Gut = 18.dp
internal val colors = darkColorScheme(
    primary = Lime, onPrimary = Night, background = Night, surface = Panel, onSurface = Ink,
    onBackground = Ink, onSurfaceVariant = Sub, surfaceContainer = Raised, secondaryContainer = Raised,
    secondary = Sub, onSecondary = Night, surfaceVariant = Raised, outline = Sub.copy(alpha = 0.45f),
    outlineVariant = Hairline, surfaceContainerHigh = Raised, error = Ink,
    primaryContainer = Lime, onPrimaryContainer = Night
)

internal fun plural(count: Long, singular: String, pluralForm: String = "${singular}s"): String =
    "$count ${if (count == 1L) singular else pluralForm}"

internal fun plural(count: Int, singular: String, pluralForm: String = "${singular}s"): String =
    plural(count.toLong(), singular, pluralForm)

@Composable internal fun Theme(content: @Composable () -> Unit) {
    val family = FontFamily(Font(Res.font.outfit), Font(Res.font.outfit_semibold, FontWeight.SemiBold))
    val style = TextStyle(fontFamily = family, fontSize = 15.sp, lineHeight = 20.sp)
    val label = style.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    MaterialTheme(
        colors,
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

@Composable internal fun Heading(text: String, size: Int = 27, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.semantics { heading() },
        fontFamily = FontFamily(Font(Res.font.pixelifysans)),
        color = Ink,
        fontSize = size.sp,
        lineHeight = (size + 4).sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable internal fun Label(
    text: String,
    color: Color = Sub,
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

@Composable internal fun Caption(text: String, color: Color = Sub, tabular: Boolean = false) {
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

@Composable internal fun Badge(text: String, color: Color = Sub, background: Color = Raised) {
    Text(
        text.uppercase(),
        modifier = Modifier
            .background(background, EdgeSmall)
            .border(1.dp, Hairline, EdgeSmall)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = color,
        fontSize = 9.sp,
        lineHeight = 12.sp,
        letterSpacing = 1.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

// Draw directly from the supplied brand sheet to preserve the lettering and note.
@Composable internal fun Brand() {
    val sheet = imageResource(Res.drawable.orphic)
    val note = imageResource(Res.drawable.note)
    Canvas(Modifier.size(147.dp, 38.dp).semantics { contentDescription = "Orphic" }) {
        drawImage(
            note, IntOffset(317, 252), IntSize(390, 520), IntOffset(0, 3.dp.roundToPx()),
            IntSize(24.dp.roundToPx(), 32.dp.roundToPx()), filterQuality = FilterQuality.Medium,
        )
        drawImage(
            sheet, IntOffset(1188, 340), IntSize(864, 210), IntOffset(34.dp.roundToPx(), 6.dp.roundToPx()),
            IntSize(113.dp.roundToPx(), 28.dp.roundToPx()), filterQuality = FilterQuality.Medium,
        )
    }
}

internal enum class Glyph {
    Play, Pause, Previous, Next, Add, Remove, Library, Queue, Down, Search,
    Home, Gear, Heart, Saved, More, Back, Right, Repeat, Shuffle, Lyrics, Bars, Folder, Check, History
}

@Composable internal fun Tool(
    icon: Glyph,
    description: String,
    tint: Color = Ink,
    size: Dp = 22.dp,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    IconButton(action, enabled = enabled) {
        Symbol(icon, description, if (enabled) tint else Sub.copy(alpha = 0.3f), size)
    }
}

@Composable internal fun Symbol(icon: Glyph, description: String = "", tint: Color = Ink, size: Dp = 24.dp) {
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
                    drawRoundRect(tint, Offset(5.5f, 4f), Size(4.5f, 16f), CornerRadius(1.2f, 1.2f))
                    drawRoundRect(tint, Offset(14f, 4f), Size(4.5f, 16f), CornerRadius(1.2f, 1.2f))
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
                        drawLine(tint, Offset(x1, y1), Offset(x2, y2), strokeWidth = 2.4f, cap = StrokeCap.Round)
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
                        CornerRadius(1f, 1f),
                    )
                }
                Glyph.Folder -> path(2.5f, 5.5f, 9.5f, 5.5f, 11.8f, 8.2f, 21.5f, 8.2f, 21.5f, 19.5f, 2.5f, 19.5f, close = true)
                Glyph.Check -> path(4.5f, 12.5f, 10f, 18f, 20f, 6.5f)
                Glyph.History -> {
                    drawArc(tint, -45f, 300f, false, Offset(4f, 4f), Size(16f, 16f), style = stroke)
                    path(4f, 4.5f, 4f, 9.5f, 9f, 9.5f)
                    path(12f, 8f, 12f, 12.5f, 15.2f, 14.5f)
                }
            }
        }
    }
}

@Composable internal fun Cover(track: Track, modifier: Modifier) = Sleeve(track.artwork, track.title, modifier)

@Composable internal fun Sleeve(url: String?, key: String, modifier: Modifier) {
    Box(modifier.clip(Edge).background(Raised).border(1.dp, Hairline, Edge)) {
        // Seed each missing sleeve with its own low-resolution night landscape.
        val seed = key.hashCode().ushr(1)
        Canvas(Modifier.matchParentSize().graphicsLayer()) {
            val cols = 64
            val step = size.minDimension / cols.toFloat()
            val left = (size.width - step * cols) / 2f
            val overlap = 1.25f
            fun block(x: Int, y: Int, w: Int, h: Int, color: Color) {
                if (w <= 0 || h <= 0) return
                drawRect(
                    color,
                    Offset(left + x * step - 0.25f, y * step - 0.25f),
                    Size(w * step + overlap, h * step + overlap),
                )
            }
            // Subtle night sky vertical banding
            drawRect(
                Brush.verticalGradient(
                    0f to Color(0xff0d0d16),
                    0.55f to Color(0xff171726),
                    1f to Night,
                )
            )
            repeat(36) { i ->
                val sx = (seed % 67 + i * 29) % cols
                val sy = (seed % 19 + i * i * 3) % 30
                val alpha = if (i % 5 == 0) 0.78f else 0.38f
                block(sx, sy, 1, 1, Ink.copy(alpha = alpha))
            }
            val moon = 16 + seed % 32
            // Faint moon halo
            for (y in -12..12) {
                val half = sqrt((144 - y * y).coerceAtLeast(0).toFloat()).toInt()
                block(moon - half, 19 + y, half * 2, 1, Ink.copy(alpha = 0.08f))
            }
            for (y in -8..8) {
                val half = sqrt((68 - y * y).coerceAtLeast(0).toFloat()).toInt()
                block(moon - half, 19 + y, half * 2, 1, Ink)
            }
            // Far ridges (drawn as single solid vertical columns to eliminate subpixel stripes)
            for (x in 0 until cols) {
                val ridge = 27 + (6 * sin(x * 0.16 + seed % 17) + 2 * sin(x * 0.49)).toInt()
                block(x, ridge, 1, 46 - ridge, Color(0xff34324a))
            }
            // Mid ridges
            for (x in 0 until cols) {
                val near = 34 + (5 * cos(x * 0.15 + seed % 11) + 2 * sin(x * 0.31)).toInt()
                block(x, near, 1, 46 - near, Color(0xff1d1c2b))
            }
            // Water basin
            block(0, 44, cols, 21, Color(0xff0b0b12))
            // Crisp moonlight water shimmer
            repeat(9) { i ->
                val w = (10 - i).coerceAtLeast(2)
                val shift = ((seed + i * 3) % 3) - 1
                block(moon - w / 2 + shift, 46 + i * 2, w, 1, Sub.copy(alpha = 0.52f - i * 0.045f))
            }
            // Shore silhouettes
            for (x in 0 until cols) {
                val shore = 63 - abs(x - cols / 2) / 3 + (1.5f * sin(x * 0.29)).toInt()
                block(x, shore, 1, 65 - shore, Night)
            }
            // Pine silhouettes
            for (x in listOf(4, 9, 14, 52, 57, 61)) {
                val y = 32 + (seed % 11 + x * 3) % 9
                for (level in 0..4) block(x - level, y + level * 3, 1 + level * 2, 3, Night)
                block(x, y + 14, 1, 12, Night)
            }
            // Signature lime beacon
            val beaconX = if (moon < cols / 2) 44 else 14
            block(beaconX, 46, 4, 1, Lime)
            block(beaconX + 1, 45, 2, 1, Lime.copy(alpha = 0.8f))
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
        Heading(title, 22, Modifier.weight(1f))
        if (action != null && onAction != null) {
            TextButton(onAction, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                Text(action, color = Lime, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable internal fun Empty(icon: Glyph, title: String, detail: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.BottomCenter) {
            Canvas(Modifier.size(220.dp, 96.dp)) {
                val unit = size.width / 110f
                val overlap = 0.9f
                fun pixel(x: Int, y: Int, w: Int, h: Int, c: Color) =
                    drawRect(c, Offset(x * unit, y * unit), Size(w * unit + overlap, h * unit + overlap))
                for (x in 0 until 110 step 2) {
                    val ridge = (11 + 3 * cos(x * 0.24) + 5 * cos(x * 0.085)).toInt()
                    val front = (7 + 4 * sin(x * 0.12)).toInt()
                    pixel(x, 48 - ridge, 2, ridge, Raised)
                    pixel(x, 48 - front, 2, front, Panel)
                }
                for (x in -7..7) for (y in -7..7) {
                    if (x * x + y * y <= 49 && (x - 3) * (x - 3) + (y + 3) * (y + 3) > 40) pixel(78 + x, 13 + y, 1, 1, Ink)
                }
                repeat(20) { pixel(5 + it * 37 % 100, 2 + it * 13 % 25, 1, 1, Sub.copy(alpha = 0.7f)) }
                pixel(28, 14, 5, 1, Lime)
                pixel(30, 12, 1, 5, Lime)
            }
            Box(
                Modifier.size(44.dp).background(Raised, Edge).border(1.dp, HairlineStrong, Edge),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(icon, tint = Ink, size = 22.dp)
            }
        }
        Heading(title, 22, Modifier.padding(top = 14.dp, bottom = 6.dp))
        Text(detail, color = Sub, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            TextButton(
                onAction,
                Modifier.background(Raised, Edge).border(1.dp, HairlineStrong, Edge),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(action, color = Lime, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }
}

@Composable internal fun Notice(text: String, action: String, click: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(Edge)
            .background(Raised)
            .border(1.dp, Hairline, Edge)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(Lime))
        Text(
            text,
            Modifier.weight(1f).padding(start = 12.dp, top = 9.dp, bottom = 9.dp, end = 6.dp),
            color = Ink,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        TextButton(click, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(action, color = Lime, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}
