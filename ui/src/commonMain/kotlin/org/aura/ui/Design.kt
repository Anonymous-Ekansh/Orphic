package org.aura.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import org.aura.core.Track
import org.aura.resources.*
import org.aura.core.YouTubeVideo
import org.jetbrains.compose.resources.Font

internal val Ink = Color(0xfff7f6fc)
internal val Sub = Color(0xffbab7c9)
internal val Violet = Color(0xffc9b2ff)
internal val Night = Color(0xff101015)
internal val Panel = Color(0xff23222d)
internal val colors = darkColorScheme(
    primary = Violet, onPrimary = Night, background = Night, surface = Night, onSurface = Ink,
    onBackground = Ink, onSurfaceVariant = Sub, surfaceContainer = Night, secondaryContainer = Panel
)

@Composable
internal fun Heading(text: String, size: Int = 32, modifier: Modifier = Modifier) {
    Text(text, modifier, fontFamily = FontFamily(Font(Res.font.plus_jakarta_sans_regular)),
        fontWeight = FontWeight.Bold, fontSize = size.sp, letterSpacing = (-0.7).sp,
        lineHeight = (size + 7).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Label(text: String, color: Color = Sub) {
    Text(text, color = color, fontSize = 12.sp, fontFamily = FontFamily(Font(Res.font.ibm_plex_mono_medium)),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

internal enum class Glyph { Play, Pause, Previous, Next, Add, Remove, Library, Queue, Down, Search, Discover }

@Composable
internal fun Symbol(icon: Glyph, description: String, tint: Color = Ink, size: Dp = 24.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = description }) {
        val u = this.size.width / 24
        fun line(x: Int, y: Int, x2: Int, y2: Int, width: Float = 1.9f) {
            drawLine(tint, Offset(x*u, y*u), Offset(x2*u, y2*u), width*u, StrokeCap.Round)
        }
        fun triangle(x: Int, direction: Int) {
            drawPath(Path().apply {
                moveTo(x*u, 4*u)
                lineTo((x+12*direction)*u, 12*u)
                lineTo(x*u, 20*u)
                close()
            }, tint)
        }
        when (icon) {
            Glyph.Play -> triangle(7, 1)
            Glyph.Pause -> { line(8, 6, 8, 18, 4f); line(16, 6, 16, 18, 4f) }
            Glyph.Previous -> { line(5, 5, 5, 19); triangle(19, -1) }
            Glyph.Next -> { line(19, 5, 19, 19); triangle(5, 1) }
            Glyph.Add -> { line(12, 4, 12, 20); line(4, 12, 20, 12) }
            Glyph.Remove -> { line(6, 6, 18, 18); line(6, 18, 18, 6) }
            Glyph.Down -> { line(5, 9, 12, 16); line(12, 16, 19, 9) }
            Glyph.Library -> { line(4, 4, 4, 20); line(10, 4, 10, 20); line(15, 5, 20, 20) }
            Glyph.Queue -> { line(3, 5, 21, 5); line(3, 12, 21, 12); line(3, 19, 14, 19) }
            Glyph.Search -> {
                drawCircle(tint, 7*u, Offset(10*u,10*u), style = Stroke(2*u))
                line(15, 15, 21, 21)
            }
            Glyph.Discover -> {
                drawCircle(tint, 9*u, style = Stroke(2*u))
                line(9, 15, 15, 9, 3f)
            }
        }
    }
}

@Composable
internal fun Cover(track: Track, modifier: Modifier, radius: Dp = 12.dp) {
    Box(modifier.clip(RoundedCornerShape(radius)), contentAlignment = Alignment.Center) {
        Artwork(track.album?.title ?: track.title, Modifier.fillMaxSize())
        track.artwork?.let {
            AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

// Original abstract sleeves for recordings without an embedded cover.
@Composable
internal fun Artwork(key: String, modifier: Modifier) {
    val seed = key.hashCode().ushr(1)
    val hue = (seed % 360).toFloat()
    val light = Color.hsl(hue, .86f, .79f)
    val mid = Color.hsl((hue + 45) % 360, .7f, .51f)
    val dark = Color.hsl((hue + 73) % 360, .55f, .13f)
    Canvas(modifier.background(Brush.linearGradient(listOf(light, mid, dark)))) {
        val d = size.minDimension
        val center = Offset(size.width * .52f, size.height * .53f)
        drawCircle(Brush.radialGradient(listOf(light, dark), center, d*.37f), d*.37f, center)
        repeat(32) { i ->
            rotate(seed % 180 + i*3.4f, center) {
                drawOval(Color.White.copy(alpha = .32f), center - Offset(d*.46f, d*.18f),
                    androidx.compose.ui.geometry.Size(.92f*d, .36f*d), style = Stroke(d*.0025f))
            }
        }
    }
}

@Composable
internal fun SourceCredit(track: Track, expanded: Boolean = false) {
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val credit = track.credit
    if (credit == null) {
        Label(track.provider, Violet)
        return
    }
    @Composable
    fun link(label: String, url: String) {
        Text("$label ↗", color = Violet, fontSize = 12.sp,
            modifier = Modifier.clickable { links.openUri(url) }.padding(vertical = if (expanded) 8.dp else 2.dp))
    }
    if (expanded) {
        link("View on ${track.provider}", credit.page)
        val license = credit.license
        val url = credit.licenseUrl
        if (license != null && url != null) link(license, url)
    } else {
        link(listOfNotNull(track.provider, credit.license).joinToString(" · "), credit.page)
    }
}

@Composable
fun RecordingOptions(
    track: Track,
    findVideo: suspend (Track) -> YouTubeVideo?,
    dismiss: () -> Unit,
    watch: (YouTubeVideo) -> Unit,
    handoff: () -> Boolean,
) {
    var video by remember(track.provider, track.id) { mutableStateOf<YouTubeVideo?>(null) }
    var loading by remember(track.provider, track.id) { mutableStateOf(true) }
    var failed by remember(track.provider, track.id) { mutableStateOf(false) }
    LaunchedEffect(track.provider, track.id) {
        try { video = findVideo(track) } catch (_: Exception) { failed = true }
        loading = false
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Heading(track.title, 20) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(track.artist.name, color = Sub)
                val version = track.recording?.version
                if (!version.isNullOrBlank()) Text(version, color = Sub)
                when {
                    loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    video != null -> Text("Watch the officially linked video on YouTube.", color = Sub)
                    failed -> Text("Couldn’t look up a listening link. Try again.", color = Sub)
                    else -> Text("No official free video link found for this recording.", color = Sub)
                }
            }
        },
        confirmButton = {
            if (video != null) TextButton({ video?.let(watch) }) { Text("Watch on YouTube") }
        },
        dismissButton = {
            Row {
                TextButton({ if (handoff()) dismiss() }) { Text("Try music apps") }
                TextButton(dismiss) { Text("Close") }
            }
        }
    )
}
