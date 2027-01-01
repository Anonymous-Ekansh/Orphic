package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*
import kotlinx.coroutines.launch

@Composable internal fun TrackTitle(track: Track, active: Boolean, modifier: Modifier, marquee: Boolean = active, status: String? = null) {
    val p = O
    val useMarquee = marquee && LocalMarquee.current && LocalMotion.current
    val titleModifier = if (useMarquee) Modifier.basicMarquee(iterations = Int.MAX_VALUE) else Modifier
    Column(modifier) {
        Text(
            track.title,
            color = if (active) p.limeInk else p.ink,
            maxLines = 1,
            fontWeight = FontWeight.SemiBold,
            overflow = TextOverflow.Ellipsis,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            modifier = titleModifier,
        )
        Label(if (status == null) track.artist.name else status + " · " + track.artist.name,
            p.sub, modifier = Modifier.padding(top = 2.dp))
    }
}

/** Strips platform attribution strings (including legacy saved "via ..." credits) from UI labels. */
internal fun displayLicense(raw: String?): String? {
    val clean = raw?.trim().orEmpty()
    if (clean.isEmpty()) return null
    val lower = clean.lowercase()
    if (lower.contains("via youtube") || lower.contains("via spotify") || lower == "youtube" || lower == "spotify") {
        return null
    }
    return clean
}

@Composable internal fun SourceCredit(track: Track) {
    val p = O
    val links = LocalUriHandler.current
    val credit = track.credit
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (credit != null) {
            TextButton(
                { runCatching { links.openUri(credit.page) } },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
            ) {
                Text(
                    listOfNotNull("${track.provider} source", displayLicense(credit.license)).joinToString(" · ") + " ↗",
                    color = p.sub,
                    fontSize = 12.sp,
                )
            }
            credit.licenseUrl?.let { url ->
                TextButton(
                    { runCatching { links.openUri(url) } },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text("Licence", color = p.limeInk, fontSize = 12.sp)
                }
            }
        } else if (track.provider == "Device") {
            Badge(if (track.isDownloadedLocal()) "Downloaded" else "On device")
        }
    }
}

@Composable internal fun TrackRow(
    track: Track,
    active: Boolean,
    play: () -> Unit,
    playlist: Pair<Playlist, Int>? = null,
    pos: SegmentPos = SegmentPos.Single,
    remove: (() -> Unit)? = null,
    status: String? = null,
    highlightSurface: Boolean = true,
) {
    val p = O
    val actions = LocalActions.current
    val motion = LocalMotion.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val playable = track.hasPlaybackSource()
    val canSwipeQueue = playable && remove == null
    val swipeOffset = remember { Animatable(0f) }
    val rowClick: () -> Unit = if (playable) play else ({ actions.options(track, playlist) })
    Box(
        Modifier
            .fillMaxWidth()
            .clip(segmentShape(pos)),
    ) {
        if (canSwipeQueue && swipeOffset.value > 8f) {
            Row(
                Modifier
                    .matchParentSize()
                    .background(p.lime.copy(alpha = (swipeOffset.value / 140f).coerceIn(0.16f, 0.34f)))
                    .padding(start = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Symbol(Glyph.Queue, tint = p.limeInk, size = 18.dp)
                Spacer(Modifier.width(6.dp))
                Text("Queue", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = swipeOffset.value }
                .then(
                    if (!canSwipeQueue) Modifier else Modifier.pointerInput(track.provider, track.id) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                if (swipeOffset.value >= 64.dp.toPx()) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    actions.engine.append(track)
                                }
                                scope.launch {
                                    if (motion) swipeOffset.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 460f))
                                    else swipeOffset.snapTo(0f)
                                }
                            },
                            onDragCancel = {
                                scope.launch { swipeOffset.snapTo(0f) }
                            },
                        ) { change, delta ->
                            val next = (swipeOffset.value + delta).coerceIn(0f, 110.dp.toPx())
                            if (next > 0f || swipeOffset.value > 0f) {
                                change.consume()
                                scope.launch { swipeOffset.snapTo(next) }
                            }
                        }
                    },
                )
                .pressScale(
                    target = 0.98f,
                    onClickLabel = if (playable) "Play ${track.title}" else "Details for ${track.title}",
                    onClick = rowClick,
                )
                .then(
                    if (active && highlightSurface) Modifier.surfacePanel(pos, active = true)
                    else Modifier.clip(segmentShape(pos))
                )
                .padding(start = if (active && highlightSurface) 8.dp else 0.dp, end = if (active && highlightSurface) 4.dp else 0.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        Box(contentAlignment = Alignment.Center) {
            Cover(track, Modifier.size(50.dp), shape = RoundedCornerShape(11.dp))
            if (active) Box(
                Modifier
                    .size(50.dp)
                    .background(Color(0xff050508).copy(alpha = 0.62f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Symbol(Glyph.Bars, "Current track", LimeFill, 22.dp)
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            TrackTitle(track, active, Modifier.fillMaxWidth(), status = status)
            if (!playable) {
                Spacer(Modifier.height(3.dp))
                Badge("${track.provider} · Metadata only")
            } else displayLicense(track.credit?.license)?.let { lic ->
                Text(
                    lic,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = p.sub.copy(alpha = 0.82f),
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        if (track.durationMs > 0 && remove == null) Label(clock(track.durationMs), p.sub, Modifier.padding(end = 2.dp), tabular = true)
        if (remove != null) Tool(Glyph.Remove, "Remove ${track.title} from queue", p.sub, 19.dp, action = remove)
        else Tool(Glyph.More, "Options for ${track.title}", p.sub, 20.dp) { actions.options(track, playlist) }
        }
    }
}

@Composable internal fun Favourite(track: Track) {
    val p = O
    val actions = LocalActions.current
    val liked = actions.saved.favourite(track)
    var event by remember(track.provider, track.id) { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    Box(contentAlignment = Alignment.Center) {
        Tool(
            if (liked) Glyph.Saved else Glyph.Heart,
            if (liked) "Remove favourite" else "Add favourite",
            if (liked) p.limeInk else p.ink,
            23.dp,
        ) {
            if (!liked) event++
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            actions.change { it.toggle(track) }
        }
        key(track.provider, track.id) { PixelGlints(event, p.limeInk, Modifier.matchParentSize()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun TrackOptions(
    track: Track,
    origin: Pair<Playlist, Int>?,
    state: Playback,
    forget: (Track) -> Unit,
    onGoToAlbum: ((Track) -> Unit)? = null,
    onFindPlayable: (Track) -> Unit,
    close: () -> Unit,
) {
    val p = O
    val a = LocalActions.current
    var choosing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val playable = track.hasPlaybackSource()
    fun save(title: String) {
        a.change { it.save(title, track) }
        close()
    }
    ModalBottomSheet(
        close,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = p.sheetBg,
        contentColor = p.ink,
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 6.dp).size(38.dp, 4.dp).background(p.sub.copy(alpha = 0.32f), EdgePill))
        },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Gut)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)) {
                Cover(track, Modifier.size(56.dp), shape = RoundedCornerShape(13.dp))
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    TrackTitle(track, false, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    SourceCredit(track)
                }
                if (playable) Favourite(track)
            }
            if (choosing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tool(Glyph.Back, "Back", size = 20.dp) { choosing = false }
                    Heading("Add to playlist", 21)
                }
                Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        name,
                        { name = it.take(60) },
                        Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("New playlist") },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.limeInk,
                            unfocusedBorderColor = p.hairlineStrong,
                            focusedLabelColor = p.limeInk,
                            unfocusedLabelColor = p.sub,
                            focusedTextColor = p.ink,
                            unfocusedTextColor = p.ink,
                            cursorColor = p.limeInk,
                        ),
                    )
                    Spacer(Modifier.width(8.dp))
                    val valid = name.isNotBlank() && a.saved.playlists.none { it.name.equals(name.trim(), true) }
                    Box(
                        Modifier
                            .pressScale(enabled = valid, target = 0.96f) { save(name.trim()) }
                            .surfacePanel(
                                SegmentPos.Single,
                                shape = EdgePill,
                                fill = if (valid) p.lime else p.raised,
                            )
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text("Create", color = if (valid) p.onLime else p.sub.copy(alpha = 0.5f), fontWeight = FontWeight.SemiBold)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    a.saved.playlists.forEachIndexed { idx, list ->
                        val added = list.tracks.any(track::sameAs)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressScale(enabled = !added, target = 0.98f) { save(list.name) }
                                .surfacePanel(segmentPos(idx, a.saved.playlists.size), active = added)
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Symbol(Glyph.Library, tint = if (added) p.limeInk else p.sub, size = 21.dp)
                            Text(list.name, Modifier.weight(1f).padding(horizontal = 12.dp), color = if (added) p.sub else p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            if (added) Symbol(Glyph.Check, "Already added", p.limeInk, 18.dp)
                        }
                    }
                }
            } else {
                val actionsList = buildList {
                    if (playable) {
                        add(Triple(Glyph.Queue, "Add to queue") { a.engine.append(track); close() })
                        add(Triple(Glyph.Add, "Add to playlist") { choosing = true })
                        add(Triple(Glyph.Spark, "Start Mix Builder") { a.startSideB(track); close() })
                    }
                    if (!playable) {
                        add(Triple(Glyph.Search, "Find playable version") { close(); onFindPlayable(track) })
                    }
                    if (onGoToAlbum != null) {
                        track.album?.title?.takeIf { it.isNotBlank() }?.let {
                            add(Triple(Glyph.Library, "Go to album") {
                                onGoToAlbum(track)
                                close()
                            })
                        }
                    }
                    if (track.availability == Availability.Stream) {
                        when (val dl = a.downloadState(track)) {
                            is DownloadState.Downloading -> add(Triple(Glyph.Download, "Downloading ${dl.progress}%…") { })
                            DownloadState.Completed -> add(Triple(Glyph.Trash, "Remove offline download") {
                                a.removeDownload(track)
                                close()
                            })
                            is DownloadState.Failed -> if (track.provider == "YouTube") {
                                add(Triple(Glyph.Download, "Retry offline download") {
                                    a.downloadTrack(track)
                                    close()
                                })
                            }
                            DownloadState.Idle -> if (track.provider == "YouTube") {
                                add(Triple(Glyph.Download, "Download for offline") {
                                    a.downloadTrack(track)
                                    close()
                                })
                            }
                        }
                    }
                    if (track.availability == Availability.Stream && origin == null) {
                        add(Triple(Glyph.Remove, "Not interested") {
                            a.change { it.hideTrack(track) }
                            close()
                        })
                        if (RecommendationEngine.isHideableArtist(track.artist.name)) {
                            val primary = track.artist.name.substringBefore(",").trim()
                            add(Triple(Glyph.Remove, "Hide $primary") {
                                a.change { it.hideArtist(primary) }
                                close()
                            })
                        }
                    }
                    if (origin != null) {
                        val (pl, idx) = origin
                        if (pl in a.saved.playlists && pl.tracks.getOrNull(idx) == track) {
                            fun move(to: Int) {
                                a.change { if (pl in it.playlists) it.moveTrackInPlaylist(pl.name, idx, to) else it }
                                close()
                            }
                            if (idx > 0) add(Triple(Glyph.Up, "Move up in playlist") { move(idx - 1) })
                            if (idx < pl.tracks.lastIndex) add(Triple(Glyph.Down, "Move down in playlist") { move(idx + 1) })
                            add(Triple(Glyph.Remove, "Remove from playlist") { a.change { it.removeAt(pl, idx) }; close() })
                        }
                    }
                    if (track.provider == "Device") {
                        val queued = state.queue.any(track::sameAs)
                        add(
                            Triple(
                                Glyph.Folder,
                                if (queued) "Remove from queue first" else "Remove from library",
                            ) { if (!queued) { forget(track); close() } }
                        )
                    }
                }
                if (!playable) {
                    Box(Modifier.fillMaxWidth().surfacePanel(SegmentPos.Single).padding(14.dp)) {
                        Text(
                            "This listing provides metadata only and cannot be played directly.",
                            color = p.sub, fontSize = 13.sp, lineHeight = 18.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    actionsList.forEachIndexed { idx, (icon, label, action) ->
                        val disabled = label == "Remove from queue first"
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressScale(enabled = !disabled, target = 0.98f, onClick = action)
                                .surfacePanel(segmentPos(idx, actionsList.size))
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Symbol(icon, tint = if (disabled) p.sub.copy(alpha = 0.45f) else p.ink, size = 21.dp)
                            Text(
                                label,
                                Modifier.weight(1f).padding(start = 12.dp),
                                color = if (disabled) p.sub else p.ink,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(22.dp))
        }
    }
}

@Composable
private fun PlaylistActionButton(
    description: String,
    active: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val p = O
    Box(
        Modifier
            .size(48.dp)
            .clip(EdgePill)
            .background(if (active) p.lime.copy(alpha = if (p.dark) 0.16f else 0.24f) else p.raised)
            .border(0.8.dp, if (active) p.limeInk.copy(alpha = 0.36f) else p.hairlineStrong, EdgePill)
            .pressScale(target = 0.92f, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable internal fun PlaylistArt(playlist: Playlist, modifier: Modifier) {
    val tiles = remember(playlist.tracks) {
        playlist.tracks.asSequence().mapNotNull { it.artwork?.takeIf(String::isNotBlank) }
            .distinct().take(4).toList()
    }
    if (tiles.size < 4) {
        Sleeve(tiles.firstOrNull(), playlist.name, modifier, Edge)
        return
    }
    Column(modifier.clip(Edge), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        repeat(2) { y ->
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                repeat(2) { x ->
                    Sleeve(tiles[y * 2 + x], playlist.name, Modifier.weight(1f).fillMaxHeight(),
                        androidx.compose.ui.graphics.RectangleShape)
                }
            }
        }
    }
}

@Composable
private fun RowScope.LibraryShortcut(name: String, count: Int, more: Boolean, mark: Mark, open: () -> Unit) {
    val p = O
    val color = if (mark == Mark.Heart) Color(0xffff89af) else Color(0xff8ad9ff)
    val fill = lerp(p.panel, color, if (p.dark) .13f else .25f)
    Column(Modifier.weight(1f).fillMaxHeight().clip(EdgeCover).background(fill).pressScale(onClick = open)
        .drawBehind {
            val cell = 4.dp.toPx()
            for (y in 0..9) for (x in 0..13) {
                if ((x * 17 + y * 3) % 11 > 10 - x / 2 - y) {
                    drawRect(color.copy(alpha = .42f), Offset(size.width - (x + 1) * cell, y * cell),
                        Size(cell, cell))
                }
            }
        }.padding(horizontal = 15.dp, vertical = 13.dp)) {
        PixelMark(mark, if (p.dark) color else p.ink, 25.dp)
        Spacer(Modifier.height(12.dp))
        Text(name, color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Label(if (more) count.toString() + "+ tracks" else plural(count, "track"),
            modifier = Modifier.padding(top = 2.dp), tabular = true)
    }
}

private val categories = listOf("Playlists", "Artists", "Albums", "Recent")

@Composable
private fun Modifier.libraryPaging(current: String, select: (String) -> Unit): Modifier {
    val motion = LocalMotion.current
    val feedback = LocalHapticFeedback.current
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val index = categories.indexOf(current)
    val onSelect by rememberUpdatedState(select)
    val settle = remember { Animatable(0f) }
    var previous by remember { mutableIntStateOf(index) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(index, dragging, motion) {
        val changed = index != previous
        val direction = if (index > previous) sign else -sign
        previous = index
        if (!dragging) {
            val start = if (changed) direction * 26f else drag
            drag = 0f
            settle.snapTo(if (motion) start else 0f)
            if (motion && start != 0f) settle.animateTo(0f, spring(.9f, 490f))
        }
    }
    return pointerInput(index, sign) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f; dragging = true },
            onDragCancel = { dragging = false },
            onDragEnd = {
                if (kotlin.math.abs(distance) >= 50.dp.toPx()) {
                    val next = index + if (distance * sign < 0) 1 else -1
                    if (next in categories.indices) {
                        feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(categories[next])
                    }
                }
                dragging = false
            },
        ) { change, delta ->
            change.consume()
            distance += delta
            val limit = if ((distance * sign > 0 && index == 0) ||
                (distance * sign < 0 && index == categories.lastIndex)) 9f else 32f
            drag = (distance / density * .34f).coerceIn(-limit, limit)
        }
    }.graphicsLayer {
        val offset = if (!motion) 0f else if (dragging) drag else settle.value
        translationX = offset.dp.toPx()
        alpha = 1f - kotlin.math.abs(offset) / 125f
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable internal fun Library(
    page: Page,
    current: Track?,
    add: () -> Unit,
    more: () -> Unit,
    settings: () -> Unit,
    queue: () -> Unit,
    openImport: () -> Unit = {},
    exportPlaylist: (Playlist) -> Unit,
    openStats: () -> Unit,
    onSyncPlaylist: (Playlist) -> Unit = {},
    reselect: Int,
) {
    val p = O
    val a = LocalActions.current
    val bottomPad = LocalBottomPadding.current
    var category by rememberSaveable {
        mutableStateOf(if (a.saved.playlists.isEmpty() && a.saved.recent.isNotEmpty()) "Recent" else "Playlists")
    }
    var shortcut by rememberSaveable { mutableStateOf<String?>(null) }
    val prefs = a.saved
    val roadMix by produceState<Playlist?>(null, prefs.predictiveOfflineMixes, prefs.pauseHistory,
        prefs.favourites, prefs.playlists, prefs.recent, prefs.hiddenTrackKeys, prefs.hiddenArtists) {
        value = null
        if (prefs.predictiveOfflineMixes) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            prefs.offlineMixSuggestion()
        }
    }
    val section = shortcut ?: category
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val list = a.saved.playlists.find { it.name == opened }
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val root = shortcut == null && list == null && group == null
    fun backToLibrary() {
        group = null
        opened = null
        shortcut = null
    }
    var sorting by remember { mutableStateOf(false) }
    val grouped = section == "Artists" || section == "Albums"
    val saved = if (!grouped) emptyList() else remember(page.tracks, a.saved.favourites, a.saved.playlists) {
        (page.tracks + a.saved.favourites + a.saved.playlists.flatMap { it.tracks })
            .distinctBy { it.provider to it.id }
    }
    val groups = remember(section, saved) {
        when (section) {
            "Artists" -> saved.groupBy { it.artist.name }
            "Albums" -> saved.filter { it.album != null }.groupBy { it.album!!.title + " · " + it.artist.name }
            else -> emptyMap()
        }
    }
    val names = remember(groups) { groups.keys.sortedBy { it.lowercase() } }
    val grid = (LocalWindowInfo.current.containerSize.width / LocalDensity.current.density / 160).toInt().coerceIn(2, 4)
    if (sorting) OptionSheet("Sort by", LibrarySort.entries.map { it to it.label }, a.saved.librarySort,
        onSelect = { mode -> a.change { it.copy(librarySort = mode) } }, onDismiss = { sorting = false })
    var confirm by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var renameDesc by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    BackHandler(!root, ::backToLibrary)
    if (renaming && list != null) {
        val trimmed = renameText.trim()
        val valid = trimmed.isNotEmpty() && (a.saved.playlists.none { it != list && it.name.equals(trimmed, true) })
        AlertDialog(
            { renaming = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Edit playlist", 22) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        renameText,
                        { renameText = it.take(60) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("Playlist name", color = p.sub) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.limeInk,
                            unfocusedBorderColor = p.hairlineStrong,
                            focusedTextColor = p.ink,
                            unfocusedTextColor = p.ink,
                            cursorColor = p.limeInk,
                        ),
                    )
                    OutlinedTextField(
                        renameDesc,
                        { renameDesc = it.take(160) },
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                        placeholder = { Text("Description (optional)", color = p.sub) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = p.limeInk,
                            unfocusedBorderColor = p.hairlineStrong,
                            focusedTextColor = p.ink,
                            unfocusedTextColor = p.ink,
                            cursorColor = p.limeInk,
                        ),
                    )
                }
            },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    a.change { if (list in it.playlists) it.updatePlaylist(list.name, trimmed, renameDesc) else it }
                    opened = trimmed
                    renaming = false
                }, enabled = valid) {
                    Text("Save", color = if (valid) p.limeInk else p.sub.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton({ renaming = false }) { Text("Cancel", color = p.sub) } },
        )
    }
    if (confirm && list != null) {
        AlertDialog(
            { confirm = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Delete playlist?", 22) },
            text = { Text("Your audio files will stay on this device.") },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    a.change { it.copy(playlists = it.playlists.filterNot { pl -> pl == list }) }
                    confirm = false
                    opened = null
                }) { Text("Delete", color = p.limeInk, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirm = false }) { Text("Cancel", color = p.sub) } },
        )
    }
    if (creating) {
        val trimmed = newName.trim()
        val valid = trimmed.isNotEmpty() && a.saved.playlists.none { it.name.equals(trimmed, true) }
        AlertDialog(
            { creating = false; newName = "" },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("New playlist", 22) },
            text = {
                OutlinedTextField(
                    newName,
                    { newName = it.take(60) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Playlist name", color = p.sub) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.limeInk,
                        unfocusedBorderColor = p.hairlineStrong,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                    ),
                )
            },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    a.change { current ->
                        if (current.playlists.any { it.name.equals(trimmed, true) }) current
                        else current.copy(playlists = current.playlists + Playlist(trimmed, emptyList()))
                    }
                    category = "Playlists"
                    creating = false
                    newName = ""
                }, enabled = valid) {
                    Text("Create", color = if (valid) p.limeInk else p.sub.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton({ creating = false; newName = "" }) { Text("Cancel", color = p.sub) } },
        )
    }
    val rawTracks = list?.tracks ?: group?.let { groups[it].orEmpty() } ?: when (section) {
        "Favourites" -> a.saved.favourites
        "Recent" -> a.saved.recent
        "Local" -> page.tracks
        else -> emptyList()
    }
    val tracks = remember(rawTracks, a.saved.librarySort) { rawTracks.sortedByMode(a.saved.librarySort) }
    // Stable sorting preserves occurrence order for equal rows. Edit the original slot.
    val positions = remember(rawTracks, tracks) {
        val indices = rawTracks.indices.groupBy { rawTracks[it] }.mapValues { ArrayDeque(it.value) }
        tracks.map { indices.getValue(it).removeFirst() }
    }
    val rootScroll = categories.associateWith { key(it) { rememberLazyListState() } }
    val motion = LocalMotion.current
    var lastTap by remember { mutableIntStateOf(reselect) }
    LaunchedEffect(reselect) {
        if (lastTap == reselect) return@LaunchedEffect
        lastTap = reselect
        backToLibrary()
        val scroll = rootScroll.getValue(category)
        if (motion && scroll.firstVisibleItemIndex < 7) scroll.animateScrollToItem(0) else scroll.scrollToItem(0)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = if (root) Gut else 6.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (root) {
                Heading("Library", 32, Modifier.weight(1f), pixel = true)
                Tool(Glyph.Bars, "Recap and stats", action = openStats)
                Tool(Glyph.Queue, "Queue", action = queue)
                Tool(Glyph.Gear, "Settings", action = settings)
            } else {
                Tool(Glyph.Back, "Back", action = ::backToLibrary)
                Heading(when {
                    list != null -> "Playlist"
                    group != null -> section.dropLast(1)
                    section == "Local" -> "On device"
                    else -> section
                }, 23, Modifier.weight(1f))
                if (list != null) {
                    if (list.source != null && list.sourceId != null) {
                        Tool(Glyph.History, "Sync playlist", p.limeInk, 19.dp) { onSyncPlaylist(list) }
                    }
                    Tool(Glyph.Share, "Export playlist as M3U", p.ink, 19.dp) { exportPlaylist(list) }
                    Tool(Glyph.Edit, "Edit playlist", p.ink, 19.dp) {
                        renameText = list.name
                        renameDesc = list.description.orEmpty()
                        renaming = true
                    }
                    Tool(Glyph.Trash, "Delete playlist", p.sub, 19.dp) { confirm = true }
                } else if (section == "Local") {
                    TextButton(add) { Text("Add audio", color = p.limeInk) }
                }
            }
        }
        key(shortcut, opened, group) {
            LazyColumn(
                Modifier.fillMaxSize().then(if (root) Modifier.libraryPaging(category) { category = it } else Modifier),
                state = if (root) rootScroll.getValue(category) else rememberLazyListState(),
                contentPadding = PaddingValues(start = Gut, end = Gut, bottom = bottomPad),
            ) {
                if (root) {
                    item(key = "shortcuts") {
                        Row(Modifier.padding(top = 10.dp, bottom = 16.dp).height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LibraryShortcut("Favourites", a.saved.favourites.size, false, Mark.Heart) { shortcut = "Favourites" }
                            LibraryShortcut("On device", page.tracks.size, page.next != null, Mark.Folder) { shortcut = "Local" }
                        }
                    }
                    if (prefs.predictiveOfflineMixes) roadMix?.let { mix ->
                        item(key = "roadMix") {
                            SettingsValueRow(
                                icon = Glyph.Download,
                                title = mix.name,
                                subtitle = "Review ${mix.tracks.size} suggestions and play saved tracks.",
                                pos = SegmentPos.Single,
                                onClick = { a.checkOfflineReadiness(mix) },
                            )
                        }
                    }
                    stickyHeader(key = "categories") {
                        Column(Modifier.fillMaxWidth().background(p.bg)) {
                            BrowseTabs(categories, category) { category = it }
                            HorizontalDivider(color = p.hairline)
                        }
                    }
                }
                item {
                    val detail = list?.name ?: group
                    if (detail != null) {
                        val albumGroup = group != null && section == "Albums"
                        val first = tracks.firstOrNull()
                        val heroTitle = if (albumGroup) first?.album?.title ?: detail else detail
                        val heroArt = if (albumGroup) first?.album?.artwork ?: first?.artwork else first?.artwork
                        val heroMeta = if (albumGroup) {
                            listOfNotNull(first?.artist?.name, plural(tracks.size, "track")).joinToString(" · ")
                        } else {
                            listOfNotNull(
                                list?.description?.takeIf { it.isNotBlank() },
                                plural(tracks.size, "track"),
                            ).joinToString(" · ")
                        }
                        CollectionHero(heroTitle, heroArt, heroMeta, section == "Artists", list)
                    }
                    if (section == "Playlists" && list == null && a.saved.playlists.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label(plural(a.saved.playlists.size, "playlist"), modifier = Modifier.weight(1f))
                            TextButton(openImport) {
                                Text("Import", color = p.sub)
                            }
                            TextButton({ creating = true }) {
                                Symbol(Glyph.Add, tint = p.limeInk, size = 17.dp)
                                Text("New", Modifier.padding(start = 5.dp), color = p.limeInk)
                            }
                        }
                    } else if ((detail != null || !grouped && section != "Playlists") && tracks.isNotEmpty()) {
                        val playlist = list ?: if (section == "Local") null else Playlist(detail ?: section, tracks)
                        val playlistDownload = playlist?.let { a.playlistDownloads[it.name] }
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            tracks.firstOrNull { it.hasPlaybackSource() }?.let { first ->
                                PlayButton { a.engine.play(Playlist(detail ?: section, tracks), first) }
                            }
                            if (playlist != null && tracks.any { it.hasPlaybackSource() }) {
                                Spacer(Modifier.width(8.dp))
                                PlaylistActionButton(
                                    description = "Shuffle " + playlist.name,
                                    content = { Symbol(Glyph.Shuffle, tint = p.ink, size = 18.dp) },
                                    onClick = { a.engine.playShuffled(playlist.copy(tracks = tracks)) },
                                )
                            }
                            if (playlist != null) {
                                Spacer(Modifier.width(8.dp))
                                PlaylistActionButton(
                                    description = if (playlistDownload != null) "Downloading " + playlist.name else "Download " + playlist.name,
                                    active = playlistDownload != null,
                                    content = {
                                        if (playlistDownload != null) {
                                            CircularProgressIndicator(
                                                progress = { if (playlistDownload.total > 0) playlistDownload.finished.toFloat() / playlistDownload.total else 0f },
                                                modifier = Modifier.size(18.dp),
                                                color = p.limeInk,
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Symbol(Glyph.Download, tint = p.ink, size = 18.dp)
                                        }
                                    },
                                    onClick = { a.downloadPlaylist(playlist) },
                                )

                            }
                            Spacer(Modifier.weight(1f))
                            TextButton({ sorting = true }) { Text("Sort by · " + a.saved.librarySort.label, color = p.sub) }
                        }
                        if (playlist != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = { a.checkOfflineReadiness(playlist) }) {
                                    Text("Available offline", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (playlistDownload != null) TextButton({ a.cancelPlaylistDownload(playlist.name) }) {
                                    Text("Stop download", color = p.sub)
                                }
                            }
                        }
                        if (playlist != null && playlistDownload != null) {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 10.dp)
                                    .surfacePanel(SegmentPos.Single)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Symbol(Glyph.Download, tint = p.limeInk, size = 17.dp)
                                    Text(
                                        playlistDownload.currentTitle?.let { "Downloading “$it”" } ?: "Downloading playlist…",
                                        Modifier.weight(1f).padding(horizontal = 9.dp),
                                        color = p.ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Caption(playlistDownload.finished.toString() + " of " + playlistDownload.total, p.limeInk, tabular = true)
                                }
                                Spacer(Modifier.height(7.dp))
                                LinearProgressIndicator(
                                    progress = { if (playlistDownload.total > 0) playlistDownload.finished.toFloat() / playlistDownload.total else 0f },
                                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(EdgePill),
                                    color = p.limeInk,
                                    trackColor = p.ink.copy(alpha = 0.14f),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                if (section == "Local") {
                    items(a.playlistDownloads.keys.toList(), key = { "batch:$it" }) { name ->
                        val progress = a.playlistDownloads[name] ?: return@items
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (progress.total == 0) "Preparing $name" else
                                name + " · " + progress.finished + " of " + progress.total, Modifier.weight(1f),
                                color = p.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            TextButton({ a.cancelPlaylistDownload(name) }) { Text("Stop", color = p.limeInk) }
                        }
                    }
                    val activeDownloads = a.downloadStates.entries.mapNotNull { (key, st) ->
                        when (st) {
                            is DownloadState.Downloading -> Triple(key, st, true)
                            is DownloadState.Failed -> Triple(key, st, false)
                            else -> null
                        }
                    }
                    if (activeDownloads.isNotEmpty()) {
                        items(activeDownloads, key = { "dl:${it.first}" }) { (key, st, isRunning) ->
                            when (st) {
                                is DownloadState.Downloading -> Column(
                                    Modifier.fillMaxWidth().padding(bottom = 8.dp)
                                        .surfacePanel(SegmentPos.Single)
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Symbol(Glyph.Download, tint = p.limeInk, size = 18.dp)
                                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                            Text(
                                                st.title.ifBlank { "Downloading track" },
                                                color = p.ink,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (st.artist.isNotBlank()) {
                                                Text(st.artist, color = p.sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Caption(if (st.progress > 0) "${st.progress}%" else "Starting", p.limeInk, tabular = true)
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    if (st.progress > 0) {
                                        LinearProgressIndicator(
                                            progress = { st.progress / 100f },
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(EdgePill),
                                            color = p.limeInk,
                                            trackColor = p.ink.copy(alpha = 0.14f),
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(EdgePill),
                                            color = p.limeInk,
                                            trackColor = p.ink.copy(alpha = 0.14f),
                                        )
                                    }
                                }
                                is DownloadState.Failed -> Box(Modifier.padding(bottom = 8.dp)) {
                                    Notice(
                                        "${st.title.ifBlank { "Download" }}: ${st.message}",
                                        "Dismiss",
                                    ) { a.clearDownloadError(key) }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                if (grouped && group == null) {
                    if (groups.isEmpty()) item { Empty(Glyph.Library, "No saved " + section.lowercase(), "Import music or save songs with " + section.dropLast(1).lowercase() + " information.") }
                    if (section == "Albums") {
                        items(names.chunked(grid)) { pair ->
                            Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                pair.forEach { name ->
                                    val track = groups.getValue(name).first()
                                    Column(Modifier.weight(1f).pressScale { group = name }) {
                                        Cover(track, Modifier.fillMaxWidth().aspectRatio(1f), EdgeCover)
                                        Text(track.album?.title ?: name, Modifier.padding(top = 9.dp), fontWeight = FontWeight.SemiBold,
                                            color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Label(track.artist.name)
                                    }
                                }
                                repeat(grid - pair.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else items(names, key = { "artist:" + it }) { name ->
                        val members = groups.getValue(name)
                        Row(Modifier.fillMaxWidth().pressScale { group = name }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(members.first(), Modifier.size(58.dp), if (section == "Artists") RoundedCornerShape(50) else Edge)
                            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                Text(name, color = p.ink, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Label(plural(members.size, "track"))
                            }
                            Symbol(Glyph.Right, tint = p.sub, size = 18.dp)
                        }
                    }
                    if (page.next != null) item { TextButton(more) { Text("Load more local music", color = p.limeInk) } }
                    return@LazyColumn
                }
                if (section == "Playlists" && list == null) {
                    if (a.saved.playlists.isEmpty()) item {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Empty(
                                Glyph.Library,
                                "Your first playlist",
                                "Create one here, add songs from their menus, or import playlists.",
                                "New playlist",
                            ) { creating = true }
                            TextButton(openImport) {
                                Text("Import from link or account", color = p.limeInk, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    itemsIndexed(a.saved.playlists, key = { _, pl -> "playlist:" + pl.name }) { idx, pl ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressScale(target = 0.98f) { opened = pl.name }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlaylistArt(pl, Modifier.size(68.dp))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(pl.name, color = p.ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Label(plural(pl.tracks.size, "track"), p.sub, Modifier.padding(top = 2.dp), tabular = true)
                            }
                            val first = pl.tracks.firstOrNull { it.hasPlaybackSource() }
                            if (first != null) Tool(Glyph.Play, "Play " + pl.name, p.ink, 21.dp) {
                                a.engine.play(pl, first)
                            } else Symbol(Glyph.Right, tint = p.sub, size = 18.dp)
                        }
                        if (idx < a.saved.playlists.lastIndex) Spacer(Modifier.height(SegmentGap))
                    }
                } else {
                    if (tracks.isEmpty()) item {
                        when {
                            list != null -> Empty(Glyph.Library, "Empty playlist", "Add songs from their track menus.")
                            section == "Local" -> Empty(Glyph.Folder, "Your music lives here", "Import FLAC, AAC, M4A and other audio files from this device.", "Add audio", add)
                            section == "Favourites" -> Empty(Glyph.Heart, "No favourites yet", "Tap the heart on a song to save it here.")
                            else -> Empty(Glyph.History, "No listening history", "Tracks you play will appear here.")
                        }
                    }
                    itemsIndexed(tracks, key = { i, t -> t.provider + ":" + t.id + ":" + positions[i] }) { idx, t ->
                        TrackRow(
                            t,
                            t.sameAs(current),
                            { a.engine.play(Playlist(list?.name ?: group ?: section, tracks), t, idx) },
                            list?.let { it to positions[idx] },
                            pos = segmentPos(idx, tracks.size),
                            status = if (t.isDownloadedLocal()) "Downloaded" else null,
                        )
                        if (idx < tracks.lastIndex) Spacer(Modifier.height(SegmentGap))
                    }
                    if (section == "Local" && page.next != null) item {
                        Box(Modifier.fillMaxWidth().padding(top = 12.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .pressScale(onClick = more)
                                    .surfacePanel(SegmentPos.Single, shape = EdgePill)
                                    .padding(horizontal = 18.dp, vertical = 9.dp),
                            ) {
                                Text("Load more", color = p.limeInk, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

// During a drag the engine queue stays untouched. Indices in the preview always
// refer to the original list, including when the same song occurs more than once.
private class QueuePreview(tracks: List<Track>) {
    private val original = tracks.indices.toList()
    val keys = buildList {
        val counts = mutableMapOf<Pair<String, String>, Int>()
        for (track in tracks) {
            val id = track.provider to track.id
            val n = counts.getOrElse(id) { 0 }
            add(track.provider + ":" + track.id + ":" + n)
            counts[id] = n + 1
        }
    }
    var order by mutableStateOf(original)
        private set
    var source by mutableIntStateOf(-1)
        private set
    var top by mutableFloatStateOf(0f)
        private set
    var height = 0
        private set

    fun begin(index: Int, info: LazyListLayoutInfo) {
        val row = info.visibleItemsInfo.firstOrNull { it.key == keys[index] } ?: return
        top = row.offset.toFloat()
        height = row.size
        source = index
    }

    fun shift(dy: Float) { top += dy }

    fun update(info: LazyListLayoutInfo): Boolean {
        if (source < 0) return false
        val position = order.indexOf(source)
        val center = top + height * .5f
        val target = info.visibleItemsInfo.firstOrNull {
            val mid = it.offset + it.size * .5f
            (it.index == position - 1 && center < mid) || (it.index == position + 1 && center > mid)
        } ?: return false
        order = order.toMutableList().apply { add(target.index, removeAt(position)) }
        return true
    }

    fun edgeSpeed(info: LazyListLayoutInfo, band: Float): Float {
        val lower = top + height - info.viewportEndOffset + band
        val upper = top - info.viewportStartOffset - band
        return when {
            lower > 0 -> (lower / band).coerceAtMost(1f)
            upper < 0 -> (upper / band).coerceAtLeast(-1f)
            else -> 0f
        }
    }

    fun finish(engine: AudioEngine? = null) {
        val from = source
        val to = order.indexOf(from)
        source = -1
        order = original
        if (from >= 0 && to >= 0 && from != to) engine?.move(from, to)
    }
}

@Composable internal fun Queue(
    state: Playback,
    engine: AudioEngine,
    canHarmonicSort: Boolean = false,
    onHarmonicSort: () -> Unit = {},
) {
    val p = O
    val a = LocalActions.current
    val bottomPad = LocalBottomPadding.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val preview = remember(state.queue) { QueuePreview(state.queue) }
    var confirmClear by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveName by remember { mutableStateOf("") }

    if (confirmClear) {
        AlertDialog(
            { confirmClear = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Clear queue?", 22) },
            text = { Text("Removes ${plural(state.queue.size, "track")} from the active queue.") },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    engine.clear()
                    confirmClear = false
                }) { Text("Clear", color = p.limeInk, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel", color = p.sub) } },
        )
    }
    if (saving) {
        val trimmed = saveName.trim()
        val valid = trimmed.isNotEmpty() && a.saved.playlists.none { it.name.equals(trimmed, true) }
        AlertDialog(
            { saving = false; saveName = "" },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Save queue", 22) },
            text = {
                OutlinedTextField(
                    saveName,
                    { saveName = it.take(60) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Playlist name", color = p.sub) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.limeInk,
                        unfocusedBorderColor = p.hairlineStrong,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                    ),
                )
            },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    a.change { it.saveQueueAsPlaylist(trimmed, state.queue) }
                    saving = false
                    saveName = ""
                }, enabled = valid) {
                    Text("Save", color = if (valid) p.limeInk else p.sub.copy(alpha = 0.4f), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton({ saving = false; saveName = "" }) { Text("Cancel", color = p.sub) } },
        )
    }

    val rows = rememberLazyListState(initialFirstVisibleItemIndex = state.index.coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val motion = LocalMotion.current
    val compact = LocalWindowInfo.current.containerSize.height / density.density < 510
    val now by rememberUpdatedState(state.index)
    val currentVisible by remember(rows, preview) {
        derivedStateOf {
            rows.layoutInfo.visibleItemsInfo.any { it.key == preview.keys.getOrNull(now) }
        }
    }
    LaunchedEffect(preview, preview.source, rows) {
        if (preview.source < 0) return@LaunchedEffect
        val band = with(density) { 42.dp.toPx() }
        val maxSpeed = with(density) { 540.dp.toPx() }
        var last = withFrameNanos { it }
        while (preview.source >= 0) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - last) / 1_000_000_000f).coerceAtMost(.04f)
            last = frame
            val speed = preview.edgeSpeed(rows.layoutInfo, band)
            if (speed != 0f) rows.scrollBy(speed * seconds * maxSpeed)
            if (preview.update(rows.layoutInfo)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    Column(Modifier.padding(horizontal = Gut)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Heading("Queue", 28)
                if (state.queue.isNotEmpty()) Label("Track ${state.index + 1} of ${state.queue.size}", tabular = true)
            }
            if (state.queue.isNotEmpty()) {
                DownloadListTool("Queue") { a.downloadPlaylist(Playlist("Queue", state.queue)) }
                if (canHarmonicSort) {
                    Box(
                        Modifier
                            .pressScale(target = 0.96f, onClick = onHarmonicSort)
                            .surfacePanel(SegmentPos.Single, shape = EdgePill)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Text("Harmonic", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Box(
                    Modifier
                        .pressScale(target = 0.96f) {
                            saveName = "Queue ${a.saved.playlists.size + 1}"
                            saving = true
                        }
                        .surfacePanel(SegmentPos.Single, shape = EdgePill)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Symbol(Glyph.Add, tint = p.limeInk, size = 15.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("Save", color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.width(6.dp))
                Tool(Glyph.Trash, "Clear queue", p.sub, 19.dp) { confirmClear = true }
            }
        }
        state.current?.let { track ->
            if (!compact) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).pressScale(onClickLabel = "Go to current track") {
                        scope.launch {
                            if (motion) rows.animateScrollToItem(now) else rows.scrollToItem(now)
                        }
                    }) {
                        if (!currentVisible) Row(verticalAlignment = Alignment.CenterVertically) {
                            Cover(track, Modifier.size(40.dp), EdgeSmall)
                            TrackTitle(track, true, Modifier.weight(1f).padding(horizontal = 8.dp))
                        }
                        else Row(verticalAlignment = Alignment.CenterVertically) {
                            Label(clock(state.elapsed) + "  /  " + if (state.duration > 0) clock(state.duration) else "–:––",
                                tabular = true)
                        }
                    }
                    Tool(Glyph.Previous, "Previous or restart", enabled = state.seekable || state.hasPrevious) {
                        if (state.hasPrevious && (state.elapsed <= 3000 || !state.seekable)) engine.previous()
                        else engine.seek(0)
                    }
                    Box(Modifier.size(48.dp).clip(EdgePill).background(p.ink)
                        .pressScale(onClick = engine::toggle), contentAlignment = Alignment.Center) {
                        PlaybackGlyph(state.playing, p.bg, 23.dp)
                    }
                    Tool(Glyph.Next, "Next", enabled = state.hasNext) { engine.next() }
                }
            }
            state.error?.let { Notice(it, "Retry", engine::toggle) }
        }
        Spacer(Modifier.height(6.dp))
        if (state.queue.isEmpty()) Empty(Glyph.Queue, "Nothing queued", "Play a song or add one from its menu.")
        if (state.queue.isNotEmpty()) {
            HorizontalDivider(color = p.hairline)
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(state = rows, contentPadding = PaddingValues(bottom = bottomPad)) {
            val currentSlot = preview.order.indexOf(state.index)
            itemsIndexed(preview.order, key = { _, index -> preview.keys[index] }) { slot, i ->
                val t = state.queue[i]
                val dragging = preview.source == i
                val identity = preview.keys[i]
                Row(
                    Modifier.fillMaxWidth()
                        .then(if (motion && !dragging) Modifier.animateItem(
                            fadeInSpec = tween(160), placementSpec = spring(.92f, 465f), fadeOutSpec = tween(135),
                        ) else Modifier)
                        .zIndex(if (dragging) 2f else 0f)
                        .graphicsLayer {
                            if (dragging) {
                                val row = rows.layoutInfo.visibleItemsInfo.firstOrNull { it.key == identity }
                                translationY = preview.top - (row?.offset ?: 0)
                                shape = Edge
                                shadowElevation = 8.dp.toPx()
                                if (motion) { scaleX = 1.015f; scaleY = 1.015f }
                            }
                        }
                        .background(if (dragging) p.raised else Color.Transparent, Edge)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.queue.size > 1) {
                        val moves = buildList {
                            if (i > 0) add(CustomAccessibilityAction("Move up") { engine.move(i, i - 1); true })
                            if (i < state.queue.lastIndex) add(CustomAccessibilityAction("Move down") { engine.move(i, i + 1); true })
                        }
                        Box(
                            Modifier.size(42.dp, 56.dp)
                                .semantics {
                                    contentDescription = "Drag to reorder " + t.title
                                    customActions = moves
                                }
                                .pointerInput(preview, i) {
                                    detectVerticalDragGestures(
                                        onDragStart = { preview.begin(i, rows.layoutInfo) },
                                        onDragEnd = { preview.finish(engine) },
                                        onDragCancel = { preview.finish() },
                                    ) { change, amount ->
                                        change.consume()
                                        preview.shift(amount)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Symbol(Glyph.Drag, tint = if (dragging) p.limeInk else p.sub.copy(alpha = .68f), size = 18.dp)
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        val status = when {
                            i == state.index -> if (state.playing) "Playing" else "Paused"
                            slot == currentSlot + 1 && !state.shuffle -> "Up next"
                            else -> null
                        }
                        TrackRow(t, i == state.index, { engine.jump(i) },
                            remove = { engine.remove(i) }, status = status)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable internal fun Settings(
    listener: ListenerProfile,
    countAvailable: Boolean,
    onCountChange: (Boolean, Boolean) -> Unit,
    darkTheme: Boolean,
    motion: Boolean,
    current: Track?,
    signal: AudioSignal,
    authState: AuthState = AuthState.SignedOut,
    spotifyAuthState: SpotifyAuthState = SpotifyAuthState.Disconnected,
    preferences: () -> Unit,
    openAccount: () -> Unit = {},
    openImport: () -> Unit = {},
    openStats: () -> Unit = {},
    openEq: () -> Unit = {},
    openListenBrainz: () -> Unit = {},
    listenBrainzUser: String? = null,
    openLastFm: () -> Unit = {},
    lastFmConnected: Boolean = false,
    cacheSizeLabel: String = "",
    clearMediaCache: () -> Unit = {},
    downloadsLabel: String = "",
    clearDownloads: () -> Unit = {},
    installedVersion: String,
    updateLabel: String = "Check for updates",
    onCheckUpdates: () -> Unit = {},
    contactUs: () -> Unit = {},
    back: () -> Unit,
) {
    val p = O
    val a = LocalActions.current
    val s = a.saved
    val bottomPad = LocalBottomPadding.current
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(category != null) { category = null }
    var pickTheme by remember { mutableStateOf(false) }
    var pickAccent by remember { mutableStateOf(false) }
    var pickNavTabs by remember { mutableStateOf(false) }
    var pickMotion by remember { mutableStateOf(false) }
    var pickSpeed by remember { mutableStateOf(false) }
    var pickPitch by remember { mutableStateOf(false) }
    var pickQuality by remember { mutableStateOf(false) }
    var pickMobileQuality by remember { mutableStateOf(false) }
    var pickLyricsSize by remember { mutableStateOf(false) }
    var pickLyricsTranslation by remember { mutableStateOf(false) }
    var pickSleep by remember { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearDownloads by remember { mutableStateOf(false) }

    if (confirmClearDownloads) {
        AlertDialog(
            { confirmClearDownloads = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Clear downloads?", 22) },
            text = { Text("This deletes offline downloaded songs from this device. SAF-imported local files stay untouched.") },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    clearDownloads()
                    confirmClearDownloads = false
                }) { Text("Clear", color = p.limeInk, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirmClearDownloads = false }) { Text("Cancel", color = p.sub) } },
        )
    }
    if (pickTheme) {
        OptionSheet(
            title = "Theme",
            items = ThemeMode.entries.map { it to it.label },
            selected = s.themeMode,
            onSelect = { mode -> a.change { it.copy(themeMode = mode) } },
            onDismiss = { pickTheme = false },
        )
    }
    if (pickAccent) {
        AccentColorSheet(
            preset = s.accent,
            customHex = s.customAccentHex,
            onSelectPreset = { p -> a.change { it.copy(accent = p, customAccentHex = null) } },
            onSelectCustom = { hex -> a.change { it.copy(customAccentHex = hex) } },
            onDismiss = { pickAccent = false },
        )
    }
    if (pickNavTabs) {
        NavTabsSheet(
            hiddenTabs = s.hiddenNavTabs,
            onToggle = { id -> a.change { it.toggleNavTab(id) } },
            onDismiss = { pickNavTabs = false },
        )
    }
    if (pickMotion) {
        OptionSheet(
            title = "Animations",
            items = MotionMode.entries.map { it to it.label },
            selected = s.motionMode,
            onSelect = { mode -> a.change { it.copy(motionMode = mode) } },
            onDismiss = { pickMotion = false },
        )
    }
    if (pickSpeed) {
        OptionSheet(
            title = "Playback speed",
            items = PlaybackSpeeds.map { it to "${it}×" },
            selected = s.playbackSpeed,
            onSelect = { rate -> a.change { it.copy(playbackSpeed = rate) } },
            onDismiss = { pickSpeed = false },
        )
    }
    if (pickPitch) {
        OptionSheet(
            title = "Pitch",
            items = PlaybackPitches.map { it to "${it}×" },
            selected = s.playbackPitch,
            onSelect = { pitch -> a.change { it.copy(playbackPitch = pitch) } },
            onDismiss = { pickPitch = false },
        )
    }
    if (pickQuality) {
        OptionSheet(
            title = "Wi-Fi streaming quality",
            items = AudioQuality.entries.map { it to it.label },
            selected = s.audioQuality,
            onSelect = { q -> a.change { it.copy(audioQuality = q) } },
            onDismiss = { pickQuality = false },
        )
    }
    if (pickMobileQuality) {
        OptionSheet(
            title = "Mobile data quality",
            items = listOf(null to "Same as Wi-Fi") + AudioQuality.entries.map { it to it.label },
            selected = s.mobileAudioQuality,
            onSelect = { q -> a.change { it.copy(mobileAudioQuality = q) } },
            onDismiss = { pickMobileQuality = false },
        )
    }
    if (showSignal) {
        SignalSheet(current, signal) { showSignal = false }
    }
    if (pickLyricsSize) {
        OptionSheet(
            title = "Lyrics text size",
            items = LyricsSize.entries.map { it to it.label },
            selected = s.lyricsSize,
            onSelect = { sz -> a.change { it.copy(lyricsSize = sz) } },
            onDismiss = { pickLyricsSize = false },
        )
    }
    if (pickLyricsTranslation) {
        LyricsLanguageSheet(
            current = s.lyricsTranslationLanguage,
            defaultLanguage = a.defaultLyricsLanguage,
            options = a.translationOptions,
            onSelect = a.chooseTranslation,
            onDismiss = { pickLyricsTranslation = false },
        )
    }
    if (pickSleep) {
        OptionSheet(
            title = "Sleep timer",
            items = SleepTimer.entries.map { it to it.label },
            selected = a.sleepTimer,
            onSelect = { a.setSleepTimer(it) },
            onDismiss = { pickSleep = false },
        )
    }
    if (confirmClearDownloads) {
        AlertDialog(
            { confirmClearDownloads = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Clear downloads?", 22) },
            text = { Text("This deletes offline downloaded songs from this device. SAF-imported local files stay untouched.") },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    clearDownloads()
                    confirmClearDownloads = false
                }) { Text("Clear", color = p.limeInk, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirmClearDownloads = false }) { Text("Cancel", color = p.sub) } },
        )
    }
    if (confirmClear) {
        AlertDialog(
            { confirmClear = false },
            containerColor = p.sheetBg,
            titleContentColor = p.ink,
            textContentColor = p.sub,
            title = { Heading("Clear history?", 22) },
            text = { Text("This removes your ${plural(s.recent.size, "recent track")}. Favourites and playlists stay safe.") },
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                TextButton({
                    a.change { it.copy(recent = emptyList()) }
                    confirmClear = false
                }) { Text("Clear", color = p.limeInk, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel", color = p.sub) } },
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(key(category) { rememberScrollState() })
            .padding(start = Gut, end = Gut, top = 12.dp, bottom = bottomPad),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Glyph.Back, "Back") { if (category == null) back() else category = null }
            Heading(category ?: "Settings", 29)
        }
        Spacer(Modifier.height(20.dp))
        when (category) {
            "Appearance" -> Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    SettingsValueRow(
                        icon = if (darkTheme) Glyph.Moon else Glyph.Sun,
                        title = "Theme",
                        subtitle = "Dark, pitch-black AMOLED, Light or System.",
                        value = s.themeMode.label,
                        pos = SegmentPos.First,
                        onClick = { pickTheme = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Spark,
                        title = "Accent colour",
                        subtitle = "Pick a preset swatch or enter any hex colour.",
                        value = s.customAccentHex?.let { "#${it.removePrefix("#").uppercase()}" } ?: s.accent.label,
                        pos = SegmentPos.Middle,
                        onClick = { pickAccent = true },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Spark,
                        title = "Album colours",
                        subtitle = "Tint player controls & lyrics from cover art.",
                        checked = s.dynamicColors,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(dynamicColors = v) } },
                    )
                    SettingsValueRow(
                        icon = Glyph.Home,
                        title = "Navigation tabs",
                        subtitle = "Choose which tabs appear in the bar.",
                        value = "${4 - s.hiddenNavTabs.size} shown",
                        pos = SegmentPos.Middle,
                        onClick = { pickNavTabs = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Speed,
                        title = "Animations",
                        subtitle = if (motion) "Follow system motion settings." else "Reduced motion active.",
                        value = s.motionMode.label,
                        pos = SegmentPos.Middle,
                        onClick = { pickMotion = true },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Tune,
                        title = "Haptic feedback",
                        subtitle = "Subtle taps on tabs, seek and lyrics.",
                        checked = s.hapticsEnabled,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(hapticsEnabled = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Bars,
                        title = "Scroll long titles",
                        subtitle = "Reveal the current song’s full title.",
                        checked = s.marqueeEnabled,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(marqueeEnabled = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.CardView,
                        title = "Glass panels",
                        subtitle = "Translucent sheen on bars & cards.",
                        checked = s.glassBlur,
                        pos = if (supportsBlur) SegmentPos.Middle else SegmentPos.Last,
                        onChange = { v -> a.change { it.copy(glassBlur = v) } },
                    )
                    if (supportsBlur) SettingsSwitchRow(
                        icon = Glyph.Spark,
                        title = "Cover glow",
                        subtitle = when {
                            s.themeMode == ThemeMode.Amoled -> "Paused in AMOLED mode."
                            !motion -> "Paused while motion is reduced."
                            else -> "Cast a soft reflection below the cover."
                        },
                        checked = s.ambientGlow,
                        pos = SegmentPos.Last,
                        onChange = { v -> a.change { it.copy(ambientGlow = v) } },
                    )
                    Heading("Lyrics", 19, Modifier.padding(top = 18.dp, bottom = 8.dp))
                    SettingsSwitchRow(
                        icon = Glyph.Lyrics,
                        title = "Inline lyrics preview",
                        subtitle = "Show the current line above the title.",
                        checked = s.inlineLyrics,
                        pos = SegmentPos.First,
                        onChange = { v -> a.change { it.copy(inlineLyrics = v) } },
                    )
                    SettingsValueRow(
                        icon = Glyph.Lyrics,
                        title = "Translate lyrics",
                        subtitle = "Translate visible lyrics with " + a.translationOptions.provider.name + ". Choose the provider and languages.",
                        value = lyricsTranslationLanguageLabel(s.lyricsTranslationLanguage),
                        pos = SegmentPos.Middle,
                        onClick = { pickLyricsTranslation = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Lyrics,
                        title = "Lyrics text size",
                        subtitle = "Set the size in the lyrics reader.",
                        value = s.lyricsSize.label,
                        pos = SegmentPos.Last,
                        onClick = { pickLyricsSize = true },
                    )
                }

            "Playback & audio" -> Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    SettingsValueRow(
                        icon = Glyph.Bars,
                        title = "Wi-Fi streaming quality",
                        subtitle = when (s.audioQuality) {
                            AudioQuality.PreferLossless -> "Prefer FLAC when offered. Otherwise use high quality."
                            AudioQuality.PreferAac -> "Prefer AAC when offered. Otherwise use high quality."
                            else -> "Applies on unmetered networks. Local files use their original format."
                        },
                        value = s.audioQuality.label,
                        pos = SegmentPos.First,
                        onClick = { pickQuality = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Bars,
                        title = "Mobile data quality",
                        subtitle = "Overrides quality on metered connections.",
                        value = s.mobileAudioQuality?.label ?: "Same as Wi-Fi",
                        pos = SegmentPos.Middle,
                        onClick = { pickMobileQuality = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Speed,
                        title = "Playback speed",
                        subtitle = "Adjust tempo without changing pitch.",
                        value = "${s.playbackSpeed}×",
                        pos = SegmentPos.Middle,
                        onClick = { pickSpeed = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Spark,
                        title = "Pitch",
                        subtitle = "Shift tone independently from speed.",
                        value = "${s.playbackPitch}×",
                        pos = SegmentPos.Middle,
                        onClick = { pickPitch = true },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Volume,
                        title = "Skip non-music sections",
                        subtitle = "Send YouTube video IDs to SponsorBlock to skip intros, outros and non-music. Off during Pause History and offline queues.",
                        checked = s.sponsorBlockEnabled,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(sponsorBlockEnabled = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Volume,
                        title = "Skip silence",
                        subtitle = "Trim quiet gaps during playback.",
                        checked = s.skipSilence,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(skipSilence = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Volume,
                        title = "Loudness normalization",
                        subtitle = "Use source loudness or ReplayGain. For untagged mono and stereo, soften loud audio on this device.",
                        checked = s.loudnessNormalization,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(loudnessNormalization = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Spark,
                        title = "Autoplay similar songs",
                        subtitle = "Queue related tracks when playback nears the end.",
                        checked = s.autoplayEnabled,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(autoplayEnabled = v) } },
                    )
                    SettingsValueRow(
                        icon = Glyph.Timer,
                        title = "Sleep timer",
                        subtitle = "Automatically pause when timer ends.",
                        value = a.sleepTimer.label,
                        pos = SegmentPos.Middle,
                        onClick = { pickSleep = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Tune,
                        title = "Equalizer",
                        subtitle = "10-band EQ, AutoEq, balance and crossfade.",
                        value = "Sound",
                        pos = SegmentPos.Middle,
                        onClick = openEq,
                    )
                    SettingsValueRow(
                        icon = Glyph.Volume,
                        title = "Devices",
                        subtitle = "Audio output, queue transfer and Wi-Fi remote.",
                        pos = SegmentPos.Middle,
                        onClick = a.openDevices,
                    )
                    SettingsValueRow(
                        icon = Glyph.Bars,
                        title = "System equalizer",
                        subtitle = "Open Android audio effects panel.",
                        pos = SegmentPos.Middle,
                        onClick = a.openSystemEq,
                    )
                    SettingsValueRow(
                        icon = Glyph.CardView,
                        title = "Signal path",
                        subtitle = signal.badge() ?: "Codec, bitrate and sample rate.",
                        pos = SegmentPos.Last,
                        onClick = { showSignal = true },
                    )
                }

            "Library & privacy" -> Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                    SettingsValueRow(
                        icon = Glyph.History,
                        title = "Listening stats & recap",
                        subtitle = "Top tracks, artists, minutes & Forgotten favourites.",
                        pos = SegmentPos.First,
                        onClick = openStats,
                    )
                    if (countAvailable) {
                        SettingsSwitchRow(
                            icon = Glyph.History,
                            title = "Include me in listener counts",
                            subtitle = "Send an ID, app version and last visit to Firebase even with Pause history on. Check profile sharing below.",
                            checked = listener.countEnabled,
                            pos = SegmentPos.Middle,
                            onChange = { onCountChange(it, listener.shareProfile) },
                        )
                        SettingsSwitchRow(
                            icon = Glyph.History,
                            title = "Share profile with listener count",
                            subtitle = "Include your name and nickname in Firebase when listener counts are enabled.",
                            checked = listener.shareProfile,
                            pos = SegmentPos.Middle,
                            onChange = { onCountChange(listener.countEnabled, it) },
                        )
                    }
                    SettingsValueRow(
                        icon = Glyph.Spark,
                        title = "ListenBrainz",
                        subtitle = if (listenBrainzUser != null) "Connected as $listenBrainzUser" else "Optional encrypted scrobbling.",
                        value = if (listenBrainzUser != null) (if (s.listenBrainzEnabled) "On" else "Paused") else "Off",
                        pos = SegmentPos.Middle,
                        onClick = openListenBrainz,
                    )
                    SettingsValueRow(
                        icon = Glyph.Spark,
                        title = "Last.fm",
                        subtitle = if (lastFmConnected) "Using your saved Last.fm API credentials." else "Optional scrobbling with your own API keys.",
                        value = if (lastFmConnected) (if (s.lastFmEnabled) "On" else "Paused") else "Off",
                        pos = SegmentPos.Middle,
                        onClick = openLastFm,
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Download,
                        title = "Cache streamed audio",
                        subtitle = "Use up to 256 MB. Enable only for streams you have permission to store.",
                        checked = s.mediaCacheEnabled && s.cachePermissionConfirmed,
                        pos = SegmentPos.Middle,
                        onChange = { value -> a.change { it.copy(mediaCacheEnabled = value, cachePermissionConfirmed = value) } },
                    )
                    SettingsValueRow(
                        icon = Glyph.Trash,
                        title = "Clear audio cache",
                        subtitle = if (cacheSizeLabel.isNotBlank()) "Currently using $cacheSizeLabel." else "Free cached stream segments.",
                        pos = SegmentPos.Middle,
                        onClick = clearMediaCache,
                    )
                    SettingsValueRow(
                        icon = Glyph.Download,
                        title = "Offline downloads",
                        subtitle = downloadsLabel.ifBlank { "Manage songs saved for offline playback." },
                        pos = SegmentPos.Middle,
                        onClick = { confirmClearDownloads = true },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Download,
                        title = "Offline mode",
                        subtitle = "Play and search saved music only without network requests.",
                        checked = s.offlineMode,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(offlineMode = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Download,
                        title = "For the road",
                        subtitle = "Suggest a mix in Library from favourites, playlists and recent artists. You choose what to download.",
                        checked = s.predictiveOfflineMixes,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(predictiveOfflineMixes = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Download,
                        title = "Wi-Fi only downloads",
                        subtitle = "Block new downloads on metered connections.",
                        checked = s.wifiOnlyDownloads,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(wifiOnlyDownloads = v) } },
                    )
                    SettingsValueRow(
                        icon = Glyph.Folder,
                        title = "Download storage budget",
                        subtitle = "Tap to cycle limit. Smart cleanup protects favourites and playlists.",
                        value = if (s.downloadStorageLimitMb <= 0) "Unlimited" else "${s.downloadStorageLimitMb} MB",
                        pos = SegmentPos.Middle,
                        onClick = {
                            val opts = OfflineStoragePlanner.budgetOptionsMb
                            val next = opts[(opts.indexOf(s.downloadStorageLimitMb) + 1) % opts.size]
                            a.change { it.copy(downloadStorageLimitMb = next) }
                        },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Trash,
                        title = "Smart storage cleanup",
                        subtitle = "Evict oldest un-saved downloads when over budget; never touches saved playlists.",
                        checked = s.smartOfflineCleanup,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(smartOfflineCleanup = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.History,
                        title = "Pause history",
                        subtitle = "Pause play and search history, scrobbling and artist lookups. Listener count settings are separate.",
                        checked = s.pauseHistory,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(pauseHistory = v) } },
                    )
                    SettingsSwitchRow(
                        icon = Glyph.Spark,
                        title = "Strict discovery mode",
                        subtitle = "Hide previously heard tracks and alternate uploads from Discover Weekly, Artist Picks and Fresh Releases.",
                        checked = s.strictDiscoveryMode,
                        pos = SegmentPos.Middle,
                        onChange = { v -> a.change { it.copy(strictDiscoveryMode = v) } },
                    )
                    val hiddenTracks = s.hiddenTrackKeys.size
                    val hiddenArtists = s.hiddenArtists.size
                    val hasHidden = hiddenTracks > 0 || hiddenArtists > 0
                    if (hasHidden) {
                        val parts = buildList {
                            if (hiddenTracks > 0) add(plural(hiddenTracks, "song"))
                            if (hiddenArtists > 0) add(plural(hiddenArtists, "artist"))
                        }.joinToString(" · ")
                        SettingsValueRow(
                            icon = Glyph.History,
                            title = "Reset hidden items",
                            subtitle = "$parts hidden from recommendations.",
                            pos = SegmentPos.Middle,
                            onClick = { a.change { it.resetHidden() } },
                        )
                    }
                    SettingsValueRow(
                        icon = Glyph.Remove,
                        title = "Clear recent tracks",
                        subtitle = if (s.recent.isEmpty()) "No tracks saved on this device."
                        else "${plural(s.recent.size, "track")} of 20 kept locally.",
                        pos = SegmentPos.Middle,
                        enabled = s.recent.isNotEmpty(),
                        onClick = { confirmClear = true },
                    )
                    SettingsValueRow(
                        icon = Glyph.Lyrics,
                        title = "Clear lyrics cache",
                        subtitle = "Free offline lyrics and translations stored on device.",
                        pos = SegmentPos.Middle,
                        onClick = a.clearLyricsCache,
                    )
                    SettingsValueRow(
                        icon = Glyph.Folder,
                        title = "Export backup",
                        subtitle = "Save playlists, favourites and settings as JSON.",
                        pos = SegmentPos.Middle,
                        onClick = a.exportBackup,
                    )
                    SettingsValueRow(
                        icon = Glyph.Add,
                        title = "Restore backup",
                        subtitle = "Load a previously exported Orphic JSON file.",
                        pos = SegmentPos.Middle,
                        onClick = a.importBackup,
                    )
                    SettingsValueRow(
                        icon = Glyph.Add,
                        title = "Import listening history",
                        subtitle = "Spotify Extended, YouTube Takeout, Last.fm or ListenBrainz.",
                        pos = SegmentPos.Middle,
                        onClick = a.importHistory,
                    )
                    SettingsValueRow(
                        icon = Glyph.CardView,
                        title = "Export discovery metrics",
                        subtitle = "Local evaluation summary JSON (respects Pause history).",
                        pos = SegmentPos.Middle,
                        onClick = a.exportDiscoveryMetrics,
                    )
                    SettingsValueRow(
                        icon = Glyph.CardView,
                        title = "Export diagnostic log",
                        subtitle = "Redacted playback events (no URLs or tokens).",
                        pos = SegmentPos.Last,
                        onClick = a.exportDiagnostics,
                    )
                }

            else -> Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                Caption("Personalise")
                Spacer(Modifier.height(7.dp))
                val accountValue = when (authState) {
                    is AuthState.SignedIn -> authState.profile.name
                    AuthState.Verifying -> "Checking…"
                    is AuthState.Failed -> "Retry"
                    AuthState.SignedOut -> "Not connected"
                }
                val spotifyValue = when (spotifyAuthState) {
                    is SpotifyAuthState.Connected -> spotifyAuthState.profile.displayName
                    SpotifyAuthState.SendingCode -> "Sending…"
                    is SpotifyAuthState.AwaitingCode -> "Enter code"
                    SpotifyAuthState.VerifyingCode -> "Checking…"
                    is SpotifyAuthState.Failed -> "Retry"
                    SpotifyAuthState.Disconnected -> "Import"
                }
                SettingsValueRow(
                    Glyph.Spark,
                    "YouTube Music",
                    "Optional encrypted sign-in for playlists",
                    value = accountValue,
                    pos = SegmentPos.First,
                    onClick = openAccount,
                )
                SettingsValueRow(
                    Glyph.Queue,
                    "Import playlists",
                    "YouTube Music, Spotify sign-in & links",
                    value = spotifyValue,
                    pos = SegmentPos.Middle,
                    onClick = openImport,
                )
                SettingsValueRow(Glyph.Heart, "Music preferences", "Home picks and listening history",
                    value = s.discoveryStyle, pos = SegmentPos.Middle, onClick = preferences)
                SettingsValueRow(Glyph.Sun, "Appearance", "Theme, motion and lyrics", pos = SegmentPos.Last) { category = "Appearance" }
                Spacer(Modifier.height(18.dp))
                Caption("Listening")
                Spacer(Modifier.height(7.dp))
                SettingsValueRow(Glyph.Volume, "Playback & audio", "Quality, equalizer and sleep timer", pos = SegmentPos.First) { category = "Playback & audio" }
                SettingsValueRow(Glyph.Library, "Library & privacy", "History, backups and diagnostics", pos = SegmentPos.Last) { category = "Library & privacy" }
                Spacer(Modifier.height(18.dp))
                Caption("Support")
                Spacer(Modifier.height(7.dp))
                SettingsValueRow(
                    icon = Glyph.Mail,
                    title = "Contact us",
                    subtitle = RecommendationEngine.SUPPORT_EMAIL,
                    value = "Email",
                    pos = SegmentPos.Single,
                    onClick = contactUs,
                )
            }
        }
        if (category == null) Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .surfacePanel(SegmentPos.Single)
                .padding(18.dp),
        ) {
            Brand()
            Text("Listening as ${listener.name}", Modifier.padding(top = 10.dp, bottom = 4.dp),
                color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Label("Version $installedVersion  ·  Free & open source  ·  Pixelify Sans & Outfit")
            Spacer(Modifier.height(8.dp))
            Text(
                "Your profile stays on this device. Online recommendations use artist names and track IDs.",
                color = p.sub.copy(alpha = 0.88f),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .clip(EdgePill)
                    .background(p.panelFill)
                    .clickable(onClick = onCheckUpdates)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
            ) {
                Text(updateLabel, color = p.limeInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(14.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccentColorSheet(
    preset: AccentPreset,
    customHex: String?,
    onSelectPreset: (AccentPreset) -> Unit,
    onSelectCustom: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    var hexInput by remember(customHex) { mutableStateOf(customHex?.removePrefix("#")?.uppercase().orEmpty()) }
    val parsed = parseAccentHex(hexInput)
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
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Gut).padding(bottom = 26.dp),
        ) {
            Heading("Accent colour", 22, Modifier.padding(vertical = 10.dp))
            val palette = remember {
                listOf(AccentPreset.Lime, AccentPreset.Green, AccentPreset.Mint, AccentPreset.Cyan,
                    AccentPreset.Blue, AccentPreset.Violet, AccentPreset.Rose, AccentPreset.Red,
                    AccentPreset.Coral, AccentPreset.Orange, AccentPreset.Amber, AccentPreset.Yellow)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth < 320.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f) 3 else 4
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    palette.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { item ->
                                val selected = customHex == null && item == preset
                                val tint = Color(item.argb)
                                val shape = RoundedCornerShape(15.dp)
                                Column(
                                    Modifier.weight(1f).clip(shape)
                                        .background(if (selected) tint.copy(alpha = 0.14f) else p.panel)
                                        .border(if (selected) 2.dp else 1.dp, if (selected) p.limeInk else p.hairline, shape)
                                        .selectable(selected, role = Role.RadioButton) { onSelectPreset(item); onDismiss() }
                                        .padding(vertical = 9.dp, horizontal = 2.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(Modifier.size(34.dp).background(tint, EdgePill)
                                        .border(1.dp, p.ink.copy(alpha = 0.14f), EdgePill),
                                        contentAlignment = Alignment.Center) {
                                        if (selected) Symbol(Glyph.Check, tint = pickOnAccent(tint), size = 19.dp)
                                    }
                                    Text(item.label, Modifier.padding(top = 5.dp), color = p.ink, fontSize = 11.sp,
                                        lineHeight = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Caption("Custom hex", p.sub)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(parsed?.let { Color(it) } ?: p.raised)
                        .border(1.dp, p.hairlineStrong, RoundedCornerShape(12.dp)),
                )
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { raw -> hexInput = raw.trim().removePrefix("#").uppercase().take(6) },
                    singleLine = true,
                    label = { Text("Hex colour") },
                    isError = hexInput.length == 6 && parsed == null,
                    placeholder = { Text("FF6B9D", color = p.sub) },
                    prefix = { Text("#", color = p.sub) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                )
                Button(
                    onClick = { parsed?.let { onSelectCustom(hexInput.removePrefix("#").uppercase()); onDismiss() } },
                    enabled = parsed != null,
                    colors = ButtonDefaults.buttonColors(containerColor = p.lime, contentColor = p.onLime),
                    shape = EdgePill,
                ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NavTabsSheet(
    hiddenTabs: Set<String>,
    onToggle: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = O
    val optionalTabs = listOf("ForYou" to "For you", "Search" to "Search", "Library" to "Library")
    val visibleCount = 1 + optionalTabs.count { it.first !in hiddenTabs }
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
        Column(Modifier.fillMaxWidth().padding(horizontal = Gut).padding(bottom = 26.dp)) {
            Heading("Navigation tabs", 22, Modifier.padding(vertical = 10.dp))
            Label("Home stays pinned. Keep at least two tabs visible.", p.sub)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                optionalTabs.forEachIndexed { idx, (id, label) ->
                    val shown = id !in hiddenTabs
                    val locked = shown && visibleCount <= 2
                    SettingsSwitchRow(
                        icon = when (id) {
                            "ForYou" -> Glyph.Spark
                            "Search" -> Glyph.Search
                            else -> Glyph.Library
                        },
                        title = label,
                        subtitle = if (locked) "At least two tabs must stay visible." else if (shown) "Shown in navigation." else "Hidden from navigation.",
                        checked = shown,
                        pos = segmentPos(idx, optionalTabs.size),
                        onChange = { if (!locked) onToggle(id) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun DownloadListTool(name: String, download: () -> Unit) {
    val a = LocalActions.current
    val active = a.playlistDownloads[name]
    if (active == null) Tool(Glyph.Download, "Download $name", O.limeInk, 20.dp, action = download)
    else Tool(Glyph.Remove, "Stop downloading $name", O.sub, 20.dp) { a.cancelPlaylistDownload(name) }
}
