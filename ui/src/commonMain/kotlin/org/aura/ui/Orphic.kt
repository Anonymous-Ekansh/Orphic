package org.aura.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import org.aura.core.*
import kotlin.random.Random

private enum class Tab(val icon: Glyph) { Home(Glyph.Home), Search(Glyph.Search), Library(Glyph.Library), Queue(Glyph.Queue) }

internal class Actions(
    val saved: Listening,
    val change: ((Listening) -> Listening) -> Unit,
    val engine: AudioEngine,
    val options: (Track, String?) -> Unit,
)

internal val LocalActions = staticCompositionLocalOf<Actions> { error("No player") }

@Composable
private fun Snow() {
    val points = remember { Random(76).let { r -> List(120) { FloatArray(4) { r.nextFloat() } } } }
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        var total = 0f
        while (true) {
            delay(64)
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceIn(0f, 0.2f)
            last = now
            total += dt
            seconds.floatValue = total
        }
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val time = seconds.floatValue
        val count = (size.width * size.height / density / density / 3800).toInt().coerceIn(18, points.size)
        for (i in 0 until count) {
            val (x, y, s, d) = points[i]
            val w = if (d < 0.72f) 1.dp.toPx() else 2.dp.toPx()
            val pos = Offset(
                (x * size.width + time * density * (1.8f + s)) % size.width,
                (y * size.height + time * density * (4.5f + 9f * s)) % size.height,
            )
            drawRect(Ink.copy(alpha = 0.08f + 0.26f * d), pos, Size(w, w))
        }
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
fun Orphic(
    listening: Listening, change: ((Listening) -> Listening) -> Unit, motionAllowed: Boolean, home: () -> Unit, retry: () -> Unit,
    feed: Feed, sources: List<String>, selectSource: (String?) -> Unit, selectFilter: (SearchFilter) -> Unit,
    search: (String) -> Unit, moreResults: () -> Unit, openCollection: (MusicCollection) -> Unit, closeCollection: () -> Unit,
    library: Page, state: Playback, engine: AudioEngine, add: () -> Unit, forget: (Track) -> Unit, more: () -> Unit,
    lyrics: Lyrics?, lyricsLoading: Boolean, related: List<Track>, message: String?, dismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var options by remember { mutableStateOf<Track?>(null) }
    var origin by remember { mutableStateOf<String?>(null) }
    val screens = rememberSaveableStateHolder()
    val focus = LocalFocusManager.current
    val ime = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val actions = remember(listening, engine) {
        Actions(listening, change, engine) { track, from -> origin = from; options = track }
    }
    fun navigate(target: Tab) {
        focus.clearFocus()
        expanded = false
        settings = false
        if (target == Tab.Home && (feed.heading != null || feed.query.isNotEmpty() || feed.source != null ||
                feed.filter != SearchFilter.Songs)
        ) home()
        tab = target
    }
    val full = expanded && state.current != null
    BackHandler(full || settings || feed.heading != null || tab != Tab.Home) {
        when {
            full -> expanded = false
            settings -> settings = false
            feed.heading != null && (tab == Tab.Home || tab == Tab.Search) -> closeCollection()
            else -> navigate(Tab.Home)
        }
    }
    Theme {
        CompositionLocalProvider(LocalActions provides actions, LocalContentColor provides Ink) {
            Box(Modifier.fillMaxSize().background(Night)) {
                if (listening.snow && motionAllowed) Snow()
                Column(Modifier.safeDrawingPadding().imePadding().widthIn(max = 760.dp).fillMaxSize().align(Alignment.TopCenter)) {
                    AnimatedContent(
                        targetState = full,
                        transitionSpec = {
                            if (motionAllowed) fadeIn(tween(180)) togetherWith fadeOut(tween(140))
                            else fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        },
                        label = "playerShell",
                    ) { isFull ->
                        if (isFull) {
                            NowPlaying(state, engine, { expanded = false }, { navigate(Tab.Queue) }, lyrics, lyricsLoading, related)
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) {
                                    if (settings) Settings(motionAllowed) { settings = false }
                                    else screens.SaveableStateProvider(tab.name) {
                                        when (tab) {
                                            Tab.Home, Tab.Search -> Discover(
                                                tab == Tab.Home, feed, sources, selectSource, selectFilter,
                                                search, moreResults, openCollection, closeCollection,
                                                state.current, { settings = true }, retry,
                                            )
                                            Tab.Library -> Library(library, state, add, more)
                                            Tab.Queue -> Queue(state, engine)
                                        }
                                    }
                                }
                                if (!ime) {
                                    val notice = message ?: state.error
                                    if (notice != null) Notice(
                                        notice,
                                        if (message != null) "OK" else "Retry",
                                        if (message != null) dismiss else engine::toggle,
                                    )
                                    MiniPlayer(state, engine) { expanded = true }
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                                    Row(Modifier.fillMaxWidth().background(Night).padding(top = 2.dp, bottom = 6.dp)) {
                                        Tab.entries.forEach { item ->
                                            val selected = !settings && tab == item
                                            val color = if (selected) Lime else Sub
                                            Column(
                                                Modifier
                                                    .weight(1f)
                                                    .selectable(selected, role = Role.Tab) { navigate(item) }
                                                    .padding(top = 4.dp, bottom = 4.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                            ) {
                                                Box(
                                                    Modifier
                                                        .width(18.dp)
                                                        .height(2.dp)
                                                        .background(if (selected) Lime else Color.Transparent)
                                                )
                                                Spacer(Modifier.height(5.dp))
                                                Symbol(item.icon, tint = color, size = 21.dp)
                                                Text(
                                                    item.name,
                                                    color = color,
                                                    fontSize = 11.sp,
                                                    lineHeight = 15.sp,
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                    modifier = Modifier.padding(top = 3.dp),
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                options?.let { TrackOptions(it, origin, state, forget) { options = null } }
            }
        }
    }
}
