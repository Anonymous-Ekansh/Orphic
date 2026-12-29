package org.aura.core

import android.content.Context

/** Active-listener telemetry is disabled; profiles remain local on device. */
class FirebaseListeners(@Suppress("UNUSED_PARAMETER") context: Context) {
    val available get() = false

    @Suppress("UNUSED_PARAMETER")
    suspend fun opened(profile: ListenerProfile, version: String) {
        // Deliberate no-op: no unsolicited listener reporting or Firebase writes.
    }
}
