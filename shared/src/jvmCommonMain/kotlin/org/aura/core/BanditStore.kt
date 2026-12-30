package org.aura.core

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Atomic persistence for the local Thompson Sampling bandit state (`filesDir/bandit_state.json`).
 * Stored in `filesDir` so OS cache eviction never wipes learned exploration preferences,
 * while remaining completely separate from `listening.json` backups and containing zero secrets.
 */
class BanditStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): BanditState {
        if (!file.exists()) return BanditState()
        return try {
            val state = json.decodeFromString(BanditState.serializer(), file.readText())
            if (state.version != 1) BanditState() else state
        } catch (_: Exception) {
            runCatching { file.delete() }
            BanditState()
        }
    }

    fun save(state: BanditState) {
        runCatching {
            writeAtomicText(file, json.encodeToString(BanditState.serializer(), state))
        }
    }

    fun clear() {
        runCatching { file.delete() }
    }
}
