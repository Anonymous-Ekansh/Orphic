package org.aura.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.aura.core.*

@Composable internal fun Choices(labels: List<String>, current: String, select: (String) -> Unit) {
    val p = O
    val compact = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density < 360
    val list = rememberLazyListState()
    LaunchedEffect(current) {
        val index = labels.indexOf(current)
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }
        ) {
            list.scrollToItem(index)
        }
    }
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        items(labels) { label ->
            val selected = label == current
            val bg by animateColorAsState(
                if (selected) p.ink else p.panelFill,
                tween(if (LocalMotion.current) 180 else 0),
                label = "chipBg",
            )
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .selectable(selected, role = Role.Tab) { select(label) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier
                        .background(bg, EdgePill)
                        .padding(horizontal = if (compact) 11.dp else 15.dp, vertical = 8.dp),
                    color = if (selected) p.bg else p.sub,
                    fontSize = if (compact) 12.sp else 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable internal fun PlayButton(play: () -> Unit) {
    val p = O
    Row(Modifier.clip(EdgePill).background(p.lime).pressScale(onClick = play)
        .padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(Glyph.Play, tint = p.onLime, size = 17.dp)
        Spacer(Modifier.width(7.dp))
        Text("Play", color = p.onLime, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable internal fun CollectionHero(title: String, image: String?, info: String, artist: Boolean, playlist: Playlist? = null) {
    val shape = if (artist) RoundedCornerShape(50) else EdgeCover
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val cover = Modifier.size(if (artist) 156.dp else 196.dp).shadow(12.dp, shape)
        if (playlist != null) PlaylistArt(playlist, cover) else Sleeve(image, title, cover, shape)
        Text(title, Modifier.padding(top = 20.dp).semantics { heading() }, color = O.ink,
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold, fontSize = 25.sp,
            lineHeight = 29.sp, letterSpacing = (-.6).sp)
        Text(info, Modifier.padding(top = 5.dp), color = O.sub, textAlign = TextAlign.Center, fontSize = 14.sp)
    }
}

@Composable private fun Spotlight(tracks: List<Track>, settings: () -> Unit, play: (Track) -> Unit, replay: () -> Unit) {
    val p = O
    val motion = LocalMotion.current
    val actions = LocalActions.current
    Column {
        Row(Modifier.fillMaxWidth().padding(start = Gut, end = 12.dp, top = 10.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(if (motion) Modifier.heightIn(min = 48.dp).pressScale(onClickLabel = "Replay opening", onClick = replay)
                else Modifier, contentAlignment = Alignment.Center) { Brand() }
            Spacer(Modifier.weight(1f))
            Tool(Glyph.Gear, "Settings", action = settings)
        }
        if (tracks.isEmpty()) return@Column
        val pager = rememberPagerState { tracks.size }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val side = minOf(maxWidth * .68f, 294.dp)
            HorizontalPager(pager, pageSpacing = 16.dp,
                contentPadding = PaddingValues(start = Gut, end = maxWidth - side - Gut),
                verticalAlignment = Alignment.Top) { i ->
                val track = tracks[i]
                Column(Modifier.fillMaxWidth().graphicsLayer {
                    if (motion) {
                        val d = kotlin.math.abs(pager.currentPage - i + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
                        scaleX = 1f - d * .045f
                        scaleY = scaleX
                        transformOrigin = TransformOrigin(0f, .5f)
                        alpha = 1f - d * .25f
                    }
                }.pressScale(onClickLabel = "Play " + track.title) { play(track) }) {
                    Box {
                        Cover(track, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(22.dp))
                        Box(Modifier.align(Alignment.BottomEnd).padding(14.dp).size(48.dp)
                            .shadow(8.dp, EdgePill).background(p.lime, EdgePill), contentAlignment = Alignment.Center) {
                            Symbol(Glyph.Play, tint = p.onLime, size = 23.dp)
                        }
                    }
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(track.title, color = p.ink, fontSize = 20.sp,
                                lineHeight = 24.sp, letterSpacing = (-.45).sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Label(listOfNotNull(track.artist.name, track.provider, track.credit?.license).joinToString(" · "),
                                modifier = Modifier.padding(top = 3.dp))
                        }
                        Tool(Glyph.More, "Track options") { actions.options(track, null) }
                    }
                }
            }
        }
    }
}

@Composable internal fun Shelf(tracks: List<Track>, current: Track?, play: (Track) -> Unit) {
    val p = O
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tracks, key = { it.provider + it.id }) { t ->
            val active = t.sameAs(current)
            Column(
                Modifier
                    .width(140.dp)
                    .pressScale(target = 0.96f) { play(t) },
            ) {
                Box {
                    Cover(t, Modifier.size(140.dp), shape = EdgeCover)
                    if (active) Box(
                        Modifier.size(140.dp).background(Color(0xff050508).copy(alpha = 0.56f), EdgeCover),
                        contentAlignment = Alignment.Center,
                    ) {
                        Symbol(Glyph.Bars, "Current track", LimeFill, 26.dp)
                    }
                }
                TrackTitle(t, active, Modifier.padding(top = 8.dp))
                Text(
                    t.provider,
                    color = p.sub.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
    }
}

@Composable private fun CollectionRow(item: MusicCollection, pos: SegmentPos, open: () -> Unit) {
    val p = O
    val countText = if (item.trackCount > 0) " · ${plural(item.trackCount, "song")}" else ""
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(target = 0.98f, onClick = open)
            .clip(segmentShape(pos))
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sleeve(item.artwork, item.title, Modifier.size(54.dp), shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (item.subtitle.isNotBlank() && item.subtitle != item.provider) Label(item.subtitle, p.sub, Modifier.padding(top = 1.dp))
            Label("${item.provider} · ${item.kind.label}$countText", p.sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp), tabular = true)
        }
        Symbol(Glyph.Right, tint = p.sub, size = 18.dp)
    }
}

@Composable internal fun Discover(
    home: Boolean, feed: Feed, sources: List<String>, selectSource: (String?) -> Unit,
    selectFilter: (SearchFilter) -> Unit, search: (String) -> Unit, more: () -> Unit,
    openCollection: (MusicCollection) -> Unit, closeCollection: () -> Unit,
    current: Track?, settings: () -> Unit, refresh: () -> Unit,
    picks: Feed, retryPicks: () -> Unit, reselect: Int, replay: () -> Unit,
) {
    val p = O
    val focus = LocalFocusManager.current
    var sourcePicker by remember { mutableStateOf(false) }
    if (sourcePicker) {
        OptionSheet("Search in", listOf(null to "All sources") + sources.map { it to it }, feed.source,
            onSelect = selectSource, onDismiss = { sourcePicker = false })
    }
    val a = LocalActions.current
    val resultsScroll = key(feed.query, feed.source, feed.filter) { rememberLazyListState() }
    val scroll = if (feed.collection == null) resultsScroll else key(feed.collection?.url) { rememberLazyListState() }
    val bottomPad = LocalBottomPadding.current
    val title = feed.heading
    val landing = home && title == null
    var focusPending by remember { mutableStateOf(false) }
    var lastTap by remember { mutableIntStateOf(reselect) }
    val motion = LocalMotion.current
    LaunchedEffect(reselect) {
        if (lastTap == reselect) return@LaunchedEffect
        lastTap = reselect
        if (motion && scroll.firstVisibleItemIndex < 7) scroll.animateScrollToItem(0) else scroll.scrollToItem(0)
        focusPending = !home && title == null
    }
    fun play(track: Track) {
        focus.clearFocus()
        if (!home && feed.query.isNotBlank()) a.change { it.rememberedSearch(feed.query) }
        a.engine.play(Playlist(title ?: "Discover", feed.tracks), track)
    }
    fun open(item: MusicCollection) {
        focus.clearFocus()
        if (!home && feed.query.isNotBlank()) a.change { it.rememberedSearch(feed.query) }
        openCollection(item)
    }
    val recent = a.saved.recent
    val personal = remember(picks.tracks, a.saved) { a.saved.picksFrom(picks.tracks) }
    // Prefer covers with room for a readable title. Preserve provider order within each tier.
    val features = remember(landing, feed.tracks) {
        if (!landing) emptyList() else feed.tracks.asSequence()
            .filter { it.availability == Availability.Stream }
            .take(20)
            .sortedByDescending { track ->
                val concise = track.title.length <= 42
                val artwork = !track.artwork.isNullOrBlank()
                when {
                    concise && artwork && track.durationMs in 45_000L..600_000L -> 3
                    concise && artwork -> 2
                    artwork -> 1
                    else -> 0
                }
            }
            .take(5).toList()
    }
    // Keep the playback queue in provider order while removing duplicate Home rows.
    val remaining = remember(feed.tracks, features) {
        if (features.isEmpty()) feed.tracks else feed.tracks.filterNot { t -> features.any { it.sameAs(t) } }
    }
    val columns = (LocalWindowInfo.current.containerSize.width / LocalDensity.current.density / 162).toInt().coerceIn(2, 4)
    val margin = if (landing) 0.dp else Gut
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = if (!landing) 12.dp else 0.dp, bottom = bottomPad),
    ) {
        if (landing) item {
            Spotlight(features, settings, ::play, replay)
        } else if (title != null) item {
            val collection = feed.collection
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tool(Glyph.Back, "Back", action = closeCollection)
                Caption(listOfNotNull(collection?.provider, collection?.kind?.label).joinToString(" · "))
            }
            val count = if (feed.next.isEmpty()) plural(feed.tracks.size, "track") else "${feed.tracks.size}+ tracks"
            CollectionHero(title, collection?.artwork ?: feed.tracks.firstOrNull()?.artwork,
                listOfNotNull(collection?.subtitle?.takeIf { it.isNotBlank() && it != title },
                    count.takeIf { feed.tracks.isNotEmpty() }).joinToString(" · "),
                collection?.kind == CollectionKind.Artist)
            feed.tracks.firstOrNull { it.availability != Availability.MetadataOnly }?.let { first ->
                Box(Modifier.fillMaxWidth().padding(bottom = 14.dp), contentAlignment = Alignment.Center) {
                    PlayButton { play(first) }
                }
            }
        } else {
            item {
                Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Heading("Search", 32, Modifier.weight(1f))
                    Row(Modifier.heightIn(min = 48.dp).clip(EdgePill).pressScale {
                        focus.clearFocus()
                        sourcePicker = true
                    }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label(feed.source ?: "All sources", p.limeInk)
                        Spacer(Modifier.width(6.dp))
                        Symbol(Glyph.Down, "Select search source", p.limeInk, 15.dp)
                    }
                    Tool(Glyph.Gear, "Settings", action = settings)
                }
                val searchFocus = remember { FocusRequester() }
                if (focusPending) LaunchedEffect(Unit) {
                    searchFocus.requestFocus()
                    focusPending = false
                }
                OutlinedTextField(
                    feed.query, search, Modifier.fillMaxWidth().padding(bottom = 10.dp).focusRequester(searchFocus),
                    singleLine = true, shape = EdgeCover,
                    placeholder = { Text("Songs, artists, albums", color = p.sub, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Symbol(Glyph.Search, "Search", p.sub, 20.dp) },
                    trailingIcon = {
                        if (feed.query.isNotEmpty()) Tool(Glyph.Remove, "Clear search", p.sub, 19.dp) {
                            search("")
                            focus.clearFocus()
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (feed.query.isNotBlank()) a.change { it.rememberedSearch(feed.query) }
                        focus.clearFocus()
                    }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = p.panel,
                        unfocusedContainerColor = p.panelFill,
                        focusedBorderColor = p.limeInk.copy(alpha = 0.75f),
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = p.ink,
                        unfocusedTextColor = p.ink,
                        cursorColor = p.limeInk,
                    ),
                )
                if (feed.source != "Device") {
                    Choices(SearchFilter.entries.map { it.label }, feed.filter.label) { label ->
                        focus.clearFocus()
                        selectFilter(SearchFilter.entries.first { it.label == label })
                    }
                }
                val online = feed.source ?: "YouTube and Spotify"
                Text(
                    if (online == "Device") "Search stays on this device." else "Search terms go to $online.",
                    color = p.sub.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 5.dp, bottom = 5.dp),
                )
            }
            if (feed.query.isBlank() && feed.source != "Device") item {
                val history = a.saved.searchHistory
                if (history.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Caption("Recent searches") }
                        TextButton(
                            { a.change { it.copy(searchHistory = emptyList()) } },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                        ) { Text("Clear", color = p.sub, fontSize = 12.sp) }
                    }
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 14.dp),
                    ) {
                        items(history, key = { "h:$it" }) { query ->
                            Row(
                                Modifier
                                    .pressScale(target = 0.96f) {
                                        focus.clearFocus()
                                        a.change { it.rememberedSearch(query) }
                                        search(query)
                                    }
                                    .surfacePanel(SegmentPos.Single, shape = EdgePill)
                                    .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Symbol(Glyph.History, tint = p.sub, size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                                Text(query, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                Spacer(Modifier.width(4.dp))
                                Box(
                                    Modifier
                                        .size(22.dp)
                                        .clip(EdgePill)
                                        .clickable(role = Role.Button) { a.change { it.removeSearch(query) } },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Symbol(Glyph.Remove, "Remove $query", p.sub, 12.dp)
                                }
                            }
                        }
                    }
                }
                Section("Explore")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Hindi hits", "English hits", "Bollywood", "Punjabi", "Pop", "Lo-fi", "Arijit Singh", "Ed Sheeran")) { query ->
                        Text(query, Modifier.clip(EdgePill).background(p.panelFill).clickable {
                            focus.clearFocus()
                            a.change { it.rememberedSearch(query) }
                            search(query)
                        }.padding(horizontal = 15.dp, vertical = 10.dp), color = p.ink, fontSize = 14.sp)
                    }
                }
                if (feed.filter != SearchFilter.Songs) return@item
                Section("Browse by mood")
                val moods = listOf("Feel good", "Focus", "Chill", "Workout", "Romance", "Party")
                moods.chunked(2).forEachIndexed { row, pair ->
                    Row(Modifier.padding(bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEachIndexed { col, mood ->
                            val index = row * 2 + col
                            Box(Modifier.weight(1f).heightIn(min = 92.dp).clip(EdgeCover)
                                .pressScale {
                                    focus.clearFocus()
                                    val query = "$mood music"
                                    a.change { it.rememberedSearch(query) }
                                    search(query)
                                }) {
                                CoverPrint(index, Modifier.matchParentSize())
                                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = .68f)))))
                                Text(mood, Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 12.dp, top = 48.dp),
                                    color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 19.sp)
                            }
                        }
                    }
                }
            }
        }
        if (feed.loading && feed.tracks.isEmpty() && feed.collections.isEmpty()) item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (LocalMotion.current) CircularProgressIndicator(Modifier.size(24.dp), color = p.limeInk, strokeWidth = 2.dp)
                else Symbol(Glyph.Bars, tint = p.limeInk, size = 24.dp)
                Heading(if (landing) "Tuning in…" else "Loading…", 20, Modifier.padding(top = 10.dp))
                Label(if (feed.source == "Device") "Checking local files" else "Checking music sources",
                    p.sub, Modifier.padding(top = 4.dp))
            }
        }
        if (landing) {
            if (recent.isNotEmpty()) item {
                Box(Modifier.padding(horizontal = Gut)) { Section("Keep listening") }
                val pairs = remember(recent) { recent.chunked(2) }
                LazyRow(contentPadding = PaddingValues(horizontal = Gut), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    items(pairs) { pair ->
                        Column(Modifier.width(242.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { t ->
                                Row(Modifier.fillMaxWidth().pressScale(onClickLabel = "Play " + t.title) {
                                    a.engine.play(Playlist("Recent", recent), t)
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    Cover(t, Modifier.size(50.dp), EdgeSmall)
                                    TrackTitle(t, t.sameAs(current), Modifier.weight(1f).padding(start = 12.dp))
                                }
                            }
                        }
                    }
                }
            }
            if (a.saved.discoveryQuery() != null && picks.query == a.saved.discoveryQuery()) item {
                Column(Modifier.padding(horizontal = Gut)) {
                    Section("Picked for you")
                    Label("Based on " + a.saved.discoveryStyle, modifier = Modifier.padding(bottom = 10.dp))
                    when {
                        personal.isNotEmpty() -> Shelf(personal, current) {
                            a.engine.play(Playlist("Picked for you", personal), it)
                        }
                        picks.loading -> Label("Finding tracks…")
                        else -> Notice(picks.notice ?: "No playable picks right now.", "Retry", retryPicks)
                    }
                }
            }
            if (feed.collections.isNotEmpty()) item {
                Column(Modifier.padding(horizontal = Gut)) {
                    Section("Playlist picks")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(feed.collections, key = { it.url }) { c ->
                            Column(
                                Modifier.width(136.dp).pressScale(target = 0.96f) { open(c) },
                            ) {
                                Sleeve(c.artwork, c.title, Modifier.size(136.dp), shape = EdgeCover)
                                Text(
                                    c.title,
                                    color = p.ink,
                                    modifier = Modifier.padding(top = 8.dp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                                Label(c.provider, p.sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp))
                            }
                        }
                    }
                }
            }
        } else {
            if (title == null && (feed.tracks.isNotEmpty() || feed.collections.isNotEmpty())) item {
                Section(if (feed.query.isBlank()) "Discover" else feed.filter.label)
            }
            if (feed.collections.isNotEmpty() && (feed.query.isNotBlank() || title != null)) {
                items(feed.collections.chunked(columns)) { chunk ->
                    Row(Modifier.padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        chunk.forEach { collection ->
                            val artist = collection.kind == CollectionKind.Artist
                            Column(Modifier.weight(1f).pressScale { open(collection) }) {
                                Sleeve(collection.artwork, collection.title, Modifier.fillMaxWidth().aspectRatio(1f),
                                    if (artist) RoundedCornerShape(50) else EdgeCover)
                                Text(collection.title, Modifier.padding(top = 8.dp), color = p.ink,
                                    fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 19.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Label(listOfNotNull(collection.provider, collection.subtitle.takeIf {
                                    it.isNotBlank() && it != collection.provider
                                }).joinToString(" · "))
                            }
                        }
                        repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else {
                itemsIndexed(feed.collections, key = { _, c -> "c:" + c.provider + c.url }) { idx, c ->
                    CollectionRow(c, segmentPos(idx, feed.collections.size)) { open(c) }
                    if (idx < feed.collections.lastIndex) Spacer(Modifier.height(SegmentGap))
                }
            }
        }
        if ((landing || title != null || feed.query.isNotBlank() || feed.source != null) && !feed.loading && feed.notice == null && feed.tracks.isEmpty() && feed.collections.isEmpty()) item {
            Empty(
                if (landing) Glyph.Bars else Glyph.Search,
                if (feed.query.isBlank()) "Find your sound" else "No matches",
                if (feed.filter != SearchFilter.Songs) "Search for ${feed.filter.label.lowercase()} by name."
                else "Try a song title or artist name.",
            )
        }
        feed.notice?.let { notice ->
            item {
                if (landing) Spacer(Modifier.height(14.dp))
                Box(Modifier.padding(horizontal = if (landing) Gut else 0.dp)) {
                    Notice(notice, "Retry") {
                        if (title != null || landing) refresh() else search(feed.query)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        val picks = if (landing && remaining.size >= 6) remaining.take(9) else emptyList()
        if (picks.isNotEmpty()) item {
            Column(Modifier.padding(horizontal = Gut)) {
                Section("Quick picks")
                val pages = picks.chunked(3)
                val pager = rememberPagerState { pages.size }
                HorizontalPager(pager, pageSpacing = 16.dp, contentPadding = PaddingValues(end = 22.dp),
                    verticalAlignment = Alignment.Top) { page ->
                    Column {
                        pages[page].forEach { track ->
                            TrackRow(track, track.sameAs(current), { play(track) })
                        }
                    }
                }
            }
        }
        val rows = remaining.drop(picks.size)
        if (landing && rows.isNotEmpty()) item { Box(Modifier.padding(horizontal = Gut)) { Section("In rotation") } }
        itemsIndexed(rows, key = { _, t -> t.provider + ":" + t.id }) { idx, t ->
            Box(Modifier.padding(horizontal = if (landing) Gut else 0.dp)) {
                TrackRow(t, t.sameAs(current), { play(t) }, pos = segmentPos(idx, rows.size))
            }
            if (idx < rows.lastIndex) Spacer(Modifier.height(SegmentGap))
        }
        if (feed.next.isNotEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .pressScale(enabled = !feed.loading, onClick = more)
                        .surfacePanel(SegmentPos.Single, shape = EdgePill)
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                ) {
                    Text(
                        if (feed.loading) "Loading…" else "Load more",
                        color = p.limeInk,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}
