package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StatsSheet(
    monthStats: ListeningStats,
    allStats: ListeningStats,
    current: Track?,
    onPlay: (List<Track>, Track) -> Unit,
    onOpenArtist: (String) -> Unit,
    onShare: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    recommendationQuality: RecommendationQuality = RecommendationQuality(),
) {
    val p = O
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = p.sheetBg,
            title = { Heading("Clear listening stats?", 22) },
            text = { Text("This also resets learned recommendations. Recent tracks, favourites and playlists stay saved.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
    var allTime by remember { mutableStateOf(false) }
    val selectedStats = if (allTime) allStats else monthStats
    val active = remember(selectedStats) {
        val merged = selectedStats.topTracks.groupBy { it.track.dedupKey() }.values.map { rows ->
            val best = rows.maxWith(compareBy<RankedTrack> { it.track.hasPlaybackSource() }.thenBy { it.plays })
            best.copy(plays = rows.sumOf { it.plays }, totalMs = rows.sumOf { it.totalMs })
        }.sortedWith(compareByDescending<RankedTrack> { it.plays }.thenByDescending { it.totalMs })
        selectedStats.copy(topTracks = merged)
    }
    val windowLabel = if (allTime) "All time" else "Last 30 days"
    val maxHeight = (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density * 0.84f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.34f), EdgePill))
        },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .background(
                    Brush.verticalGradient(
                        0f to p.lime.copy(alpha = if (p.dark) 0.08f else 0.05f),
                        0.32f to Color.Transparent,
                    ),
                ),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Gut)
                    .padding(bottom = 28.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)) {
                    Heading("Your recap", 26, Modifier.weight(1f), pixel = true)
                    if (active.totalPlays > 0) {
                        TextButton({ onShare(active.recapShareText(windowLabel)) }) {
                            Text("Share", color = p.limeInk, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(false to "Last 30 days", true to "All time").forEach { (isAll, label) ->
                        val selected = allTime == isAll
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(EdgePill)
                                .background(if (selected) p.lime else p.raised)
                                .pressScale(target = 0.97f) { allTime = isAll }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                label,
                                color = if (selected) p.onLime else p.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                // Pixel-accented recap summary card
                Column(
                    Modifier
                        .fillMaxWidth()
                        .surfacePanel(SegmentPos.Single, active = true)
                        .padding(18.dp),
                ) {
                    Caption(windowLabel, p.limeInk)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(Modifier.weight(1f)) {
                            Heading("${active.totalMinutes}", 34, pixel = true)
                            Label("minutes listened")
                        }
                        Column(Modifier.weight(1f)) {
                            Heading("${active.totalPlays}", 34, pixel = true)
                            Label(if (active.totalPlays == 1L) "play" else "plays")
                        }
                    }
                    active.topArtists.firstOrNull()?.let { top ->
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Top artist · ${top.name}",
                            color = p.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (recommendationQuality.hasData) {
                    Spacer(Modifier.height(14.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .surfacePanel(SegmentPos.Single)
                            .padding(16.dp),
                    ) {
                        Caption("Recommendation quality", p.limeInk)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            recommendationQuality.summaryLine(),
                            color = p.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Label(
                            "${recommendationQuality.overall.plays} plays from For you · " +
                                "${recommendationQuality.overall.repeats} repeats · " +
                                "${recommendationQuality.overall.notForMe} not for me",
                            p.sub,
                        )
                    }
                }

                if (active.totalPlays == 0L) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "Play a few songs and Orphic will build your listening recap and Forgotten favourites right here — completely offline on your device.",
                        color = p.sub,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                } else {
                    if (active.topTracks.isNotEmpty()) {
                        Section("Top tracks")
                        val queue = active.topTracks.map { it.track }
                        Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                            active.topTracks.forEachIndexed { idx, entry ->
                                TrackRow(
                                    entry.track,
                                    entry.track.sameAs(current),
                                    { onPlay(queue, entry.track) },
                                    pos = segmentPos(idx, active.topTracks.size),
                                    status = "#${idx + 1} · ${entry.plays} plays",
                                )
                            }
                        }
                    }
                    if (active.topArtists.isNotEmpty()) {
                        Section("Top artists")
                        Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                            active.topArtists.forEachIndexed { idx, artist ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .pressScale(target = 0.98f) { onDismiss(); onOpenArtist(artist.name) }
                                        .surfacePanel(segmentPos(idx, active.topArtists.size))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Sleeve(artist.artwork, artist.name, Modifier.size(44.dp), RoundedCornerShape(50))
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(artist.name, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${artist.plays} plays · ${artist.totalMs / 60_000L} min", color = p.sub, fontSize = 12.sp)
                                    }
                                    Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.7f), size = 16.dp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    TextButton({ confirmClear = true }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Clear listening stats", color = p.sub, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
