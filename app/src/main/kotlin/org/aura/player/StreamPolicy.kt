package org.aura.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import org.aura.core.StreamFailure
import org.aura.core.httpFailure

private fun Throwable.httpStatus() = generateSequence(this) { it.cause }
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode

// Let Media3 resume the failed load, rather than restarting the item or the entire queue.
internal class StreamPolicy : DefaultLoadErrorHandlingPolicy(1) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorInfo): Long {
        if (loadErrorInfo.errorCount > 1) return C.TIME_UNSET
        val status = loadErrorInfo.exception.httpStatus()
        if (status != null && !httpFailure(status).retryOnce) return C.TIME_UNSET
        if (super.getRetryDelayMsFor(loadErrorInfo) == C.TIME_UNSET) return C.TIME_UNSET
        return 750L
    }
}

internal fun PlaybackException.userMessage(): String {
    httpStatus()?.let { return httpFailure(it).message }
    return when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> StreamFailure.Network.message
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "File unavailable. Check access and import it again."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The provider couldn’t serve this recording."
        else -> StreamFailure.Unsupported.message
    }
}
