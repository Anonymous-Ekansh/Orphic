package org.aura.core

import kotlin.coroutines.cancellation.CancellationException

/** Keep the current recording and position. Never resolve a failure by substituting another song. */
enum class StreamFailure(val message: String, val retryOnce: Boolean = false) {
    Denied("This recording isn’t allowed to play here."),
    Missing("This recording is no longer available."),
    NoAudio("This recording has no playable audio stream."),
    NoMatch("No matching recording was found for this track."),
    Busy("The provider is busy. Try again shortly."),
    Network("Connection interrupted. Check your network and retry.", true),
    Timeout("The provider took too long to respond. Check your network and retry.", true),
    SignIn("The provider requires sign-in for this request."),
    Unsupported("This recording can’t be played on this device."),
}

/** A provider failure that should be shown with its specific reason, not a generic message. */
class ProviderFailureException(
    val failure: StreamFailure,
    message: String = failure.message,
    val httpStatus: Int? = null,
) : Exception(message)

fun httpFailure(status: Int): StreamFailure = when (status) {
    401, 403, 451 -> StreamFailure.Denied
    404, 410 -> StreamFailure.Missing
    400, 429, 503 -> StreamFailure.Busy
    408, 504 -> StreamFailure.Timeout
    500, 502 -> StreamFailure.Network
    else -> StreamFailure.Unsupported
}

/** Classify extraction/network errors by what actually went wrong. */
fun classifyFailure(error: Throwable): StreamFailure {
    generateSequence(error) { it.cause }.filterIsInstance<ProviderFailureException>().firstOrNull()?.let { return it.failure }
    val messages = generateSequence(error) { it.cause }.mapNotNull { it.message }.toList()
    val text = messages.joinToString(" ").lowercase()
    val types = generateSequence(error) { it.cause }.map { it::class.simpleName.orEmpty() }.toList()
    return when {
        types.any { it.contains("ReCaptcha") } -> StreamFailure.SignIn
        Regex("(not a bot|confirm you.re not|bot check|unusual traffic|automated|not a robot|verify you.re human)").containsMatchIn(text) ->
            StreamFailure.Busy
        Regex("(login required|sign in|please log in)").containsMatchIn(text) ->
            StreamFailure.SignIn
        types.any { it.contains("Timeout") || it.contains("InterruptedIO") } ||
            Regex("(timed out|timeout|took too long)").containsMatchIn(text) -> StreamFailure.Timeout
        Regex("(age.restrict|age.gate|inappropriate for some users|restricted)").containsMatchIn(text) ->
            StreamFailure.Denied
        Regex("(unavailable|no longer available|has been removed|private video|does not exist|content not available|copyright)").containsMatchIn(text) ->
            StreamFailure.Missing
        Regex("(429|too many requests|rate limit|throttl|quota exceeded)").containsMatchIn(text) ->
            StreamFailure.Busy
        Regex("(status 401|status 403|status 451|forbidden|access denied|not allowed)").containsMatchIn(text) ->
            StreamFailure.Denied
        Regex("(unable to resolve host|failed to connect|connection|network|socket|broken pipe|unknown host|ssl|reset by peer|offline)").containsMatchIn(text) ->
            StreamFailure.Network
        // Unknown extraction failures are technical, never an explicit provider restriction.
        else -> StreamFailure.Busy
    }
}
