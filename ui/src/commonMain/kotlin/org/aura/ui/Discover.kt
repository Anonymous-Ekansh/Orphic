package org.aura.ui

import androidx.compose.animation.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.onFocusChanged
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

@Composable
private fun SearchHeader(
    feed: Feed, search: (String) -> Unit, selectFilter: (SearchFilter) -> Unit,
    sources: () -> Unit, settings: () -> Unit, takeFocus: Boolean, focused: () -> Unit,
) {
    val p = O
    val actions = LocalActions.current
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val motion = LocalMotion.current
    var editing by remember { mutableStateOf(false) }
    val ring by animateColorAsState(if (editing) p.limeInk else p.hairline,
        tween(if (motion) 160 else 0), label = "searchFocus")
    LaunchedEffect(takeFocus) {
        if (takeFocus) {
            field.requestFocus()
            focused()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Gut)) {
        val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        AnimatedVisibility(!keyboard, enter = if (motion) expandVertically() + fadeIn() else EnterTransition.None,
            exit = if (motion) shrinkVertically() + fadeOut() else ExitTransition.None) {
            Row(Modifier.padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                BrowseTitle("Search", Mark.Search, Modifier.weight(1f))
                Tool(Glyph.Gear, "Settings", action = settings)
            }
        }
        Row(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(EdgeCover)
            .background(p.panelFill).border(1.dp, ring, EdgeCover).heightIn(min = 54.dp).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Symbol(Glyph.Search, tint = if (editing) p.limeInk else p.sub, size = 20.dp)
            BasicTextField(
                feed.query, search, Modifier.weight(1f).focusRequester(field).onFocusChanged { editing = it.isFocused }
                    .padding(start = 10.dp).heightIn(min = 48.dp),
                singleLine = true, textStyle = LocalTextStyle.current.copy(color = p.ink, fontSize = 16.sp),
                cursorBrush = SolidColor(p.limeInk),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    if (feed.query.isNotBlank()) actions.change { it.rememberedSearch(feed.query) }
                    focus.clearFocus()
                }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (feed.query.isEmpty()) Text(
                            if (feed.source == "Device") "Search your files" else "Search " + feed.filter.label.lowercase(),
                            color = p.sub, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                },
            )
            if (feed.query.isNotEmpty()) Tool(Glyph.Remove, "Clear search", p.sub, 17.dp) {
                search("")
                field.requestFocus()
            }
            Box(Modifier.size(1.dp, 20.dp).background(p.hairlineStrong))
            Row(Modifier.heightIn(min = 48.dp).clip(EdgePill).pressScale {
                focus.clearFocus()
                sources()
            }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(feed.source ?: "All", p.ink, Modifier.widthIn(max = 70.dp))
                Spacer(Modifier.width(4.dp))
                Symbol(Glyph.Down, "Select search source", p.sub, 14.dp)
            }
        }
        if (feed.source != "Device") {
            LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                items(SearchFilter.entries) { filter ->
                    val selected = filter == feed.filter
                    val tint by animateColorAsState(if (selected) p.ink else p.sub,
                        tween(if (motion) 170 else 0), label = "filter")
                    Column(Modifier.selectable(selected, role = Role.Tab) {
                        if (!selected) selectFilter(filter)
                    }.heightIn(min = 44.dp).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(filter.label, fontSize = 15.sp, color = tint, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.size(20.dp, 3.dp).background(if (selected) p.limeInk else Color.Transparent))
                    }
                }
            }
        }
        val online = feed.source ?: "YouTube and Spotify"
        Text(if (online == "Device") "Search stays on this device." else "Search terms go to $online.",
            color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 9.dp))
    }
}

@Composable
private fun SearchStart(filter: SearchFilter, run: (String) -> Unit) {
    val p = O
    val a = LocalActions.current
    val history = a.saved.searchHistory
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (history.isNotEmpty()) {
        Section("Recent searches", "Clear") { a.change { it.copy(searchHistory = emptyList()) } }
        history.take(if (expanded) history.size else 3).forEach { query ->
            key(query) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).pressScale { run(query) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Symbol(Glyph.History, tint = p.sub, size = 17.dp)
                        Text(query, Modifier.padding(horizontal = 14.dp), color = p.ink, fontSize = 16.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Tool(Glyph.Remove, "Remove " + query, p.sub, 16.dp) { a.change { it.removeSearch(query) } }
                }
            }
        }
        if (history.size > 3) TextButton({ expanded = !expanded }) {
            Text(if (expanded) "Show less" else "All recent searches", color = p.limeInk)
        }
    }
    if (filter == SearchFilter.Songs || filter == SearchFilter.Playlists) {
        Section("Find your mood")
        BoxWithConstraints {
            val columns = if (maxWidth > 500.dp) 3 else 2
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Scene.entries.chunked(columns).forEach { scenes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        scenes.forEach { scene ->
                            Box(Modifier.weight(1f).clip(EdgeCover).pressScale { run(scene.label + " music") }
                                .heightIn(min = 96.dp, max = 150.dp).aspectRatio(1.6f)) {
                                Landscape(scene, Modifier.matchParentSize())
                                Text(scene.label, Modifier.align(Alignment.BottomStart).padding(13.dp),
                                    color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    Section(if (filter == SearchFilter.Artists) "Try an artist" else "Explore genres")
    val ideas = if (filter == SearchFilter.Artists) listOf("Arijit Singh", "Ed Sheeran", "SZA", "Bad Bunny")
        else DiscoveryStyles
    ideas.chunked(2).forEach { pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            pair.forEach { query ->
                Row(Modifier.weight(1f).heightIn(min = 48.dp).pressScale { run(query) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(query, Modifier.weight(1f), color = p.ink, fontWeight = FontWeight.Medium)
                    Symbol(Glyph.Right, tint = p.sub, size = 15.dp)
                }
            }
        }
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
    val blankScroll = rememberLazyListState()
    val resultsScroll = if (feed.query.isBlank() && feed.source == null) blankScroll
        else key(feed.query, feed.source, feed.filter) { rememberLazyListState() }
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
    Column(Modifier.fillMaxSize()) {
        if (!home && title == null) {
            SearchHeader(feed, search, selectFilter, { sourcePicker = true }, settings, focusPending) {
                focusPending = false
            }
        }
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = if (title != null) 12.dp else 0.dp, bottom = bottomPad),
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
            } else if (feed.query.isBlank() && feed.source != "Device") item(key = "browse") {
                SearchStart(feed.filter) { query ->
                    focus.clearFocus()
                    a.change { it.rememberedSearch(query) }
                    search(query)
                }
            }
            if (feed.loading && feed.tracks.isEmpty() && feed.collections.isEmpty()) item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PixelPulse(true, Modifier.size(26.dp))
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
                    Section(if (feed.source == "Device") "On device" else if (feed.query.isBlank()) "Discover" else feed.filter.label)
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
}
