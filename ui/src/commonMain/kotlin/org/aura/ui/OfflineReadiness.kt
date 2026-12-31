package org.aura.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OfflineReadinessSheet(
    state: OfflineReadinessState,
    onPlayAvailable: (Playlist) -> Unit,
    onDownloadMissing: (Playlist) -> Unit,
    onRecheck: (Playlist) -> Unit,
    onDismiss: () -> Unit,
) {
    val playlist = state.playlist ?: return
    val report = state.report
    val p = O
    val maxHeight = (LocalWindowInfo.current.containerSize.height / LocalDensity.current.density * 0.82f).dp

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
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(horizontal = Gut)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Heading("Available offline", 23)
                    Text(
                        playlist.name,
                        color = p.sub,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Tool(Glyph.Remove, "Close offline check", tint = p.sub, size = 20.dp, action = onDismiss)
            }

            Spacer(Modifier.height(12.dp))

            when {
                state.scanning && report == null -> {
                    Column(
                        Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Checking local files and downloads…", color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("No network requests are made during this check.", color = p.sub, fontSize = 12.sp)
                    }
                }
                report != null -> {
                    val durationText = when {
                        report.readyCount == 0 -> "0:00 ready"
                        report.readyDurationMs <= 0L -> "duration unknown"
                        report.hasUnknownReadyDuration -> "at least ${clock(report.readyDurationMs)}"
                        else -> clock(report.readyDurationMs)
                    }
                    Column(
                        Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single, fill = p.raised).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${report.readyCount} of ${report.totalCount} ready",
                                color = if (report.isFullyReady) p.limeInk else p.ink,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(durationText, color = p.sub, fontSize = 13.sp)
                        }
                        val breakdown = buildList {
                            if (report.downloadableUnique.isNotEmpty()) {
                                add("${report.downloadableUnique.size} unique eligible to download")
                            }
                            if (report.incompleteCount > 0) add("${report.incompleteCount} incomplete")
                            if (report.missingCount > 0) add("${report.missingCount} missing")
                            if (report.restrictedCount > 0) add("${report.restrictedCount} restricted")
                        }
                        if (breakdown.isNotEmpty()) {
                            Text(breakdown.joinToString(" · "), color = p.sub, fontSize = 12.sp, lineHeight = 16.sp)
                        } else if (report.isFullyReady) {
                            Text("All ordered tracks are readable offline.", color = p.sub, fontSize = 12.sp)
                        }
                        if (state.revalidating) {
                            Text("Revalidating files before playback…", color = p.limeInk, fontSize = 12.sp)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    if (report.items.isEmpty()) {
                        Text("This playlist is empty.", color = p.sub, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(SegmentGap),
                        ) {
                            itemsIndexed(
                                report.items,
                                key = { _, item -> "off:${item.index}:${item.track.provider}:${item.track.id}" },
                            ) { idx, item ->
                                val badgeColor = when (item.status) {
                                    OfflineItemStatus.Ready -> p.limeInk
                                    OfflineItemStatus.Downloadable -> p.ink
                                    OfflineItemStatus.Incomplete -> p.sub
                                    OfflineItemStatus.Missing, OfflineItemStatus.Restricted -> p.sub
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .surfacePanel(segmentPos(idx, report.items.size))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        (idx + 1).toString().padStart(2, '0'),
                                        color = p.sub,
                                        fontSize = 12.sp,
                                        modifier = Modifier.width(26.dp),
                                    )
                                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                        Text(
                                            item.track.title,
                                            color = p.ink,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${item.track.artist.name} · ${item.detail}",
                                            color = p.sub,
                                            fontSize = 11.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        item.status.label,
                                        color = badgeColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    val canPlay = report.readyCount > 0 && !state.revalidating
                    val canDownload = report.downloadableUnique.isNotEmpty() && !state.revalidating
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier
                                .weight(1f)
                                .pressScale(enabled = canDownload, target = 0.97f) {
                                    onDownloadMissing(playlist.copy(tracks = report.downloadableUnique))
                                }
                                .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = p.raised)
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (report.incompleteCount > 0) "Repair downloads" else "Download missing",
                                color = if (canDownload) p.ink else p.sub.copy(alpha = 0.45f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .pressScale(enabled = canPlay, target = 0.97f) { onPlayAvailable(playlist) }
                                .surfacePanel(SegmentPos.Single, shape = EdgePill, fill = if (canPlay) p.lime else p.raised)
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "Play available",
                                color = if (canPlay) p.onLime else p.sub.copy(alpha = 0.45f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { onRecheck(playlist) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Check again", color = p.sub, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
