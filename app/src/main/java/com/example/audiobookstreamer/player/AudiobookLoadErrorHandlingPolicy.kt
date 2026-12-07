package com.example.audiobookstreamer.player

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Exponential-backoff retry policy for transient network failures while failing fast
 * on permanent HTTP errors (401/403/404).
 */
@OptIn(UnstableApi::class)
class AudiobookLoadErrorHandlingPolicy(
    private val onTransientError: (attempt: Int, delayMs: Long) -> Unit
) : DefaultLoadErrorHandlingPolicy() {

    override fun getMinimumLoadableRetryCount(dataType: Int): Int {
        return RetryBackoffPolicy.MAX_RETRY_COUNT
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val permanent = isPermanentError(loadErrorInfo.exception)
        val delayMs = RetryBackoffPolicy.calculateRetryDelayMs(
            errorCount = loadErrorInfo.errorCount,
            isPermanentError = permanent
        )
        if (delayMs != C.TIME_UNSET) {
            val rootCause = generateSequence<Throwable>(loadErrorInfo.exception) { it.cause }.last()
            Log.w(
                TAG,
                "Transient load error (attempt=${loadErrorInfo.errorCount}, " +
                    "type=${loadErrorInfo.exception.javaClass.simpleName}, " +
                    "cause=${rootCause.javaClass.simpleName}: ${rootCause.message}); " +
                    "retrying in ${delayMs}ms"
            )
            onTransientError(loadErrorInfo.errorCount, delayMs)
        }
        return delayMs
    }

    companion object {
        private const val TAG = "AudiobookRetry"

        fun isPermanentHttpStatus(code: Int): Boolean {
            return code in setOf(401, 403, 404, 410)
        }

        fun isPermanentError(error: Throwable?): Boolean {
            var current: Throwable? = error
            while (current != null) {
                if (current is HttpDataSource.InvalidResponseCodeException) {
                    if (isPermanentHttpStatus(current.responseCode)) {
                        return true
                    }
                }
                if (current is HttpDataSource.CleartextNotPermittedException ||
                    current is FileNotFoundException
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }
    }
}
