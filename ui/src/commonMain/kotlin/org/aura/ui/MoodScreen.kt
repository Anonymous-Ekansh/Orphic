package org.aura.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*
import org.aura.resources.*
import org.jetbrains.compose.resources.Font

/**
 * Dedicated mood station screen opened when tapping any mood card on Home or Search.
 * Displays an atmospheric hero header, quick mood switcher pills, and a curated mix of songs
 * without redirecting to Search or polluting search history.
 */
@Composable
internal fun MoodScreen(
    mood: Mood,
    feed: Feed,
    current: Track?,
    onSelectMood: (Mood) -> Unit,
    onRefresh: (Mood) -> Unit,
    onBack: () -> Unit,
) {
    val p = O
    val a = LocalActions.current
    val motion = LocalMotion.current
    val bottomPad = LocalBottomPadding.current
    val scene = remember(mood) { Scene.forMood(mood) }
    val scroll = key(mood.id) { rememberLazyListState() }
    val chips = rememberLazyListState()

    LaunchedEffect(mood) {
        val index = Mood.entries.indexOf(mood)
        if (index >= 0) {
            if (motion) chips.animateScrollToItem((index - 1).coerceAtLeast(0))
            else chips.scrollToItem((index - 1).coerceAtLeast(0))
        }
    }

    val playable = remember(feed.tracks, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        feed.tracks.filter { it.availability == Availability.Stream && !a.saved.isHidden(it) }
    }
    val featured = remember(playable) { if (playable.size >= 6) playable.take(4) else emptyList() }
    val listRows = remember(playable, featured) {
        if (featured.isEmpty()) playable else playable.drop(featured.size)
    }

    fun playMix(start: Track) {
        a.engine.play(Playlist("${mood.label} mix", playable), start)
    }

    fun shuffleMix() {
        if (playable.isEmpty()) return
        val shuffled = playable.shuffled()
        a.engine.play(Playlist("${mood.label} mix", shuffled), shuffled.first())
    }

    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize().background(p.bg),
        contentPadding = PaddingValues(bottom = bottomPad),
    ) {
        item(key = "hero") {
            AnimatedContent(
                targetState = scene,
                transitionSpec = {
                    if (motion) fadeIn(tween(260)) togetherWith fadeOut(tween(180))
                    else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                },
                label = "moodHero",
            ) { currentScene ->
                val accentTint = Color(currentScene.horizon)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(288.dp)
                        .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)),
                ) {
                    Landscape(currentScene, Modifier.matchParentSize())
                    // Vertical readability scrim blending the pixel horizon smoothly into the page surface.
                    Box(
                        Modifier.matchParentSize().background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.36f),
                                0.35f to Color.Black.copy(alpha = 0.22f),
                                0.72f to Color.Black.copy(alpha = 0.62f),
                                1f to Color.Black.copy(alpha = 0.86f),
                            ),
                        ),
                    )
                    // Subtle accent edge along the bottom of the hero card.
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(
                                Brush.horizontalGradient(
                                    0f to Color.Transparent,
                                    0.5f to accentTint.copy(alpha = 0.55f),
                                    1f to Color.Transparent,
                                ),
                            ),
                    )
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = Gut, vertical = 12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.44f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                                    .pressScale(target = 0.92f, onClickLabel = "Back", onClick = onBack),
                                contentAlignment = Alignment.Center,
                            ) {
                                Symbol(Glyph.Back, "Back", Color.White, 19.dp)
                            }
                            Spacer(Modifier.weight(1f))
                            Row(
                                Modifier
                                    .clip(EdgePill)
                                    .background(Color.Black.copy(alpha = 0.44f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.22f), EdgePill)
                                    .pressScale(enabled = !feed.loading, target = 0.95f) {
                                        onRefresh(currentScene.mood)
                                    }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Symbol(Glyph.Spark, tint = LimeFill, size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (feed.loading) "Refreshing…" else "New mix",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Caption(
                            if (playable.isNotEmpty()) "MOOD MIX · ${plural(playable.size, "SONG").uppercase()}" else "MOOD MIX",
                            LimeFill,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            currentScene.mood.label,
                            color = Color.White,
                            fontFamily = FontFamily(Font(Res.font.pixelifysans)),
                            fontSize = 36.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            currentScene.mood.tagline,
                            color = Color.White.copy(alpha = 0.84f),
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Spacer(Modifier.height(16.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier
                                    .clip(EdgePill)
                                    .background(p.lime)
                                    .pressScale(enabled = playable.isNotEmpty(), target = 0.96f) {
                                        playable.firstOrNull()?.let(::playMix)
                                    }
                                    .padding(horizontal = 22.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Symbol(Glyph.Play, tint = p.onLime, size = 16.dp)
                                Spacer(Modifier.width(7.dp))
                                Text("Play", color = p.onLime, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Row(
                                Modifier
                                    .clip(EdgePill)
                                    .background(Color.White.copy(alpha = 0.16f))
                                    .border(0.7.dp, Color.White.copy(alpha = 0.24f), EdgePill)
                                    .pressScale(enabled = playable.size > 1, target = 0.96f, onClick = ::shuffleMix)
                                    .padding(horizontal = 18.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Symbol(Glyph.Shuffle, tint = Color.White, size = 16.dp)
                                Spacer(Modifier.width(7.dp))
                                Text("Shuffle", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        item(key = "switcher") {
            LazyRow(
                state = chips,
                contentPadding = PaddingValues(horizontal = Gut, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(Mood.entries, key = { it.id }) { candidate ->
                    val selected = candidate == mood
                    val dotColor = Color(Scene.forMood(candidate).horizon)
                    Row(
                        Modifier
                            .clip(EdgePill)
                            .background(if (selected) p.lime else p.panel)
                            .border(
                                width = 0.7.dp,
                                color = if (selected) p.lime else p.hairlineStrong,
                                shape = EdgePill,
                            )
                            .selectable(selected, role = Role.Tab) {
                                if (!selected) onSelectMood(candidate)
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (selected) p.onLime else dotColor),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            candidate.label,
                            color = if (selected) p.onLime else p.ink,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (feed.loading && playable.isEmpty()) {
            item(key = "loading") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = p.limeInk,
                        trackColor = p.ink.copy(alpha = 0.14f),
                        strokeWidth = 2.5.dp,
                    )
                    Heading("Tuning ${mood.label.lowercase()}…", 20, Modifier.padding(top = 14.dp))
                    Label("Curating a fresh mix", p.sub, Modifier.padding(top = 4.dp))
                }
            }
        }

        feed.notice?.let { notice ->
            item(key = "notice") {
                Box(Modifier.padding(horizontal = Gut, vertical = 8.dp)) {
                    Notice(notice, "Retry") { onRefresh(mood) }
                }
            }
        }

        if (!feed.loading && playable.isEmpty() && feed.notice == null) {
            item(key = "empty") {
                Empty(Glyph.Bars, "No songs found yet", "Tap New mix to try another selection.")
            }
        }

        if (featured.isNotEmpty()) {
            item(key = "featured") {
                Column {
                    Box(Modifier.padding(horizontal = Gut)) { Section("Top picks") }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Gut),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(featured, key = { "feat:${it.provider}:${it.id}" }) { track ->
                            val active = track.sameAs(current)
                            Column(
                                Modifier
                                    .width(142.dp)
                                    .pressScale(target = 0.96f) { playMix(track) },
                            ) {
                                Box {
                                    Cover(track, Modifier.size(142.dp), shape = EdgeCover)
                                    if (active) {
                                        Box(
                                            Modifier.size(142.dp).background(Color(0xFF050508).copy(alpha = 0.56f), EdgeCover),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Symbol(Glyph.Bars, "Current track", LimeFill, 26.dp)
                                        }
                                    }
                                }
                                TrackTitle(track, active, Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
            }
        }

        if (listRows.isNotEmpty()) {
            item(key = "rowsHeading") {
                Row(Modifier.padding(horizontal = Gut), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Section(if (featured.isEmpty()) "Songs" else "More for this mood") }
                    val name = mood.label + " mix"
                    DownloadListTool(name) { a.downloadPlaylist(Playlist(name, playable)) }
                }
            }
            itemsIndexed(listRows, key = { _, t -> "mood:${t.provider}:${t.id}" }) { idx, track ->
                Box(Modifier.padding(horizontal = Gut)) {
                    TrackRow(
                        track = track,
                        active = track.sameAs(current),
                        play = { playMix(track) },
                        pos = segmentPos(idx, listRows.size),
                    )
                }
                if (idx < listRows.lastIndex) Spacer(Modifier.height(SegmentGap))
            }
        }
    }
}
