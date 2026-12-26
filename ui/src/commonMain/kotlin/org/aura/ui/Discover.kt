package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.selection.selectable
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
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(labels) { label ->
            val selected = label == current
            Box(
                Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.Tab) { select(label) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    Modifier
                        .clip(Edge)
                        .background(if (selected) Lime else Panel)
                        .border(1.dp, if (selected) Lime else HairlineStrong, Edge)
                        .padding(horizontal = if (compact) 10.dp else 13.dp, vertical = 7.dp),
                    color = if (selected) Night else Ink,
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
    val count = tracks.size.coerceAtMost(5)
    val pager = rememberPagerState { count }
    HorizontalPager(pager, pageSpacing = 10.dp, modifier = Modifier.fillMaxWidth()) { index ->
        val t = tracks[index]
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 310.dp)
                .aspectRatio(1.46f)
                .clip(Edge)
                .border(1.dp, HairlineStrong, Edge)
                .clickable(onClickLabel = "Play ${t.title}") { play(t) }
        ) {
            Cover(t, Modifier.matchParentSize())
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Night.copy(alpha = 0.82f),
                        0.26f to Night.copy(alpha = 0.08f),
                        0.52f to Night.copy(alpha = 0.72f),
                        1f to Night.copy(alpha = 0.98f),
                    )
                )
            )
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol(Glyph.Bars, tint = Lime, size = 16.dp)
                Spacer(Modifier.width(7.dp))
                Caption("Spotlight", Ink)
                Spacer(Modifier.weight(1f))
                Caption("0${index + 1} / 0$count", Ink, tabular = true)
            }
            Row(
                Modifier.align(Alignment.BottomStart).padding(start = 15.dp, end = 15.dp, bottom = 15.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        t.title,
                        color = Ink,
                        fontSize = 22.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Label(t.artist.name, Ink.copy(alpha = 0.92f), Modifier.padding(top = 3.dp))
                    Label(
                        listOfNotNull(t.provider, t.credit?.license).joinToString(" · "),
                        Sub,
                        Modifier.padding(top = 1.dp),
                    )
                }
                Box(
                    Modifier.size(48.dp).clip(Edge).background(Lime),
                    contentAlignment = Alignment.Center,
                ) {
                    Symbol(Glyph.Play, "Play featured track", Night, 26.dp)
                }
            }
        }
    }
    if (count > 1) {
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            repeat(count) {
                val active = it == pager.currentPage
                Box(Modifier.size(if (active) 22.dp else 5.dp, 3.dp).background(if (active) Lime else Sub.copy(alpha = 0.35f)))
            }
        }
    }
}

@Composable private fun Shelf(tracks: List<Track>, current: Track?, play: (Track) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(tracks, key = { it.provider + it.id }) { t ->
            val active = t.sameAs(current)
            Column(Modifier.width(126.dp).clip(Edge).clickable { play(t) }) {
                Box {
                    Cover(t, Modifier.size(126.dp))
                    if (active) Box(
                        Modifier.size(126.dp).background(Night.copy(alpha = 0.58f), Edge),
                        contentAlignment = Alignment.Center,
                    ) {
                        Symbol(Glyph.Bars, "Current track", Lime, 26.dp)
                    }
                }
                TrackTitle(t, active, Modifier.padding(top = 7.dp))
                Text(
                    t.provider,
                    color = Sub.copy(alpha = 0.8f),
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

@Composable private fun CollectionRow(item: MusicCollection, open: () -> Unit) {
    val countText = if (item.trackCount > 0) " · ${plural(item.trackCount, "song")}" else ""
    Row(
        Modifier
            .padding(bottom = 6.dp)
            .fillMaxWidth()
            .clip(Edge)
            .background(Panel)
            .border(1.dp, Hairline, Edge)
            .clickable(onClick = open)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sleeve(item.artwork, item.title, Modifier.size(54.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (item.subtitle.isNotBlank() && item.subtitle != item.provider) Label(item.subtitle, Sub, Modifier.padding(top = 1.dp))
            Label("${item.provider} · ${item.kind.label}$countText", Sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp), tabular = true)
        }
        Symbol(Glyph.Right, tint = Sub, size = 18.dp)
    }
}

@Composable internal fun Discover(
    home: Boolean, feed: Feed, sources: List<String>, selectSource: (String?) -> Unit,
    selectFilter: (SearchFilter) -> Unit, search: (String) -> Unit, more: () -> Unit,
    openCollection: (MusicCollection) -> Unit, closeCollection: () -> Unit,
    current: Track?, settings: () -> Unit, refresh: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val a = LocalActions.current
    val scroll = rememberLazyListState()
    val title = feed.heading
    val landing = home && title == null
    LaunchedEffect(feed.query, feed.source, feed.filter, title) { scroll.scrollToItem(0) }
    fun play(track: Track) {
        focus.clearFocus()
        a.engine.play(Playlist(title ?: "Discover", feed.tracks), track)
    }
    fun open(item: MusicCollection) {
        focus.clearFocus()
        openCollection(item)
    }
    val recent = a.saved.recent
    LazyColumn(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Gut, end = Gut, top = 10.dp, bottom = 22.dp),
    ) {
        if (landing) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Brand()
                Spacer(Modifier.weight(1f))
                Tool(Glyph.Gear, "Settings", tint = Ink, size = 23.dp, action = settings)
            }
            Spacer(Modifier.height(14.dp))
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
                    TextButton({ play(first) }) {
                        Text("Play all", color = Lime, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
        } else {
            item {
                Heading("Search", 27, Modifier.padding(top = 8.dp, bottom = 10.dp))
                OutlinedTextField(
                    feed.query, search, Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    singleLine = true, shape = Edge,
                    placeholder = { Text("Songs, artists, albums", color = Sub, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Symbol(Glyph.Search, "Search", Sub, 20.dp) },
                    trailingIcon = {
                        if (feed.query.isNotEmpty()) Tool(Glyph.Remove, "Clear search", Sub, 19.dp) {
                            search("")
                            focus.clearFocus()
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Raised,
                        unfocusedContainerColor = Panel,
                        focusedBorderColor = Lime.copy(alpha = 0.7f),
                        unfocusedBorderColor = HairlineStrong,
                        focusedTextColor = Ink,
                        unfocusedTextColor = Ink,
                        cursorColor = Lime,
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
                                .heightIn(min = 44.dp)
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
                                color = if (selected) Lime else Sub,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Spacer(Modifier.height(5.dp))
                            Box(Modifier.width(20.dp).height(2.dp).background(if (selected) Lime else Color.Transparent))
                        }
                    }
                }
                val online = feed.source ?: "YouTube and Spotify"
                Text(
                    if (online == "Device") "Search stays on this device." else "Search terms go to $online.",
                    color = Sub.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
            }
            if (feed.query.isBlank() && feed.source != "Device") item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Hindi hits", "English hits", "Bollywood", "Punjabi", "Pop", "Lo-fi", "Arijit Singh", "Ed Sheeran")) { query ->
                        Box(
                            Modifier
                                .clip(Edge)
                                .background(Panel)
                                .border(1.dp, HairlineStrong, Edge)
                                .clickable { focus.clearFocus(); search(query) }
                                .padding(horizontal = 13.dp, vertical = 9.dp)
                        ) {
                            Text(query, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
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
                    .background(Panel, Edge)
                    .border(1.dp, Hairline, Edge)
                    .padding(vertical = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Symbol(Glyph.Bars, tint = Lime, size = 28.dp)
                Heading(if (landing) "Tuning in…" else "Loading…", 20, Modifier.padding(top = 10.dp))
                Label("Fetching authorised catalogue", Sub, Modifier.padding(top = 4.dp))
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
                        Column(Modifier.width(134.dp).clip(Edge).clickable { open(c) }) {
                            Sleeve(c.artwork, c.title, Modifier.size(134.dp))
                            Text(
                                c.title,
                                color = Ink,
                                modifier = Modifier.padding(top = 7.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            Label(c.provider, Sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp))
                        }
                    }
                }
            }
        } else {
            if (title == null && (feed.tracks.isNotEmpty() || feed.collections.isNotEmpty())) item {
                Section(if (feed.query.isBlank()) "Discover" else feed.filter.label)
            }
            items(feed.collections, key = { "c:" + it.provider + it.url }) { c -> CollectionRow(c) { open(c) } }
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
        items(feed.tracks, key = { it.provider + ":" + it.id }) { t -> TrackRow(t, t.sameAs(current), { play(t) }) }
        if (feed.next.isNotEmpty()) item {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                TextButton(
                    more,
                    enabled = !feed.loading,
                    modifier = Modifier.background(Panel, Edge).border(1.dp, HairlineStrong, Edge),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(if (feed.loading) "Loading…" else "Load more", color = Lime, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
