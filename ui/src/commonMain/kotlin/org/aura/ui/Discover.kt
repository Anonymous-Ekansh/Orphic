package org.aura.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
                if (selected) p.lime else p.glass,
                tween(if (LocalMotion.current) 180 else 0),
                label = "chipBg",
            )
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .pressScale(target = 0.96f) { select(label) }
                    .selectable(selected, role = Role.Tab) { select(label) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier
                        .glassCard(
                            SegmentPos.Single,
                            active = selected,
                            shape = EdgePill,
                            fill = bg,
                        )
                        .padding(horizontal = if (compact) 11.dp else 15.dp, vertical = 8.dp),
                    color = if (selected) p.onLime else p.ink,
                    fontSize = if (compact) 12.sp else 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable private fun Spotlight(tracks: List<Track>, play: (Track) -> Unit) {
    val p = O
    val count = tracks.size.coerceAtMost(5)
    val pager = rememberPagerState { count }
    HorizontalPager(pager, pageSpacing = 12.dp, modifier = Modifier.fillMaxWidth()) { index ->
        val t = tracks[index]
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 316.dp)
                .aspectRatio(1.44f)
                .pressScale(target = 0.985f, onClickLabel = "Play ${t.title}") { play(t) }
                .glassCard(SegmentPos.Single, shape = EdgeCover)
        ) {
            Cover(t, Modifier.matchParentSize(), shape = EdgeCover)
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color(0xff050508).copy(alpha = 0.72f),
                        0.28f to Color(0xff050508).copy(alpha = 0.06f),
                        0.54f to Color(0xff050508).copy(alpha = 0.68f),
                        1f to Color(0xff050508).copy(alpha = 0.96f),
                    )
                )
            )
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(EdgePill)
                        .background(Color(0xff050508).copy(alpha = 0.50f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), EdgePill)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Symbol(Glyph.Bars, tint = LimeFill, size = 14.dp)
                        Spacer(Modifier.width(6.dp))
                        Caption("Spotlight", Color(0xffeaf6ff))
                    }
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(EdgePill)
                        .background(Color(0xff050508).copy(alpha = 0.50f))
                        .border(0.75.dp, Color.White.copy(alpha = 0.14f), EdgePill)
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Caption("0${index + 1} / 0$count", Color(0xffeaf6ff), tabular = true)
                }
            }
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        t.title,
                        color = Color(0xffeaf6ff),
                        fontSize = 22.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Label(t.artist.name, Color(0xffeaf6ff).copy(alpha = 0.9f), Modifier.padding(top = 3.dp))
                    Label(
                        listOfNotNull(t.provider, t.credit?.license).joinToString(" · "),
                        Color(0xffa7a3c2),
                        Modifier.padding(top = 1.dp),
                    )
                }
                Box(
                    Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.lime),
                    contentAlignment = Alignment.Center,
                ) {
                    Symbol(Glyph.Play, "Play featured track", p.onLime, 26.dp)
                }
            }
        }
    }
    if (count > 1) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            repeat(count) {
                val active = it == pager.currentPage
                Box(
                    Modifier
                        .size(if (active) 24.dp else 6.dp, 4.dp)
                        .clip(EdgePill)
                        .background(if (active) p.limeInk else p.sub.copy(alpha = 0.30f))
                )
            }
        }
    }
}

@Composable private fun Shelf(tracks: List<Track>, current: Track?, play: (Track) -> Unit) {
    val p = O
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tracks, key = { it.provider + it.id }) { t ->
            val active = t.sameAs(current)
            Column(
                Modifier
                    .width(128.dp)
                    .pressScale(target = 0.96f) { play(t) },
            ) {
                Box {
                    Cover(t, Modifier.size(128.dp), shape = EdgeCover)
                    if (active) Box(
                        Modifier.size(128.dp).background(Color(0xff050508).copy(alpha = 0.56f), EdgeCover),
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
            .glassCard(pos)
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
) {
    val p = O
    val focus = LocalFocusManager.current
    val a = LocalActions.current
    val scroll = rememberLazyListState()
    val bottomPad = LocalBottomPadding.current
    val title = feed.heading
    val landing = home && title == null
    LaunchedEffect(feed.query, feed.source, feed.filter, title) { scroll.scrollToItem(0) }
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
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Gut, end = Gut, top = 12.dp, bottom = bottomPad),
    ) {
        if (landing) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Brand()
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(42.dp)
                        .pressScale(target = 0.94f, onClickLabel = "Settings", onClick = settings)
                        .glassCard(SegmentPos.Single, shape = RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Symbol(Glyph.Gear, "Settings", p.ink, 21.dp)
                }
            }
            Spacer(Modifier.height(16.dp))
        } else if (title != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tool(Glyph.Back, "Back", action = closeCollection)
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Heading(title, 22)
                    val suffix = if (feed.next.isEmpty()) "" else "+"
                    val count = if (feed.tracks.size == 1 && feed.next.isEmpty()) "1 track" else "${feed.tracks.size}$suffix tracks"
                    Label(count, tabular = true)
                }
                feed.tracks.firstOrNull { it.availability != Availability.MetadataOnly }?.let { first ->
                    Box(
                        Modifier
                            .pressScale(target = 0.96f) { play(first) }
                            .glassCard(SegmentPos.Single, shape = EdgePill, fill = p.lime)
                            .padding(horizontal = 15.dp, vertical = 8.dp),
                    ) {
                        Text("Play all", color = p.onLime, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        } else {
            item {
                Heading("Search", 27, Modifier.padding(top = 6.dp, bottom = 12.dp))
                OutlinedTextField(
                    feed.query, search, Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    singleLine = true, shape = RoundedCornerShape(16.dp),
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
                        unfocusedContainerColor = p.glass,
                        focusedBorderColor = p.limeInk.copy(alpha = 0.75f),
                        unfocusedBorderColor = p.hairlineStrong,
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
                                    .glassCard(SegmentPos.Single, shape = EdgePill)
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
                    Box(Modifier.padding(bottom = 8.dp)) { Caption("Explore") }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Hindi hits", "English hits", "Bollywood", "Punjabi", "Pop", "Lo-fi", "Arijit Singh", "Ed Sheeran")) { query ->
                        Box(
                            Modifier
                                .pressScale(target = 0.96f) {
                                    focus.clearFocus()
                                    a.change { it.rememberedSearch(query) }
                                    search(query)
                                }
                                .glassCard(SegmentPos.Single, shape = EdgePill)
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                        ) {
                            Text(query, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
                    .glassCard(SegmentPos.Single)
                    .padding(vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Bars, tint = p.limeInk, size = 28.dp)
                Heading(if (landing) "Tuning in…" else "Loading…", 20, Modifier.padding(top = 10.dp))
                Label("Fetching authorised catalogue", p.sub, Modifier.padding(top = 4.dp))
            }
        }
        if (landing) {
            val features = feed.tracks.filter { it.availability == Availability.Stream }
            if (features.isNotEmpty()) item { Spotlight(features, ::play) }
            if (recent.isNotEmpty()) item {
                Section("Recently played")
                Shelf(recent, current) { a.engine.play(Playlist("Recent", recent), it) }
            }
            if (feed.collections.isNotEmpty()) item {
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
        } else {
            if (title == null && (feed.tracks.isNotEmpty() || feed.collections.isNotEmpty())) item {
                Section(if (feed.query.isBlank()) "Discover" else feed.filter.label)
            }
            itemsIndexed(feed.collections, key = { _, c -> "c:" + c.provider + c.url }) { idx, c ->
                CollectionRow(c, segmentPos(idx, feed.collections.size)) { open(c) }
                if (idx < feed.collections.lastIndex) Spacer(Modifier.height(SegmentGap))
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
        if (landing && feed.tracks.isNotEmpty()) item { Section("In rotation") }
        itemsIndexed(feed.tracks, key = { _, t -> t.provider + ":" + t.id }) { idx, t ->
            TrackRow(t, t.sameAs(current), { play(t) }, pos = segmentPos(idx, feed.tracks.size))
            if (idx < feed.tracks.lastIndex) Spacer(Modifier.height(SegmentGap))
        }
        if (feed.next.isNotEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(top = 14.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .pressScale(enabled = !feed.loading, onClick = more)
                        .glassCard(SegmentPos.Single, shape = EdgePill)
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
