package org.aura.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.aura.core.Track

class DeviceActions(
    val session: String? = null,
    val suggestion: String? = null,
    val matches: List<Track>? = null,
    val pending: String? = null,
    val output: () -> Unit = {},
    val cast: () -> Unit = {},
    val send: () -> Unit = {},
    val receive: () -> Unit = {},
    val accept: () -> Unit = {},
    val dismiss: () -> Unit = {},
    val remote: () -> Unit = {},
    val search: () -> Unit = {},
    val respond: (Track?) -> Unit = {},
)

@Composable
internal fun DevicesDialog(actions: DeviceActions, close: () -> Unit) {
    val p = O
    AlertDialog(
        onDismissRequest = close, containerColor = p.sheetBg, title = { Heading("Devices", 22) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Audio output", color = p.limeInk)
                TextButton(actions.output) { Text("Choose speaker or headphones", color = p.ink) }
                TextButton(actions.cast) { Text("Open Android Cast settings", color = p.ink) }
                Text("Continue on another phone", color = p.limeInk)
                Text("Transfer a queue file with song names, public catalogue IDs and your position. Local tracks stay here.", color = p.sub)
                Row {
                    TextButton(actions.send) { Text("Export queue", color = p.ink) }
                    TextButton(actions.receive) { Text("Open queue", color = p.ink) }
                }
                Text("Browser remote", color = p.limeInk)
                if (actions.session == null) {
                    Text("Use only on trusted private Wi-Fi. The connection is unencrypted. Anyone with the code can control playback and suggest songs for 15 minutes while Orphic is open.", color = p.sub)
                    TextButton(actions.remote) { Text("Start remote", color = p.ink) }
                } else {
                    Text("Open this address in a browser on the same Wi-Fi.", color = p.sub)
                    Text(actions.session, color = p.ink)
                    TextButton(actions.remote) { Text("End session", color = p.limeInk) }
                }
            }
        },
        confirmButton = { TextButton(close) { Text("Done", color = p.limeInk) } },
    )
}

@Composable
internal fun DeviceRequest(actions: DeviceActions) {
    val p = O
    if (actions.pending != null) {
        AlertDialog(onDismissRequest = actions.dismiss, containerColor = p.sheetBg,
            title = { Heading("Replace current queue?", 21) },
            text = { Text(actions.pending, color = p.ink) },
            confirmButton = { TextButton(actions.accept) { Text("Resume", color = p.limeInk) } },
            dismissButton = { TextButton(actions.dismiss) { Text("Cancel", color = p.ink) } })
    } else if (actions.suggestion != null) {
        AlertDialog(onDismissRequest = { actions.respond(null) }, containerColor = p.sheetBg,
            title = { Heading("Song request", 21) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(actions.suggestion, color = p.ink)
                    if (actions.matches == null) Text("Search online and choose a recording to add?", color = p.sub)
                    else if (actions.matches.isEmpty()) Text("No playable matches found.", color = p.sub)
                    actions.matches?.forEach { song ->
                        TextButton({ actions.respond(song) }) { Text("Add · ${song.title} — ${song.artist.name}", color = p.limeInk) }
                    }
                }
            },
            confirmButton = { if (actions.matches == null) TextButton(actions.search) { Text("Search", color = p.limeInk) } },
            dismissButton = { TextButton({ actions.respond(null) }) { Text("Dismiss", color = p.ink) } })
    }
}
