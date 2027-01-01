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
import kotlinx.coroutines.delay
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

@Composable
internal fun BrowseTabs(labels: List<String>, current: String, select: (String) -> Unit) {
    val motion = LocalMotion.current
    val p = O
    val tabs = rememberLazyListState()
    LaunchedEffect(current) {
        val index = labels.indexOf(current)
        if (index < 0) return@LaunchedEffect
        val visible = tabs.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
        if (visible == null || visible.offset < 0 || visible.offset + visible.size > tabs.layoutInfo.viewportEndOffset) {
            if (motion) tabs.animateScrollToItem(index) else tabs.scrollToItem(index)
        }
    }
    LazyRow(Modifier.fillMaxWidth(), state = tabs, horizontalArrangement = Arrangement.SpaceBetween) {
        items(labels, key = { it }) { label ->
            val selected = label == current
            val tint by animateColorAsState(if (selected) p.ink else p.sub,
                tween(if (motion) 170 else 0), label = "filter")
            val fraction by androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0f,
                tween(if (motion) 185 else 0), label = "filterAccent")
            Column(Modifier.clip(EdgeSmall).selectable(selected, role = Role.Tab) {
                if (!selected) select(label)
            }.heightIn(min = 48.dp).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(label, fontSize = 15.sp, color = tint, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Box(Modifier.size(22.dp, 4.dp).graphicsLayer {
                    scaleX = fraction
                    alpha = fraction
                }.background(p.limeInk))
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

@Composable private fun Shelf(tracks: List<Track>, current: Track?, state: LazyListState = rememberLazyListState(), reasons: Map<String, String> = emptyMap(), play: (Track) -> Unit) {
    val p = O
    val actions = LocalActions.current
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = Gut), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        items(tracks, key = { it.provider + ":" + it.id }) { t ->
            val active = t.sameAs(current)
            Column(
                Modifier
                    .width(140.dp)
                    .pressScale(target = 0.96f) {
                        if (!t.hasPlaybackSource()) actions.options(t, null) else play(t)
                    },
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
                if (!t.hasPlaybackSource()) {
                    Text(
                        "Metadata only",
                        color = p.sub.copy(alpha = 0.8f),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                } else {
                    reasons[t.provider + ":" + t.id]?.takeIf { it.showRecommendationCaption() }?.let { reason ->
                        Text(
                            reason,
                            color = p.sub.copy(alpha = 0.78f),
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
    }
}

@Composable private fun CollectionRow(item: MusicCollection, pos: SegmentPos, open: () -> Unit) {
    val p = O
    val countText = if (item.trackCount > 0) " · ${plural(item.trackCount, "song")}" else ""
    Row(
        Modifier
            .fillMaxWidth()
            .pressScale(target = 0.975f, onClick = open)
            .surfacePanel(pos)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Sleeve(item.artwork, item.title, Modifier.size(54.dp), shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (item.subtitle.isNotBlank() && item.subtitle != item.provider) Label(item.subtitle, p.sub, Modifier.padding(top = 1.dp))
            Label("${item.kind.label}$countText", p.sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp), tabular = true)
        }
        Symbol(Glyph.Right, tint = p.sub, size = 18.dp)
    }
}

private val SearchBrowseFilters = listOf(SearchFilter.Songs, SearchFilter.Albums, SearchFilter.Artists)

private val SuggestedArtists = listOf(
    "The Weeknd", "Taylor Swift", "Kendrick Lamar", "SZA",
    "Billie Eilish", "Bad Bunny", "Tame Impala", "Sabrina Carpenter",
    "Daft Punk", "Fred again..", "Frank Ocean", "Bruno Mars",
)

private const val SuggestionsTabLabel = "Suggestions"

@Composable
private fun SearchHeader(
    feed: Feed, search: (String) -> Unit, selectFilter: (SearchFilter) -> Unit,
    sources: () -> Unit, settings: () -> Unit, takeFocus: Boolean, focused: () -> Unit,
    trending: List<Track> = emptyList(),
    showSuggestions: Boolean = false,
    onSelectSuggestions: (Boolean) -> Unit = {},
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
                Heading("Search", 32, Modifier.weight(1f), pixel = true)
                Tool(Glyph.Gear, "Settings", action = settings)
            }
        }
        Row(
            Modifier
                .padding(vertical = 6.dp)
                .fillMaxWidth()
                .surfacePanel(SegmentPos.Single, shape = EdgeCover, fill = p.panelFill, bordered = false)
                .border(if (editing) 1.dp else 0.7.dp, ring, EdgeCover)
                .heightIn(min = 54.dp)
                .padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            val activeFilter = feed.filter.takeIf { it in SearchBrowseFilters } ?: SearchFilter.Songs
            val tabLabels = SearchBrowseFilters.map { it.label } + SuggestionsTabLabel
            val selectedLabel = if (showSuggestions) SuggestionsTabLabel else activeFilter.label
            BrowseTabs(tabLabels, selectedLabel) { selected ->
                if (selected == SuggestionsTabLabel) {
                    focus.clearFocus()
                    onSelectSuggestions(true)
                } else {
                    onSelectSuggestions(false)
                    selectFilter(SearchBrowseFilters.first { it.label == selected })
                }
            }
        }
        when (feed.source) {
            "Device" -> null
            "YouTube" -> "Search terms go to YouTube."
            "Spotify" -> "Search terms go to Spotify."
            else -> "Search terms go to YouTube and Spotify."
        }?.let { note ->
            Text(note, color = p.sub, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(bottom = 9.dp))
        }
        if (editing && feed.query.isNotBlank() && feed.source != "Device") {
            val q = feed.query.trim().lowercase()
            val hints = remember(q, actions.saved.searchHistory, trending) {
                (actions.saved.searchHistory.filter { it.lowercase().contains(q) && !it.equals(feed.query.trim(), true) } +
                    SuggestedArtists.filter { it.lowercase().contains(q) && !it.equals(feed.query.trim(), true) } +
                    trending.map { it.title }.filter { it.lowercase().contains(q) && !it.equals(feed.query.trim(), true) })
                    .distinctBy { it.lowercase() }
                    .take(5)
            }
            if (hints.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(bottom = 10.dp),
                ) {
                    items(hints, key = { "hint:$it" }) { hint ->
                        Row(
                            Modifier
                                .pressScale(target = 0.96f) {
                                    actions.change { it.rememberedSearch(hint) }
                                    search(hint)
                                    focus.clearFocus()
                                }
                                .surfacePanel(SegmentPos.Single, shape = EdgePill)
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Symbol(Glyph.Search, tint = p.sub, size = 13.dp)
                            Text(hint, Modifier.padding(start = 6.dp), color = p.ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchStart(
    filter: SearchFilter,
    showSuggestions: Boolean,
    trending: List<Track>,
    current: Track?,
    onPlayTrending: (Track) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenMood: (Mood) -> Unit,
    run: (String) -> Unit,
) {
    val p = O
    val a = LocalActions.current
    if (showSuggestions) {
        val topTrending = remember(trending) { trending.filter { it.availability == Availability.Stream }.take(15) }
        Section("Suggestions")
        if (topTrending.isEmpty()) {
            Empty(Glyph.Bars, "No suggestions yet", "Connect to browse trending tracks.")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
                topTrending.forEachIndexed { idx, track ->
                    TrackRow(
                        track,
                        track.sameAs(current),
                        { onPlayTrending(track) },
                        pos = segmentPos(idx, topTrending.size),
                        status = if (idx < 5) "#${idx + 1} Trending" else null,
                    )
                }
            }
        }
        return
    }
    val history = a.saved.searchHistory
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (history.isNotEmpty()) {
        Section("Recent searches", "Clear") { a.change { it.copy(searchHistory = emptyList()) } }
        val shown = history.take(if (expanded) history.size else 3)
        Column(verticalArrangement = Arrangement.spacedBy(SegmentGap)) {
            shown.forEachIndexed { idx, query ->
                key(query) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .surfacePanel(segmentPos(idx, shown.size))
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).pressScale { run(query) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Symbol(Glyph.History, tint = p.sub, size = 17.dp)
                            Text(query, Modifier.padding(horizontal = 13.dp), color = p.ink, fontSize = 15.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Tool(Glyph.Remove, "Remove " + query, p.sub, 16.dp) { a.change { it.removeSearch(query) } }
                    }
                }
            }
        }
        if (history.size > 3) TextButton({ expanded = !expanded }) {
            Text(if (expanded) "Show less" else "All recent searches", color = p.limeInk)
        }
    }
    if (filter == SearchFilter.Songs) {
        Section("Find your mood")
        BoxWithConstraints {
            val columns = if (maxWidth > 500.dp) 3 else 2
            Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Scene.entries.chunked(columns).forEach { scenes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        scenes.forEach { scene ->
                            Box(
                                Modifier
                                    .weight(1f)
                                    .pressScale(target = 0.965f) { onOpenMood(scene.mood) }
                                    .clip(EdgeCover)
                                    .border(0.7.dp, Color.White.copy(alpha = 0.14f), EdgeCover)
                                    .heightIn(min = 96.dp, max = 140.dp)
                                    .aspectRatio(1.6f),
                            ) {
                                Landscape(scene, Modifier.matchParentSize())
                                Box(
                                    Modifier.matchParentSize().background(
                                        Brush.verticalGradient(
                                            0f to Color.Transparent,
                                            0.52f to Color.Transparent,
                                            1f to Color.Black.copy(alpha = 0.52f),
                                        )
                                    )
                                )
                                Text(scene.label, Modifier.align(Alignment.BottomStart).padding(13.dp),
                                    color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(columns - scenes.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    Section(when (filter) {
        SearchFilter.Albums -> "Albums by artist"
        SearchFilter.Artists -> "Try an artist"
        else -> "Explore genres"
    })
    val ideas = if (filter == SearchFilter.Artists || filter == SearchFilter.Albums) SuggestedArtists else DiscoveryStyles
    val onSelectIdea: (String) -> Unit = if (filter == SearchFilter.Artists) onOpenArtist else run
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ideas.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { query ->
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .pressScale(target = 0.965f) { onSelectIdea(query) }
                            .surfacePanel(SegmentPos.Single, shape = RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(query, Modifier.weight(1f), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Symbol(Glyph.Right, tint = p.sub.copy(alpha = 0.72f), size = 15.dp)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable internal fun Discover(
    home: Boolean, feed: Feed, sources: List<String>, selectSource: (String?) -> Unit,
    selectFilter: (SearchFilter) -> Unit, search: (String) -> Unit, more: () -> Unit,
    openCollection: (MusicCollection) -> Unit, closeCollection: () -> Unit,
    current: Track?, settings: () -> Unit, refresh: () -> Unit,
    picks: Feed, retryPicks: () -> Unit, reselect: Int, replay: () -> Unit, preferences: () -> Unit,
    trending: List<Track> = emptyList(),
    topArtists: List<RankedArtist> = emptyList(),
    topTracks: List<RankedTrack> = emptyList(),
    forgotten: List<Track> = emptyList(),
    pickReasons: List<RankedRecommendation> = emptyList(),
    dailyMixes: List<DailyMix> = emptyList(),
    mixes: Feed = Feed(),
    onQuickSearch: (String) -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onOpenMood: (Mood) -> Unit = {},
    forYouSections: List<RecommendationSection> = emptyList(),
    onOpenForYou: () -> Unit = {},
    onVisibleRecommendations: (List<Track>) -> Unit = {},
    onPlayRecommendation: (RecommendationSection, Track) -> Unit = { _, _ -> },
    onPlaySearch: ((Feed, Track) -> Unit)? = null,
) {
    val p = O
    val focus = LocalFocusManager.current
    var sourcePicker by remember { mutableStateOf(false) }
    var showSuggestions by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(feed.query, feed.source) {
        if (feed.query.isNotBlank() || feed.source == "Device") showSuggestions = false
    }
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
        val searching = !home && feed.query.isNotBlank()
        if (searching) a.change { it.rememberedSearch(feed.query) }
        val searchPlay = onPlaySearch
        if (searching && searchPlay != null && feed.collection == null && feed.filter == SearchFilter.Songs) {
            searchPlay(feed, track)
            return
        }
        a.engine.play(Playlist(title ?: "Discover", feed.tracks), track)
    }
    fun open(item: MusicCollection) {
        focus.clearFocus()
        if (!home && feed.query.isNotBlank()) a.change { it.rememberedSearch(feed.query) }
        openCollection(item)
    }
    val searching = feed.loading && feed.tracks.isEmpty() && feed.collections.isEmpty()
    var showLoading by remember { mutableStateOf(false) }
    LaunchedEffect(searching, feed.query, feed.filter, feed.source) {
        showLoading = false
        if (searching) {
            // Let the query debounce and fast cache hits finish before announcing the wait.
            delay(if (feed.query.isBlank()) 170L else 450L)
            showLoading = true
        }
    }
    val recent = if (a.saved.pauseHistory) emptyList() else a.saved.recent
    val sessionPicks = forYouSections.firstOrNull { it.id == SessionPicks.ID }
    val reserved = remember(sessionPicks) { sessionPicks?.cards.orEmpty().mapTo(hashSetOf()) { it.track.dedupKey() } }
    val personal = remember(picks.tracks, a.saved.hiddenTrackKeys, a.saved.hiddenArtists, reserved) {
        picks.tracks.filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) &&
            it.dedupKey() !in reserved }.take(16)
    }
    val forYouPool = remember(forYouSections, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        forYouSections.filterNot { it.id == SessionPicks.ID }
            .flatMap { sec -> sec.cards.map { it.track } }
            .filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) }
            .distinctBy { it.dedupKey() }
    }
    val topPool = remember(topTracks, a.saved.hiddenTrackKeys, a.saved.hiddenArtists, a.saved.pauseHistory) {
        if (a.saved.pauseHistory) emptyList() else topTracks.map { it.track }
            .filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) }
            .distinctBy { it.dedupKey() }
    }
    val rotationPool = remember(forYouSections, recent, topPool, personal, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        val repeatCards = forYouSections
            .filter { it.id == SmartSection.OnRepeat.id || it.id == SmartSection.Rediscover.id || it.id == SmartSection.MadeForYou.id }
            .flatMap { it.cards.map { c -> c.track } }
        (topPool + recent + repeatCards + personal)
            .filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) }
            .distinctBy { it.dedupKey() }
    }
    val cleanTrending = remember(feed.tracks, landing, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        if (landing) feed.tracks.filter { !it.isCompilationSpam() && !a.saved.isHidden(it) } else feed.tracks
    }
    // Personalized hero cards lead with taste picks & For you songs before falling back to trending.
    val features = remember(landing, personal, forYouPool, cleanTrending, a.saved, topArtists, reserved) {
        if (!landing) emptyList() else RecommendationEngine.pickSpotlight(
            (personal + forYouPool + cleanTrending).filter { it.hasPlaybackSource() && it.dedupKey() !in reserved }
                .distinctBy { it.dedupKey() },
            if (a.saved.pauseHistory) Listening(pauseHistory = true) else a.saved,
            if (a.saved.pauseHistory) emptyList() else topArtists,
            limit = 5,
        )
    }
    val speedDial = remember(landing, topPool, a.saved, personal, forYouPool, recent, cleanTrending, features, reserved) {
        if (!landing) emptyList() else {
            val featureKeys = reserved + features.map { it.dedupKey() }
            val activityPool = (topPool + a.saved.favourites + personal + forYouPool + recent.drop(2))
                .filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) }
                .filterNot { it.dedupKey() in featureKeys }
                .distinctBy { it.dedupKey() }
            (activityPool + cleanTrending.filter { it.hasPlaybackSource() && it.dedupKey() !in featureKeys })
                .distinctBy { it.dedupKey() }
                .take(6).takeIf { it.size >= 4 }.orEmpty()
        }
    }
    val heroKeys = remember(features, speedDial, sessionPicks) {
        (features + speedDial + sessionPicks?.cards.orEmpty().map { it.track }).mapTo(hashSetOf()) { it.dedupKey() }
    }
    val homeCards = remember(personal, heroKeys) { personal.filterNot { it.dedupKey() in heroKeys }.take(8) }
    val displayRecent = remember(landing, recent, heroKeys, homeCards, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        if (!landing) emptyList() else {
            val used = heroKeys + homeCards.map { it.dedupKey() }
            recent.filter { it.hasPlaybackSource() && !a.saved.isHidden(it) && it.dedupKey() !in used }
                .distinctBy { it.dedupKey() }
        }
    }
    val shownKeys = remember(heroKeys, homeCards, displayRecent) {
        heroKeys + (homeCards + displayRecent).map { it.dedupKey() }
    }
    // Keep search/collection order untouched; personalize Home Quick picks and In rotation from user activity.
    val remaining = remember(cleanTrending, shownKeys, landing) {
        if (!landing || shownKeys.isEmpty()) cleanTrending
        else cleanTrending.filterNot { it.dedupKey() in shownKeys }
    }
    val quick = remember(landing, personal, forYouPool, topPool, a.saved.favourites, shownKeys, remaining) {
        if (!landing) emptyList() else {
            val picked = (personal + forYouPool + topPool + a.saved.favourites)
                .filter { it.hasPlaybackSource() && !it.isCompilationSpam() && !a.saved.isHidden(it) }
                .filterNot { it.dedupKey() in shownKeys }
                .distinctBy { it.dedupKey() }
            (picked + remaining.filter { it.hasPlaybackSource() })
                .distinctBy { it.dedupKey() }
                .take(6)
                .takeIf { it.size >= 6 }.orEmpty()
        }
    }
    val quickKeys = remember(quick) { quick.map { it.dedupKey() }.toSet() }
    val rows = remember(landing, rotationPool, shownKeys, quickKeys, remaining, quick.size) {
        if (!landing) remaining.drop(quick.size)
        else {
            val used = shownKeys + quickKeys
            val personalRows = rotationPool.filterNot { it.dedupKey() in used }
            (personalRows + remaining.filterNot { it.dedupKey() in used })
                .distinctBy { it.dedupKey() }
                .take(5)
        }
    }
    val trendingOnly = remember(landing, cleanTrending, shownKeys, quickKeys, rows) {
        if (!landing) emptyList() else {
            val usedAbove = shownKeys + quickKeys + rows.map { it.dedupKey() }.toSet()
            val playable = cleanTrending.filter { it.hasPlaybackSource() }.distinctBy { it.dedupKey() }
            val fresh = playable.filterNot { it.dedupKey() in usedAbove }
            fresh.take(12)
        }
    }
    val usedKeys = remember(landing, shownKeys, quickKeys, rows, trendingOnly) {
        if (landing) shownKeys + quickKeys + (rows + trendingOnly).map { it.dedupKey() } else emptySet()
    }
    val forgottenPicks = remember(landing, a.saved.pauseHistory, forgotten, usedKeys, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        if (!landing || a.saved.pauseHistory) emptyList() else forgotten
            .filter { it.hasPlaybackSource() && !a.saved.isHidden(it) && it.dedupKey() !in usedKeys }
            .distinctBy { it.dedupKey() }
    }
    val rediscover = remember(landing, a.saved.favourites, usedKeys, forgottenPicks, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        if (!landing) emptyList() else {
            val used = usedKeys + forgottenPicks.map { it.dedupKey() }
            a.saved.favourites.asSequence()
                .filter { it.hasPlaybackSource() && !a.saved.isHidden(it) && it.dedupKey() !in used }
                .distinctBy { it.dedupKey() }.take(10).toList()
        }
    }
    val visibleMixes = remember(mixes.tracks, a.saved.hiddenTrackKeys, a.saved.hiddenArtists) {
        mixes.tracks.filterNot(a.saved::isHidden)
    }
    val columns = (LocalWindowInfo.current.containerSize.width / LocalDensity.current.density / 162).toInt().coerceIn(2, 4)
    val margin = if (landing) 0.dp else Gut
    Column(Modifier.fillMaxSize()) {
        if (!home && title == null) {
            SearchHeader(
                feed,
                { q ->
                    if (q.isNotBlank()) showSuggestions = false
                    search(q)
                },
                { f ->
                    showSuggestions = false
                    selectFilter(f)
                },
                { sourcePicker = true },
                settings,
                focusPending,
                { focusPending = false },
                trending = trending,
                showSuggestions = showSuggestions,
                onSelectSuggestions = { showSuggestions = it },
            )
        }
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = if (title != null) 12.dp else 0.dp, bottom = bottomPad),
        ) {
            if (landing) {
                item(key = "spotlight") {
                    val visible by remember {
                        derivedStateOf {
                            val info = scroll.layoutInfo
                            val hero = info.visibleItemsInfo.firstOrNull { it.key == "spotlight" }
                            hero != null && hero.offset + hero.size / 2 >= info.viewportStartOffset
                        }
                    }
                    Spotlight(features, settings, { track ->
                        if (a.saved.pauseHistory) a.engine.play(Playlist("Spotlight", features), track)
                        else onPlayRecommendation(RecommendationSection("home", SmartSection.MadeForYou,
                            "Spotlight", cards = features.map { RecommendationCard(it, "home") }), track)
                    }, replay, preferences, feed.loading, visible, onVisibleRecommendations)
                }
                item(key = "mixBuilder") {
                    val mixSeed = current?.takeIf { it.hasPlaybackSource() }
                        ?: features.firstOrNull { it.hasPlaybackSource() }
                        ?: trending.firstOrNull { it.hasPlaybackSource() }
                    if (mixSeed != null) {
                        MixBuilderBanner(mixSeed = mixSeed, onStartMix = a.startSideB)
                    }
                }
                // Home tab banner: opens the personal For You screen.
                if ("ForYou" in a.saved.hiddenNavTabs) item(key = "forYou") {
                    ForYouBanner(forYouSections, a.saved.adventure, onOpenForYou)
                }
                sessionPicks?.let { session ->
                    item(key = "session-picks") {
                        Box(Modifier.padding(horizontal = Gut)) { Section(session.title, "For you", onOpenForYou) }
                        val tracks = session.cards.map { it.track }
                        val shelf = recommendationShelfState(scroll, "session-picks", tracks, onVisibleRecommendations)
                        Shelf(tracks, current, shelf) { onPlayRecommendation(session, it) }
                    }
                }
            } else if (title != null) item {
                val collection = feed.collection
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Tool(Glyph.Back, "Back", action = closeCollection)
                    Caption(collection?.kind?.label.orEmpty())
                }
                val count = if (feed.next.isEmpty()) plural(feed.tracks.size, "track") else "${feed.tracks.size}+ tracks"
                CollectionHero(title, collection?.artwork ?: feed.tracks.firstOrNull()?.artwork,
                    listOfNotNull(collection?.subtitle?.takeIf { it.isNotBlank() && it != title },
                        count.takeIf { feed.tracks.isNotEmpty() }).joinToString(" · "),
                    collection?.kind == CollectionKind.Artist)
                Row(Modifier.fillMaxWidth().padding(bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    feed.tracks.firstOrNull { it.hasPlaybackSource() }?.let { first -> PlayButton { play(first) } }
                    if (collection != null && collection.kind != CollectionKind.Artist && feed.tracks.isNotEmpty()) {
                        when (collection.provider) {
                            "Device" -> Label("On device", p.sub)
                            else -> DownloadListTool(collection.title) { a.downloadCollection(collection) }
                        }
                    }
                }
            } else if (feed.query.isBlank() && feed.source != "Device") item(key = "browse") {
                SearchStart(
                    filter = feed.filter.takeIf { it in SearchBrowseFilters } ?: SearchFilter.Songs,
                    showSuggestions = showSuggestions,
                    trending = trending,
                    current = current,
                    onPlayTrending = { track ->
                        focus.clearFocus()
                        a.engine.play(Playlist("Top trending", trending), track)
                    },
                    onOpenArtist = { artistName ->
                        focus.clearFocus()
                        onOpenArtist(artistName)
                    },
                    onOpenMood = { mood ->
                        focus.clearFocus()
                        onOpenMood(mood)
                    },
                ) { query ->
                    focus.clearFocus()
                    a.change { it.rememberedSearch(query) }
                    search(query)
                }
            }
            if (searching && showLoading) item(key = "loading") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (motion) CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = p.limeInk,
                        trackColor = p.ink.copy(alpha = 0.14f),
                        strokeWidth = 2.5.dp,
                    )
                    Heading(if (landing) "Tuning in…" else "Loading…", 20, Modifier.padding(top = 12.dp))
                    Label(if (feed.source == "Device") "Checking local files" else "Checking music sources",
                        p.sub, Modifier.padding(top = 4.dp))
                }
            }
            if (landing) {
                if (speedDial.size >= 4) item(key = "speedDial") {
                    SpeedDialGrid(speedDial, current) { track ->
                        a.engine.play(Playlist("Speed dial", speedDial), track)
                    }
                }
                if (recent.isNotEmpty()) item(key = "recent") {
                    if (displayRecent.isNotEmpty()) {
                        Box(Modifier.padding(horizontal = Gut)) { Section("Keep listening") }
                        val pairs = remember(displayRecent) { displayRecent.chunked(2) }
                        LazyRow(contentPadding = PaddingValues(horizontal = Gut), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            items(pairs) { pair ->
                                Column(Modifier.width(242.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    pair.forEach { t ->
                                        Row(Modifier.fillMaxWidth().pressScale(onClickLabel = "Play " + t.title) {
                                            a.engine.play(Playlist("Recent", displayRecent), t)
                                        }, verticalAlignment = Alignment.CenterVertically) {
                                            Cover(t, Modifier.size(50.dp), EdgeSmall)
                                            TrackTitle(t, t.sameAs(current), Modifier.weight(1f).padding(start = 12.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (feed.tracks.isNotEmpty()) item(key = "moods") {
                    MoodStrip(onOpenMood)
                }
                if (forgottenPicks.isNotEmpty()) item(key = "forgotten") {
                    Box(Modifier.padding(horizontal = Gut)) { Section("Forgotten favourites") }
                    Shelf(forgottenPicks, current) { a.engine.play(Playlist("Forgotten favourites", forgottenPicks), it) }
                }
                if (rediscover.isNotEmpty()) item(key = "rediscover") {
                    Box(Modifier.padding(horizontal = Gut)) { Section("Rediscover favourites") }
                    Shelf(rediscover, current) { a.engine.play(Playlist("Favourites", rediscover), it) }
                } else if (feed.tracks.isEmpty() && !feed.loading && usedKeys.isEmpty() && forgottenPicks.isEmpty() && a.saved.favourites.isNotEmpty()) item(key = "saved") {
                    val favourites = a.saved.favourites
                    Box(Modifier.padding(horizontal = Gut)) { Section("Favourites") }
                    Shelf(favourites, current) { a.engine.play(Playlist("Favourites", favourites), it) }
                }
                val hasTastePicks = picks.tracks.isNotEmpty() || picks.loading || picks.notice != null
                if (hasTastePicks && (homeCards.isNotEmpty() || picks.tracks.isEmpty()) && (picks.query.isNotBlank() || !picks.heading.isNullOrBlank())) item(key = "personal") {
                    val picksHeading = picks.heading?.takeIf { it.isNotBlank() }
                        ?: a.saved.discoveryStyle
                            ?.takeIf { a.saved.discoveryQuery() != null }
                            ?.let { "$it for you" }
                        ?: "Picked for you"
                    Box(Modifier.padding(horizontal = Gut)) {
                        Section(picksHeading, "Change", preferences)
                    }
                    val reasonMap = remember(pickReasons) {
                        pickReasons.associate { (it.track.provider + ":" + it.track.id) to it.reason }
                    }
                    when {
                        homeCards.isNotEmpty() -> {
                            val shelf = recommendationShelfState(scroll, "personal", homeCards, onVisibleRecommendations)
                            Shelf(homeCards, current, shelf, reasonMap) { track ->
                                val section = RecommendationSection("home", SmartSection.MadeForYou, picksHeading,
                                    cards = homeCards.map { RecommendationCard(it, "home") })
                                onPlayRecommendation(section, track)
                            }
                        }
                        picks.loading -> Label("Finding tracks…", modifier = Modifier.padding(horizontal = Gut))
                        else -> Box(Modifier.padding(horizontal = Gut)) {
                            Notice(picks.notice ?: "No playable picks right now.", "Retry", retryPicks)
                        }
                    }
                }
                if (!a.saved.pauseHistory && dailyMixes.isNotEmpty()) item(key = "dailyMixes") {
                    Column {
                        Box(Modifier.padding(horizontal = Gut)) { Section("Your daily mixes") }
                        LazyRow(contentPadding = PaddingValues(horizontal = Gut), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(dailyMixes, key = { it.id }) { mix ->
                                Column(
                                    Modifier.width(140.dp).pressScale(target = 0.96f) {
                                        val tracks = mix.tracks.filterNot(a.saved::isHidden)
                                        tracks.firstOrNull()?.let { first ->
                                            val section = RecommendationSection("cluster_mix", SmartSection.YourDailyMix,
                                                mix.title, cards = tracks.map { RecommendationCard(it, "cluster_mix") })
                                            onPlayRecommendation(section, first)
                                        }
                                    },
                                ) {
                                    Sleeve(mix.artwork, mix.title, Modifier.size(140.dp), shape = EdgeCover)
                                    Text(
                                        mix.title,
                                        color = p.ink,
                                        modifier = Modifier.padding(top = 8.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                    )
                                    DownloadListTool(mix.title) {
                                        a.downloadPlaylist(Playlist(mix.title, mix.tracks.filterNot(a.saved::isHidden)))
                                    }
                                    if (mix.subtitle.isNotBlank()) {
                                        Label(mix.subtitle, p.sub.copy(alpha = 0.8f), Modifier.padding(top = 1.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                if (quick.isNotEmpty()) item(key = "quick") {
                    QuickPicks(quick, current) { track ->
                        a.engine.play(Playlist("Quick picks", quick), track)
                    }
                }
                if (feed.tracks.isNotEmpty() || personal.isNotEmpty() || forYouPool.isNotEmpty()) item(key = "artistsExplore") {
                    ArtistSpotlightRow(
                        (a.saved.favourites + topPool + personal + forYouPool + feed.tracks)
                            .filterNot(a.saved::isHidden)
                            .distinctBy { it.dedupKey() },
                        onOpenArtist,
                    )
                }
                if (feed.collections.isNotEmpty()) item(key = "collections") {
                    Column {
                        Box(Modifier.padding(horizontal = Gut)) { Section("Featured playlists") }
                        LazyRow(contentPadding = PaddingValues(horizontal = Gut), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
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
                                    c.subtitle.takeIf { it.isNotBlank() && it != c.provider && it != "YouTube" && it != "Spotify" }?.let {
                                        Label(it, p.sub.copy(alpha = 0.85f), Modifier.padding(top = 1.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val isArtistPage = title != null && feed.collection?.kind == CollectionKind.Artist
                if (title == null && (feed.tracks.isNotEmpty() || feed.collections.isNotEmpty())) item {
                    Section(if (feed.source == "Device") "On device" else if (feed.query.isBlank()) "Discover" else feed.filter.label)
                }
                if (!isArtistPage) {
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
                                        collection.subtitle.takeIf {
                                            it.isNotBlank() && it != collection.provider && it != "YouTube" && it != "Spotify"
                                        }?.let { Label(it) }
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
            }
            val isArtistPage = title != null && feed.collection?.kind == CollectionKind.Artist
            val hasSaved = recent.isNotEmpty() || a.saved.favourites.isNotEmpty() || personal.isNotEmpty()
            if ((!landing || !hasSaved) && (landing || title != null || feed.query.isNotBlank() || feed.source != null) &&
                !feed.loading && feed.notice == null && feed.tracks.isEmpty() && feed.collections.isEmpty()) item {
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
            if (landing && rows.isNotEmpty()) item { Box(Modifier.padding(horizontal = Gut)) { Section("In rotation") } }
            else if (isArtistPage && rows.isNotEmpty()) item { Section("Top songs") }
            itemsIndexed(rows, key = { index, t -> if (landing) t.provider + ":" + t.id else "row:$index:${t.provider}:${t.id}" }) { idx, t ->
                Box(Modifier.then(if (motion) Modifier.animateItem(fadeInSpec = tween(160),
                    fadeOutSpec = null) else Modifier).padding(horizontal = if (landing) Gut else 0.dp)) {
                    TrackRow(
                        t,
                        t.sameAs(current),
                        { if (landing) a.engine.play(Playlist("In rotation", rows), t) else play(t) },
                        pos = segmentPos(idx, rows.size),
                    )
                }
                if (idx < rows.lastIndex) Spacer(Modifier.height(SegmentGap))
            }
            if (isArtistPage && feed.collections.isNotEmpty()) {
                item { Section("Related artists") }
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
            }
            if (landing && !feed.loading && trendingOnly.isNotEmpty()) item(key = "trendingNew") {
                Box(Modifier.padding(horizontal = Gut)) { Section("Trending & new") }
                Shelf(trendingOnly, current) { track ->
                    a.engine.play(Playlist("Trending & new", trendingOnly), track)
                }
            }
            if (landing && !feed.loading && !picks.loading && visibleMixes.isNotEmpty()) item(key = "mashupRemixes") {
                Spacer(Modifier.height(10.dp))
                MixesForYou(
                    mixes = visibleMixes,
                    current = current,
                    onPlay = { track ->
                        a.engine.play(Playlist("Mashup & Remixes", visibleMixes), track)
                    },
                )
            }
            if (!landing && feed.next.isNotEmpty()) item {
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
