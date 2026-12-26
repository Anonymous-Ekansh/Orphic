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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aura.core.*

@Composable
internal fun Discover(feed: Feed, search: (String) -> Unit, more: () -> Unit,
                      state: Playback, engine: AudioEngine) {
    val focus = LocalFocusManager.current
    val links = LocalUriHandler.current
    val scroll = rememberLazyListState()
    LaunchedEffect(feed.query) { scroll.scrollToItem(0) }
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
                placeholder = { Text("Search music and artists", color = Sub) },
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
            if (feed.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            feed.notice?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, Modifier.weight(1f), color = Sub, fontSize = 14.sp)
                    TextButton({ search(feed.query) }) { Text("Retry") }
                }
            }
        }
        if (feed.query.isBlank()) {
            val feature = feed.tracks.firstOrNull { it.availability == Availability.Stream }
            if (feature != null) item { Spotlight(feature) { play(feature) } }
            item {
                Heading("Explore composers", 21, Modifier.padding(top = 20.dp, bottom = 6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Bach", "Mozart", "Beethoven", "Schubert", "Brahms", "Grieg")) { name ->
                        SuggestionChip(onClick = { search(name) }, label = { Text(name) }, shape = CircleShape)
                    }
                }
            }
        }
        item {
            Heading(if (feed.query.isBlank()) "Discover" else "Search results", 24,
                Modifier.padding(top = 18.dp, bottom = 4.dp))
            Text("Musopen classical recordings on Internet Archive and your imported audio.",
                fontSize = 13.sp, color = Sub, lineHeight = 18.sp)
            Text("Musopen   ·   Public Domain Mark 1.0   ↗", color = Violet, fontSize = 13.sp,
                modifier = Modifier.clickable {
                    links.openUri("https://archive.org/details/MusopenCollectionAsFlac")
                }.padding(vertical = 8.dp))
            if (feed.tracks.isEmpty() && !feed.loading && feed.notice == null) {
                Text("No matches in these collections. Try another title or artist.", Modifier.padding(vertical = 24.dp))
            }
        }
        items(feed.tracks, key = { it.provider + ":" + it.id }) { track ->
            TrackRow(track, state.current?.id == track.id, { play(track) }) {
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
private fun Spotlight(track: Track, play: () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).clickable(onClick = play)) {
        Artwork(track.title, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(
            listOf(Color(0xe3100e20), Color(0x48100e20)))).padding(20.dp)) {
            Label("IN FOCUS   /   MUSOPEN", Ink)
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
