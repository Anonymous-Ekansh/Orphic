package org.aura.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import org.aura.core.ProviderFailureException
import org.aura.core.StreamFailure
import org.aura.core.httpFailure
import java.io.IOException

/** A changed format needs a new extractor and a time-based seek, never the old byte offset. */
internal class RenditionChanged : IOException("Stream format changed")

internal fun Throwable.changedRendition() = generateSequence(this) { it.cause }.any { it is RenditionChanged }

internal class StreamException(val failure: StreamFailure) : IOException(failure.message)

internal data class FailedHttpInfo(val status: Int, val urlExpired: Boolean)

@OptIn(UnstableApi::class)
internal fun Throwable.httpStatus(): Int? = generateSequence(this) { it.cause }
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

@OptIn(UnstableApi::class)
internal fun Throwable.failedHttpInfo(nowMs: Long): FailedHttpInfo? {
    val err = generateSequence(this) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull() ?: return null
    val expireSec = err.dataSpec.uri.getQueryParameter("expire")?.toLongOrNull()
    val expired = expireSec != null && expireSec > 0 && expireSec <= nowMs / 1000L
    return FailedHttpInfo(err.responseCode, expired)
}

internal fun Throwable.providerFailure(): StreamFailure? = generateSequence(this) { it.cause }
    .filterIsInstance<StreamException>().firstOrNull()?.failure
    ?: generateSequence(this) { it.cause }
        .filterIsInstance<ProviderFailureException>().firstOrNull()?.failure

// Let Media3 resume the failed load once for transient errors, rather than restarting the item or queue.
@OptIn(UnstableApi::class)
internal class StreamPolicy : DefaultLoadErrorHandlingPolicy(1) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        if (loadErrorInfo.errorCount > 1 || loadErrorInfo.exception.changedRendition()) return C.TIME_UNSET
        val status = loadErrorInfo.exception.httpStatus()
        if (status != null && !httpFailure(status).retryOnce) return C.TIME_UNSET
        if (loadErrorInfo.exception.providerFailure()?.retryOnce == false) return C.TIME_UNSET
        if (super.getRetryDelayMsFor(loadErrorInfo) == C.TIME_UNSET) return C.TIME_UNSET
        return 750L
    }
}

internal fun PlaybackException.userMessage(): String {
    providerFailure()?.let { return it.message }
    httpStatus()?.let { return httpFailure(it).message }
    return when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> StreamFailure.Network.message
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "File unavailable. Check access and import it again."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The stream could not be loaded. Retry or pick another result."
        else -> "Couldn’t play this track. Check your connection and retry."
    }
}
