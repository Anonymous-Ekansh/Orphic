package org.aura.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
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
                if (selected) p.lime.copy(alpha = 0.15f) else p.panelFill,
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
                        .surfacePanel(
                            SegmentPos.Single,
                            active = selected,
                            shape = EdgePill,
                            fill = bg,
                        )
                        .padding(horizontal = if (compact) 11.dp else 15.dp, vertical = 8.dp),
                    color = if (selected) p.limeInk else p.sub,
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

@Composable internal fun CollectionHero(title: String, image: String?, info: String, artist: Boolean) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Sleeve(image, title, Modifier.size(166.dp), if (artist) RoundedCornerShape(50) else EdgeCover)
        Heading(title, 25, Modifier.padding(top = 16.dp))
        Label(info, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable private fun Spotlight(tracks: List<Track>, settings: () -> Unit, play: (Track) -> Unit) {
    val p = O
    val motion = LocalMotion.current
    val count = tracks.size.coerceAtMost(5)
    val pager = rememberPagerState { count }
    Box(Modifier.fillMaxWidth()) {
        HorizontalPager(pager, modifier = Modifier.fillMaxWidth()) { index ->
            val track = tracks[index]
            Box(Modifier.fillMaxWidth().heightIn(max = 430.dp).aspectRatio(1.03f).clip(RectangleShape)) {
                Cover(track, Modifier.matchParentSize().graphicsLayer {
                    val crop = if (track.provider == "YouTube") 1.34f else 1f
                    val offset = if (motion) (pager.currentPage - index) + pager.currentPageOffsetFraction else 0f
                    val zoom = kotlin.math.abs(offset) * 0.08f
                    scaleX = crop + zoom
                    scaleY = crop + zoom
                    translationX = offset * size.width * 0.035f
                }, RectangleShape)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.84f),
                    0.30f to Color.Transparent,
                    0.53f to Color.Black.copy(alpha = 0.54f),
                    0.67f to Color.Black.copy(alpha = 0.83f),
                    0.91f to Color.Black.copy(alpha = 0.93f),
                    1f to if (p.dark) p.bg else Color.Black.copy(alpha = 0.93f),
                )))
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 28.dp)) {
                    Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Symbol(Glyph.Bars, tint = LimeFill, size = 14.dp)
                        Spacer(Modifier.width(7.dp))
                        Text("Spotlight  ·  " + track.provider, color = Color.White,
                            fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(track.title, color = Color.White, fontSize = if (track.title.length > 42) 22.sp else 26.sp, lineHeight = 29.sp,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Label(listOfNotNull(track.artist.name, track.credit?.license).joinToString(" · "), Color.White)
                    Spacer(Modifier.height(14.dp))
                    PlayButton { play(track) }
                }
            }
        }
        Row(Modifier.padding(horizontal = Gut, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Brand(overArt = true)
            Spacer(Modifier.weight(1f))
            Tool(Glyph.Gear, "Settings", Color.White, action = settings)
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 46.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(count) {
                val selected = it == pager.currentPage
                val width by animateDpAsState(if (selected) 19.dp else 5.dp,
                    tween(if (motion) 190 else 0), label = "spotlightPage")
                Box(Modifier.size(width, 5.dp)
                    .background(if (selected) p.lime else Color.White.copy(alpha = 0.48f), EdgePill))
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
            .surfacePanel(pos)
            .padding(horizontal = 12.dp, vertical = 11.dp),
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
    picks: Feed, retryPicks: () -> Unit,
) {
    val p = O
    val focus = LocalFocusManager.current
    val a = LocalActions.current
    val resultsScroll = key(feed.query, feed.source, feed.filter) { rememberLazyListState() }
    val scroll = if (feed.collection == null) resultsScroll else key(feed.collection?.url) { rememberLazyListState() }
    val bottomPad = LocalBottomPadding.current
    val title = feed.heading
    val landing = home && title == null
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
    val columns = (LocalWindowInfo.current.containerSize.width / LocalDensity.current.density / 162).toInt().coerceIn(2, 4)
    val margin = if (landing) 0.dp else Gut
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = margin, end = margin, top = if (features.isEmpty()) 12.dp else 0.dp, bottom = bottomPad),
    ) {
        if (landing) item {
            if (features.isNotEmpty()) Spotlight(features, settings, ::play)
            else Row(Modifier.padding(horizontal = Gut), verticalAlignment = Alignment.CenterVertically) {
                Brand()
                Spacer(Modifier.weight(1f))
                Tool(Glyph.Gear, "Settings", action = settings)
            }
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
                    Heading("Search", 27, Modifier.weight(1f))
                    Tool(Glyph.Gear, "Settings", action = settings)
                }
                OutlinedTextField(
                    feed.query, search, Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    singleLine = true, shape = EdgePill,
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
                LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    items(listOf("All") + sources) { source ->
                        val selected = source == (feed.source ?: "All")
                        Column(
                            Modifier
                                .heightIn(min = 42.dp)
                                .selectable(selected, role = Role.Tab) {
                                    focus.clearFocus()
                                    selectSource(source.takeUnless { it == "All" })
                                }
                                .padding(top = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                source,
                                fontSize = 14.sp,
                                color = if (selected) p.limeInk else p.sub,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(5.dp))
                            Box(
                                Modifier
                                    .width(22.dp)
                                    .height(2.5.dp)
                                    .clip(EdgePill)
                                    .background(if (selected) p.limeInk else Color.Transparent)
                            )
                        }
                    }
                }
                val online = feed.source ?: "YouTube and Spotify"
                Text(
                    if (online == "Device") "Search stays on this device." else "Search terms go to $online.",
                    color = p.sub.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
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
                Spacer(Modifier.height(12.dp))
                val moods = listOf("Feel good", "Focus", "Chill", "Workout", "Romance", "Party")
                moods.chunked(2).forEachIndexed { row, pair ->
                    Row(Modifier.padding(bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEachIndexed { col, mood ->
                            val icon = listOf(Glyph.Sun, Glyph.Bars, Glyph.Moon, Glyph.Speed, Glyph.Heart, Glyph.Spark)[row * 2 + col]
                            val accent = artworkTint(row * 2 + col)
                            Box(Modifier.weight(1f).height(74.dp).clip(EdgeCover).background(lerp(p.raised, accent, if (p.dark) 0.13f else 0.32f))
                                .pressScale {
                                    focus.clearFocus()
                                    search("$mood music")
                                }) {
                                Box(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).graphicsLayer { rotationZ = -14f }) {
                                    Symbol(icon, tint = if (p.dark) accent.copy(alpha = 0.55f) else p.ink.copy(alpha = 0.28f), size = 48.dp)
                                }
                                Text(mood, Modifier.align(Alignment.CenterStart).padding(start = 14.dp),
                                    color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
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
                    .padding(top = 12.dp)
                    .surfacePanel(SegmentPos.Single)
                    .padding(vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Bars, tint = p.limeInk, size = 28.dp)
                Heading(if (landing) "Tuning in…" else "Loading…", 20, Modifier.padding(top = 10.dp))
                Label(if (feed.source == "Device") "Checking local files" else "Checking music sources",
                    p.sub, Modifier.padding(top = 4.dp))
            }
        }
        if (landing) {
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
            if (recent.isNotEmpty()) item {
                Column(Modifier.padding(horizontal = Gut)) {
                    Section("Keep listening")
                    Shelf(recent, current) { a.engine.play(Playlist("Recent", recent), it) }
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
        if (!feed.loading && feed.notice == null && feed.tracks.isEmpty() && feed.collections.isEmpty()) item {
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
                Notice(notice, "Retry") {
                    when {
                        title != null -> refresh()
                        landing -> refresh()
                        else -> search(feed.query)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        val picks = if (landing && feed.tracks.size >= 6) feed.tracks.take(9) else emptyList()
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
        val rows = if (picks.isEmpty()) feed.tracks else feed.tracks.drop(picks.size)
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
