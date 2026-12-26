package org.aura.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import org.aura.core.*

@Composable
internal fun Discover(feed: Feed, sources: List<String>, selectSource: (String?) -> Unit,
                      selectFilter: (SearchFilter) -> Unit,
                      search: (String) -> Unit, more: () -> Unit,
                      openCollection: (MusicCollection) -> Unit, closeCollection: () -> Unit,
                      state: Playback, engine: AudioEngine) {
    val focus = LocalFocusManager.current
    val scroll = rememberLazyListState()
    LaunchedEffect(feed.query, feed.source, feed.filter) { scroll.scrollToItem(0) }
    val playlist = Playlist("Discover", feed.tracks)
    fun play(track: Track) {
        focus.clearFocus()
        engine.play(playlist, track)
    }
    LazyColumn(state = scroll, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(26.dp)) {
                    listOf(.28f, .64f, 1f, .64f, .28f).forEachIndexed { i, h ->
                        drawLine(Violet, center.copy(x = size.width * (.1f + .2f*i), y = center.y*(1-h)),
                            center.copy(x = size.width * (.1f + .2f*i), y = center.y*(1+h)), size.width*.11f,
                            androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
                Heading("Aura", 30, Modifier.padding(start = 10.dp))
            }
            OutlinedTextField(feed.query, search, Modifier.fillMaxWidth().padding(vertical = 16.dp),
                singleLine = true, shape = RoundedCornerShape(18.dp),
                placeholder = { Text("Search songs, albums and artists", color = Sub) },
                leadingIcon = { Symbol(Glyph.Search, "Search", Sub) },
                trailingIcon = {
                    if (feed.query.isNotEmpty()) IconButton({ search(""); focus.clearFocus() }) {
                        Symbol(Glyph.Remove, "Clear search", Sub)
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = Panel, focusedContainerColor = Panel, unfocusedBorderColor = Color.Transparent
                ))
            if (feed.source != "Device") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(SearchFilter.entries) { filter ->
                        FilterChip(selected = feed.filter == filter, onClick = {
                            focus.clearFocus()
                            selectFilter(filter)
                        }, label = { Text(filter.label) }, shape = CircleShape)
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf(null) + sources) { name ->
                    FilterChip(selected = feed.source == name, onClick = { selectSource(name) },
                        label = { Text(name ?: "Top") }, shape = CircleShape)
                }
            }
            val online = when (feed.source) {
                null -> "YouTube and Spotify"
                "Device" -> null
                else -> feed.source
            }
            Text(online?.let { "Search terms go to $it." } ?: "Search stays on this device.",
                Modifier.padding(bottom = 12.dp), color = Sub, fontSize = 12.sp)
            if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            feed.notice?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), color = Sub, fontSize = 14.sp)
                    TextButton({ search(feed.query) }) { Text("Retry") }
                }
            }
        }
        if (feed.query.isBlank() && feed.heading == null && feed.filter == SearchFilter.Songs) {
            val feature = feed.tracks.firstOrNull { it.availability == Availability.Stream }
            if (feature != null) item { Spotlight(feature) { play(feature) } }
            if (feed.source != "Device") item {
                Heading("Try a search", 21, Modifier.padding(top = 20.dp, bottom = 6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val suggestions = listOf(
                        "Hindi hits", "English hits", "Bollywood", "Punjabi",
                        "Pop", "Lo-fi", "Arijit Singh", "Ed Sheeran",
                    )
                    items(suggestions) { name ->
                        SuggestionChip(onClick = { search(name) }, label = { Text(name) }, shape = CircleShape)
                    }
                }
            }
        }
        val heading = feed.heading
        if (heading != null) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ closeCollection() }) { Text("← Back") }
                    Column(Modifier.weight(1f)) {
                        Heading(heading, 24)
                        val source = feed.source.orEmpty()
                        val count = if (feed.tracks.isNotEmpty()) "${feed.tracks.size}${if (feed.next.isNotEmpty()) "+" else ""} songs" else ""
                        Label(listOf(count, source).filter(String::isNotBlank).joinToString(" · "), Sub)
                    }
                    if (feed.tracks.isNotEmpty()) TextButton({
                        engine.play(Playlist(heading, feed.tracks), feed.tracks.first())
                    }) { Text("Play all") }
                }
            }
        } else item {
            Heading(when {
                feed.query.isBlank() && feed.filter == SearchFilter.Songs -> "Discover"
                feed.query.isBlank() -> feed.filter.label
                else -> "Search results"
            }, 24, Modifier.padding(top = 18.dp, bottom = 4.dp))
            val detail = when {
                feed.query.isBlank() && feed.filter == SearchFilter.Songs -> "Popular music on YouTube and Spotify"
                feed.query.isBlank() -> "Type a name to search ${feed.filter.label.lowercase()}."
                feed.source == null -> "YouTube Music, Spotify and your device"
                feed.source == "Device" -> "Your imported audio"
                else -> "Songs from ${feed.source}"
            }
            Text(detail, fontSize = 13.sp, color = Sub, lineHeight = 18.sp)
            if (feed.tracks.isEmpty() && feed.collections.isEmpty() && !feed.loading && feed.notice == null) {
                Text(
                    if (feed.query.isBlank()) "Search for a song, album or artist."
                    else "No matches. Try another title or artist.",
                    Modifier.padding(vertical = 24.dp),
                )
            }
        }
        items(feed.collections, key = { "c:" + it.provider + ":" + it.url }) { item ->
            CollectionRow(item) {
                focus.clearFocus()
                openCollection(item)
            }
        }
        items(feed.tracks, key = { it.provider + ":" + it.id }) { track ->
            TrackRow(track, state.current?.id == track.id && state.current?.provider == track.provider,
                { play(track) }) {
                if (track.availability != Availability.MetadataOnly) {
                    IconButton({ engine.append(track) }) { Symbol(Glyph.Add, "Add to queue", Sub) }
                }
            }
        }
        if (feed.next.isNotEmpty()) item {
            TextButton(more, enabled = !feed.loading) { Text("Load more") }
        }
    }
}

@Composable
private fun CollectionRow(item: MusicCollection, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(12.dp))) {
            Artwork(item.title, Modifier.fillMaxSize())
            item.artwork?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, color = Ink, maxLines = 1, fontWeight = FontWeight.SemiBold,
                overflow = TextOverflow.Ellipsis, fontSize = 15.sp)
            val count = if (item.trackCount > 0) " · ${item.trackCount} songs" else ""
            val subtitle = listOf(item.kind.label, item.subtitle).filter(String::isNotBlank).joinToString(" · ")
            Text(subtitle + count, color = Sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Spotlight(track: Track, play: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClick = play)) {
        Cover(track, Modifier.matchParentSize(), 24.dp)
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(
            listOf(Color(0xe3100e20), Color(0x48100e20)))).padding(20.dp)) {
            Label("IN FOCUS   /   ${track.provider.uppercase()}", Ink)
            Spacer(Modifier.height(36.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Heading(track.title, 23)
                    Text(track.artist.name.substringBefore(" · "), color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(48.dp).background(Ink, CircleShape), contentAlignment = Alignment.Center) {
                    Symbol(Glyph.Play, "Play featured track", Night)
                }
            }
        }
    }
}
