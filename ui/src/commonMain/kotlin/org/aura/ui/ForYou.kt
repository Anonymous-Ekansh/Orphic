package org.aura.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.aura.core.*

/**
 * Dedicated For You screen: explainable, adaptive sections plus an adventure control.
 * Every action stays local; only the usual catalogue queries run.
 */
@Composable
internal fun ForYouScreen(
    sections: List<RecommendationSection>,
    loading: Boolean,
    notice: String?,
    adventure: AdventureLevel,
    quality: RecommendationQuality,
    current: Track?,
    onAdventure: (AdventureLevel) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onPlay: (RecommendationSection, Track) -> Unit,
    onNotForMe: (Track) -> Unit,
    showBack: Boolean = true,
) {
    val p = O
    val a = LocalActions.current
    val motion = LocalMotion.current
    val bottomPad = LocalBottomPadding.current
    val scroll = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize().background(p.bg),
        contentPadding = PaddingValues(bottom = bottomPad),
    ) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Gut).padding(top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showBack) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .surfacePanel(SegmentPos.Single, shape = RoundedCornerShape(13.dp))
                            .pressScale(target = 0.92f, onClickLabel = "Back", onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) { Symbol(Glyph.Back, "Back", p.ink, 19.dp) }
                    Spacer(Modifier.width(10.dp))
                }
                Heading("For you", 30, Modifier.weight(1f), pixel = true)
                Row(
                    Modifier
                        .clip(EdgePill)
                        .background(p.raised)
                        .border(0.7.dp, p.hairlineStrong, EdgePill)
                        .pressScale(enabled = !loading, target = 0.95f, onClickLabel = "Refresh For you", onClick = onRefresh)
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Symbol(Glyph.Spark, tint = p.limeInk, size = 14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (loading) "Updating…" else "Refresh",
                        color = p.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        item(key = "adventure") {
            Column(Modifier.padding(horizontal = Gut).padding(top = 6.dp)) {
                Caption("Adventure level", p.limeInk)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdventureLevel.entries.forEach { level ->
                        val selected = adventure == level
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(EdgePill)
                                .background(if (selected) p.lime else p.panel)
                                .border(0.7.dp, if (selected) p.lime else p.hairlineStrong, EdgePill)
                                .selectable(selected, role = Role.RadioButton) { if (!selected) onAdventure(level) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                level.label,
                                color = if (selected) p.onLime else p.ink,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Label(adventure.summary, p.sub, Modifier.padding(top = 7.dp))
            }
        }

        if (sections.size >= 3) {
            item(key = "section_jumps") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = Gut, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(sections.indices.toList(), key = { "jump_${sections[it].id}" }) { index ->
                        val sec = sections[index]
                        Box(
                            Modifier
                                .clip(EdgePill)
                                .background(p.raised)
                                .border(0.7.dp, p.hairlineStrong, EdgePill)
                                .pressScale(target = 0.95f) {
                                    scope.launch {
                                        val targetItem = 3 + index
                                        if (motion) scroll.animateScrollToItem(targetItem)
                                        else scroll.scrollToItem(targetItem)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(sec.title, color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }

        if (loading && sections.isNotEmpty()) {
            item(key = "loading_more") {
                Label("Updating mixes…", p.limeInk, Modifier.padding(horizontal = Gut, vertical = 4.dp))
            }
        }

        notice?.let { text ->
            item(key = "notice") {
                Box(Modifier.padding(horizontal = Gut, vertical = 10.dp)) {
                    Notice(text, "Retry", onRefresh)
                }
            }
        }

        if (loading && sections.isEmpty()) {
            item(key = "loading") {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 44.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (motion) CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = p.limeInk,
                        trackColor = p.ink.copy(alpha = 0.14f),
                        strokeWidth = 2.5.dp,
                    )
                    Heading("Building your mixes…", 20, Modifier.padding(top = 14.dp))
                    Label("Checking your taste and music sources", p.sub, Modifier.padding(top = 4.dp))
                }
            }
        }

        if (!loading && sections.isEmpty() && notice == null) {
            item(key = "empty") {
                Empty(
                    Glyph.Spark,
                    "Nothing personal yet",
                    if (a.saved.pauseHistory) "Pause history is on. Turn it off to get personal recommendations."
                    else "Play a few songs or add favourites, then tap Refresh.",
                )
            }
        }

        items(sections, key = { "fy_${it.id}" }) { section ->
            Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Box(Modifier.padding(horizontal = Gut)) {
                    Section(
                        section.title,
                        action = if (section.cards.isNotEmpty()) "Play all" else null,
                        onAction = { section.cards.firstOrNull()?.let { onPlay(section, it.track) } },
                    )
                }
                if (section.subtitle.isNotBlank()) {
                    Label(section.subtitle, p.sub, Modifier.padding(horizontal = Gut).padding(bottom = 9.dp))
                }
                if (section.cards.isEmpty()) {
                    section.notice?.let { text ->
                        Box(Modifier.padding(horizontal = Gut)) { Label(text, p.sub) }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = Gut),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(section.cards, key = { "card:${it.track.provider}:${it.track.id}" }) { card ->
                            val active = card.track.sameAs(current)
                            Column(Modifier.width(150.dp)) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .pressScale(target = 0.96f, onClickLabel = "Play ${card.track.title}") {
                                            onPlay(section, card.track)
                                        },
                                ) {
                                    Cover(card.track, Modifier.fillMaxWidth().aspectRatio(1f), shape = EdgeCover)
                                    if (active) {
                                        Box(
                                            Modifier.matchParentSize().background(Color(0xFF050508).copy(alpha = 0.56f), EdgeCover),
                                            contentAlignment = Alignment.Center,
                                        ) { Symbol(Glyph.Bars, "Current track", LimeFill, 26.dp) }
                                    }
                                }
                                TrackTitle(card.track, active, Modifier.padding(top = 7.dp))
                                if (card.reason.isNotBlank()) {
                                    Text(
                                        card.reason,
                                        color = p.limeInk.copy(alpha = 0.9f),
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                Row(
                                    Modifier
                                        .heightIn(min = 36.dp)
                                        .pressScale(target = 0.94f, onClickLabel = "Not for me: ${card.track.title}") {
                                            onNotForMe(card.track)
                                        }
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Symbol(Glyph.Remove, tint = p.sub, size = 12.dp)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Not for me", color = p.sub, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!loading && sections.isNotEmpty() && motion) {
            item(key = "footer") {
                Label(
                    "Built on this device from your plays, skips, saves and favourites.",
                    p.sub.copy(alpha = 0.8f),
                    Modifier.padding(horizontal = Gut).padding(top = 8.dp),
                )
            }
        }
    }
}
