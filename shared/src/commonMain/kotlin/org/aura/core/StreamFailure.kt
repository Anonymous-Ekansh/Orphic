package org.aura.core

/** Keep the current recording and position. Never resolve a failure by substituting another song. */
enum class StreamFailure(val message: String, val retryOnce: Boolean = false) {
    Denied("This provider isn’t allowing playback of this recording."),
    Missing("This recording is no longer available."),
    Busy("The provider is busy. Try again later."),
    Network("Connection interrupted. Check your network and retry.", true),
    Unsupported("This recording can’t be played on this device."),
}

fun httpFailure(status: Int): StreamFailure = when (status) {
    401, 403, 451 -> StreamFailure.Denied
    404, 410 -> StreamFailure.Missing
    429, 503 -> StreamFailure.Busy
    408, 500, 502, 504 -> StreamFailure.Network
    else -> StreamFailure.Unsupported
}
