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
                        displayLicense(song.credit?.license)?.let { lic ->
                            Label(lic, color = p.ink.copy(alpha = .76f))
                        }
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

@Composable
internal fun SpeedDialGrid(tracks: List<Track>, current: Track?, play: (Track) -> Unit) {
    val p = O
    val items = remember(tracks) { tracks.distinctBy { it.provider to it.id }.take(6) }
    if (items.size < 3) return
    Column(Modifier.padding(horizontal = Gut)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Heading("Speed dial", 22, Modifier.weight(1f))
            Caption("${items.size} picks", p.sub, tabular = true)
        }
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            items.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    row.forEach { track ->
                        val active = track.sameAs(current)
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .pressScale(target = 0.95f, onClickLabel = "Play ${track.title}") { play(track) }
                                .clip(EdgeCover)
                                .border(
                                    if (active) 1.5.dp else 0.7.dp,
                                    if (active) p.limeInk else p.hairlineStrong,
                                    EdgeCover,
                                ),
                        ) {
                            Cover(track, Modifier.matchParentSize(), EdgeCover)
                            Box(
                                Modifier.matchParentSize().background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.48f to Color.Transparent,
                                        1f to Color.Black.copy(alpha = 0.72f),
                                    ),
                                ),
                            )
                            if (active) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(7.dp)
                                        .size(22.dp).clip(RoundedCornerShape(50))
                                        .background(p.lime),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Symbol(Glyph.Bars, "Playing", p.onLime, 13.dp)
                                }
                            }
                            Text(
                                track.title,
                                color = Color.White,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 8.dp, vertical = 7.dp),
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun MoodStrip(onMood: (String) -> Unit) {
    Column {
        Box(Modifier.padding(horizontal = Gut)) { Section("Moods & vibes") }
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = Gut),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(Scene.entries.size, key = { Scene.entries[it].name }) { idx ->
                val scene = Scene.entries[idx]
                Box(
                    Modifier
                        .width(126.dp)
                        .height(78.dp)
                        .pressScale(target = 0.955f) { onMood(scene.label + " music") }
                        .clip(EdgeCover)
                        .border(0.7.dp, Color.White.copy(alpha = 0.14f), EdgeCover),
                ) {
                    Landscape(scene, Modifier.matchParentSize())
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.48f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.56f),
                            ),
                        ),
                    )
                    Text(
                        scene.label,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomStart).padding(horizontal = 10.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ArtistSpotlightRow(tracks: List<Track>, onArtist: (String) -> Unit) {
    val p = O
    val artists = remember(tracks) {
        tracks.asSequence()
            .filter { it.artist.name.isNotBlank() && it.artist.name != "YouTube" && it.artist.name != "Spotify" }
            .map { it.artist.name.substringBefore(",").trim() to it.artwork }
            .filter { it.first.length in 2..28 }
            .distinctBy { it.first.lowercase() }
            .take(10)
            .toList()
    }
    if (artists.size < 3) return
    Column {
        Box(Modifier.padding(horizontal = Gut)) { Section("Artists to explore") }
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = Gut),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(artists.size, key = { artists[it].first.lowercase() }) { idx ->
                val (name, art) = artists[idx]
                Column(
                    Modifier.width(88.dp).pressScale(target = 0.94f) { onArtist(name) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(82.dp)
                            .clip(RoundedCornerShape(50))
                            .border(0.7.dp, p.hairlineStrong, RoundedCornerShape(50)),
                    ) {
                        Sleeve(art, name, Modifier.matchParentSize(), RoundedCornerShape(50))
                    }
                    Text(
                        name,
                        color = p.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 7.dp),
                    )
                }
            }
        }
    }
}

private data class HomeMix(
    val id: String,
    val title: String,
    val subtitle: String,
    val tracks: List<Track>,
    val tint: Color,
)

/**
 * Curated horizontal mixes shelf built strictly from real loaded library & discovery tracks.
 * Zero platform attribution labels; tapping any card starts playing the full mix immediately.
 */
@Composable
internal fun MixesForYou(
    recent: List<Track>,
    favourites: List<Track>,
    forgotten: List<Track>,
    catalogue: List<Track>,
    onPlayMix: (String, List<Track>) -> Unit,
) {
    val p = O
    val mixes = remember(recent, favourites, forgotten, catalogue, p.dark) {
        val streamableCatalogue = catalogue.filter { it.availability == Availability.Stream }
        val result = mutableListOf<HomeMix>()
        val replayPool = (recent + favourites + streamableCatalogue)
            .distinctBy { it.provider to it.id }
            .take(15)
        if (replayPool.size >= 4) {
            result += HomeMix(
                id = "replay",
                title = "Your Replay Mix",
                subtitle = "${replayPool.size} songs · On repeat",
                tracks = replayPool,
                tint = Color(0xFFB6FF3B),
            )
        }
        val topArtist = (recent + favourites + streamableCatalogue)
            .map { it.artist.name.substringBefore(",").trim() }
            .firstOrNull { it.length in 2..24 && !it.equals("YouTube", true) && !it.equals("Spotify", true) }
        if (topArtist != null) {
            val artistPool = (recent + favourites + streamableCatalogue)
                .filter { it.artist.name.contains(topArtist, ignoreCase = true) || streamableCatalogue.indexOf(it) % 3 == 0 }
                .distinctBy { it.provider to it.id }
                .take(14)
            if (artistPool.size >= 4) {
                result += HomeMix(
                    id = "artist",
                    title = "$topArtist Mix",
                    subtitle = "${artistPool.size} songs · Inspired by you",
                    tracks = artistPool,
                    tint = Color(0xFF70D6FF),
                )
            }
        }
        val freshPool = streamableCatalogue
            .filter { t -> recent.none(t::sameAs) }
            .distinctBy { it.provider to it.id }
            .take(15)
        if (freshPool.size >= 4) {
            result += HomeMix(
                id = "fresh",
                title = "Fresh Discovery",
                subtitle = "${freshPool.size} songs · Unheard picks",
                tracks = freshPool,
                tint = Color(0xFFFF8C6B),
            )
        }
        val chillPool = streamableCatalogue
            .drop(4)
            .distinctBy { it.provider to it.id }
            .take(12)
        if (chillPool.size >= 4) {
            result += HomeMix(
                id = "chill",
                title = "Late Night Mix",
                subtitle = "${chillPool.size} songs · Smooth flow",
                tracks = chillPool,
                tint = Color(0xFFA78BFA),
            )
        }
        if (forgotten.size >= 3) {
            result += HomeMix(
                id = "forgotten",
                title = "Rediscover Mix",
                subtitle = "${forgotten.size} songs · Past favourites",
                tracks = forgotten,
                tint = Color(0xFFF4B942),
            )
        }
        result.take(5)
    }
    if (mixes.isEmpty()) return
    Column {
        Box(Modifier.padding(horizontal = Gut)) { Section("Mixes for you") }
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = Gut),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(mixes.size, key = { mixes[it].id }) { idx ->
                val mix = mixes[idx]
                val covers = remember(mix.tracks) { mix.tracks.mapNotNull { it.artwork }.distinct().take(4) }
                Column(
                    Modifier
                        .width(168.dp)
                        .pressScale(target = 0.96f, onClickLabel = "Play ${mix.title}") {
                            onPlayMix(mix.title, mix.tracks)
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.verticalGradient(
                                0f to mix.tint.copy(alpha = if (p.dark) 0.16f else 0.14f),
                                0.55f to p.panelFill,
                                1f to p.panelFill,
                            ),
                        )
                        .border(0.8.dp, mix.tint.copy(alpha = if (p.dark) 0.24f else 0.20f), RoundedCornerShape(20.dp))
                        .padding(10.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.raised),
                    ) {
                        if (covers.size >= 4) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Sleeve(covers[0], mix.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                                    Sleeve(covers[1], mix.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                                }
                                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Sleeve(covers[2], mix.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                                    Sleeve(covers[3], mix.title, Modifier.weight(1f).fillMaxHeight(), RoundedCornerShape(0.dp))
                                }
                            }
                        } else {
                            Sleeve(covers.firstOrNull(), mix.title, Modifier.fillMaxSize(), RoundedCornerShape(14.dp))
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0.55f to Color.Transparent,
                                        1f to Color(0xFF050508).copy(alpha = 0.55f),
                                    ),
                                ),
                        )
                        Box(
                            Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                                .size(34.dp)
                                .clip(RoundedCornerShape(50))
                                .background(mix.tint),
                            contentAlignment = Alignment.Center,
                        ) {
                            Symbol(Glyph.Play, "Play mix", Color(0xFF0B0C0E), 16.dp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "MIX",
                        color = if (p.dark) mix.tint else p.limeInk,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp,
                    )
                    Text(
                        mix.title,
                        color = p.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                    Text(
                        mix.subtitle,
                        color = p.sub,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                    )
                }
            }
        }
    }
}
