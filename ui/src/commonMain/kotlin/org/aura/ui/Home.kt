package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*
import kotlin.math.abs

@Composable
private fun PageMeter(pager: PagerState) {
    val p = O
    val count = pager.pageCount
    if (count < 2) return
    Canvas(Modifier.size((count * 10 + 10).dp, 6.dp)) {
        val cell = 5.dp.toPx()
        val cursor = pager.currentPage + pager.currentPageOffsetFraction
        var left = 0f
        repeat(count) { i ->
            val proximity = 1f - abs(cursor - i).coerceIn(0f, 1f)
            val width = cell * (1f + 2 * proximity)
            val x = if (layoutDirection == LayoutDirection.Rtl) size.width - left - width else left
            drawRect(lerp(p.hairlineStrong, p.limeInk, proximity), Offset(x, 0f), Size(width, cell))
            left += width + cell
        }
    }
}

@Composable
internal fun Spotlight(
    tracks: List<Track>, settings: () -> Unit, play: (Track) -> Unit,
    replay: () -> Unit, preferences: () -> Unit, loading: Boolean,
) {
    val p = O
    val motion = LocalMotion.current
    val actions = LocalActions.current
    val saved = actions.saved
    val glow = motion && supportsBlur && saved.ambientGlow && saved.glassBlur && saved.themeMode != ThemeMode.Amoled
    Column {
            Row(Modifier.fillMaxWidth().padding(start = Gut, end = Gut, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.heightIn(min = 48.dp).then(if (motion)
                    Modifier.pressScale(onClickLabel = "Replay opening", onClick = replay) else Modifier),
                    contentAlignment = Alignment.Center) { Brand() }
                Spacer(Modifier.weight(1f))
                if (loading) PixelPulse(true, Modifier.padding(end = 10.dp))
                Box(
                    Modifier
                        .size(40.dp)
                        .pressScale(target = 0.92f, onClickLabel = "Personalise Home", onClick = preferences)
                        .surfacePanel(SegmentPos.Single, shape = RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) { Symbol(Glyph.Tune, "Personalise Home", p.ink, 19.dp) }
                Spacer(Modifier.width(7.dp))
                Box(
                    Modifier
                        .size(40.dp)
                        .pressScale(target = 0.92f, onClickLabel = "Settings", onClick = settings)
                        .surfacePanel(SegmentPos.Single, shape = RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) { Symbol(Glyph.Gear, "Settings", p.ink, 19.dp) }
            }
        if (tracks.isEmpty()) return@Column
        val pager = rememberPagerState { tracks.size }
        HorizontalPager(pager, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Gut),
            pageSpacing = 12.dp, key = { tracks[it].let { t -> t.provider + ":" + t.id } }) { index ->
            val song = tracks[index]
            val edge = RoundedCornerShape(24.dp)
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val distance = if (motion) abs(pager.currentPage - index + pager.currentPageOffsetFraction) else 0f
                        scaleX = 1f - distance * .055f
                        scaleY = scaleX
                        alpha = 1f - distance.coerceAtMost(1f) * .45f
                    }
                    .surfacePanel(SegmentPos.Single, shape = edge, fill = p.panel)
            ) {
                val compact = maxWidth < 315.dp
                val inset = if (compact) 12.dp else 16.dp
                val side = (maxWidth * .415f).coerceAtMost(196.dp)
                if (glow) {
                    Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                        Cover(song, Modifier.fillMaxSize(.25f).graphicsLayer {
                            scaleX = 4.5f
                            scaleY = 4.5f
                            alpha = if (p.dark) .36f else .22f
                        }.blur(12.dp), RectangleShape)
                    }
                    // Keep text crisp and legible over bright/saturated blurred covers.
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.horizontalGradient(
                                0f to p.panel.copy(alpha = if (p.dark) .28f else .35f),
                                0.5f to p.panel.copy(alpha = if (p.dark) .58f else .68f),
                                1f to p.panel.copy(alpha = if (p.dark) .76f else .84f),
                            )
                        )
                    )
                }
                Row(Modifier.fillMaxWidth().padding(inset), verticalAlignment = Alignment.CenterVertically) {
                    Cover(song, Modifier.size(side).shadow(9.dp, Edge).clip(Edge)
                        .pressScale(onClickLabel = "Play " + song.title) { play(song) })
                    Column(Modifier.weight(1f).padding(start = inset)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PixelMark(Mark.Spark, side = 14.dp)
                            Spacer(Modifier.width(6.dp))
                            Caption("Spotlight", p.limeInk)
                        }
                        Spacer(Modifier.height(9.dp))
                        Text(song.title, color = p.ink, fontSize = if (compact) 18.sp else 21.sp,
                            lineHeight = if (compact) 21.sp else 24.sp, fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-.45).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Label(song.artist.name, p.ink, Modifier.padding(top = 4.dp))
                        Label(listOfNotNull(song.provider, song.credit?.license).joinToString(" · "),
                            color = p.ink.copy(alpha = .76f))
                        Spacer(Modifier.height(9.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.heightIn(min = 44.dp).widthIn(min = 48.dp).clip(EdgePill)
                                .background(p.lime).pressScale { play(song) }, contentAlignment = Alignment.Center) {
                                Row(Modifier.padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Symbol(Glyph.Play, if (compact) "Play" else "", p.onLime, 17.dp)
                                    if (!compact) Text("Play", Modifier.padding(start = 6.dp),
                                        color = p.onLime, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            Tool(Glyph.More, "Options for " + song.title) { actions.options(song, null) }
                        }
                    }
                }
            }
        }
        if (tracks.size > 1) Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
            PageMeter(pager)
        }
    }
}

@Composable
internal fun QuickPicks(tracks: List<Track>, current: Track?, play: (Track) -> Unit) {
    val pages = remember(tracks) { tracks.chunked(3) }
    val pager = rememberPagerState { pages.size }
    Row(Modifier.fillMaxWidth().padding(horizontal = Gut).padding(top = 24.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Heading("Quick picks", 22, Modifier.weight(1f))
        PageMeter(pager)
    }
    HorizontalPager(pager, pageSpacing = 14.dp, contentPadding = PaddingValues(horizontal = Gut),
        verticalAlignment = Alignment.Top) { page ->
        val group = pages[page]
        Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
            group.forEachIndexed { i, track ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .surfacePanel(segmentPos(i, group.size), active = track.sameAs(current))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    TrackRow(track, track.sameAs(current), { play(track) }, pos = segmentPos(i, group.size), highlightSurface = false)
                }
            }
        }
    }
}
