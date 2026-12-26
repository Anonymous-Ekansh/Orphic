package org.aura.player

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.aura.core.*
import org.aura.ui.Aura
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class MainActivity : ComponentActivity() {
    private val model by viewModels<MusicModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val picker = rememberLauncherForActivityResult(OpenMultipleDocuments(), model::add)
            val playback by model.engine.state.collectAsStateWithLifecycle()
            val feed by model.feed.collectAsStateWithLifecycle()
            val library by model.library.collectAsStateWithLifecycle()
            val message by model.message.collectAsStateWithLifecycle()
            var expanded by remember { mutableStateOf(false) }
            BackHandler(expanded) { expanded = false }
            Aura(feed, model.sources, model::selectSource, model::search, model::moreResults, library, playback, model.engine, expanded, { expanded = it },
                { picker.launch(arrayOf("audio/*")) }, model::forget, model::more,
                message, { model.message.value = null })
        }
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
    }
}

class MusicModel(app: Application) : AndroidViewModel(app), KoinComponent {
    private val local by inject<LocalAudio>()
    private val catalogue by inject<Catalogue>()
    val sources = catalogue.providers.map { it.name }
    val engine = AndroidEngine(app, viewModelScope, catalogue.providers)
    val feed = MutableStateFlow(Feed(loading = true))
    private var searching: Job? = null
    val library = MutableStateFlow(Page(emptyList()))
    val message = MutableStateFlow<String?>(null)
    private var loading: Job? = null

    init { search("") }

    fun search(query: String) = find(query, null)

    fun selectSource(source: String?) = find(feed.value.query, null, source)

    fun moreResults() {
        val current = feed.value
        if (!current.loading && current.next.isNotEmpty()) find(current.query, current)
    }

    private fun find(query: String, previous: Feed?, source: String? = feed.value.source) {
        searching?.cancel()
        feed.value = (previous ?: Feed(query, source = source)).copy(loading = true)
        searching = viewModelScope.launch {
            if (query.isNotBlank() && previous == null) delay(450)
            feed.value = withContext(Dispatchers.IO) {
                catalogue.load(query, previous, source) { partial ->
                    withContext(Dispatchers.Main.immediate) { feed.value = partial }
                }
            }
        }
    }

    fun refresh() {
        load(0)
        if (feed.value.query.isNotBlank() || feed.value.source == local.library.name) search(feed.value.query)
    }
    fun more() { library.value.next?.let(::load) }

    private fun load(offset: Int) {
        loading?.cancel()
        loading = viewModelScope.launch {
            val page = withContext(Dispatchers.IO) { local.library.browse("", offset) }
            library.value = if (offset == 0) page else page.copy(tracks = library.value.tracks + page.tracks)
        }
    }

    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val failed = withContext(Dispatchers.IO) { uris.count { !local.add(it) } }
            if (failed > 0) message.value = "Couldn’t import $failed audio file(s). Check format and file access."
            refresh()
        }
    }

    fun forget(track: Track) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { local.forget(track.id) }
            refresh()
        }
    }

    override fun onCleared() = engine.close()
}
