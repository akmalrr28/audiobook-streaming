package com.example.audiobookstreamer.player.lazymp4

import okhttp3.Call
import okhttp3.Request

/**
 * Per-load cancellation token binding an in-flight OkHttp [Call] to a [Loader.Loadable].
 *
 * Calling [cancel] from ExoPlayer's playback thread safely aborts a blocked socket `open()` or
 * `read()` on the loader thread without touching `CacheDataSource` cross-thread.
 */
class CallCancellationToken {
    private val lock = Any()

    @Volatile
    var isCanceled: Boolean = false
        private set

    private var activeCall: Call? = null

    fun attach(call: Call) {
        val shouldCancel = synchronized(lock) {
            activeCall = call
            isCanceled
        }
        if (shouldCancel) {
            call.cancel()
        }
    }

    fun cancel() {
        val callToCancel = synchronized(lock) {
            isCanceled = true
            activeCall
        }
        callToCancel?.cancel()
    }

    fun clearActiveCall() {
        synchronized(lock) {
            activeCall = null
        }
    }
}

/**
 * [Call.Factory] decorator that binds every OkHttp [Call] created on a loader thread to the
 * thread's active [CallCancellationToken], enabling immediate (<5 ms) socket cancellation on
 * seek or pause-rewind instead of waiting for `readTimeout`.
 */
class CancellableCallFactory(
    private val delegate: Call.Factory
) : Call.Factory {

    private val currentToken = ThreadLocal<CallCancellationToken?>()

    fun <T> withToken(token: CallCancellationToken, block: () -> T): T {
        val previous = currentToken.get()
        currentToken.set(token)
        return try {
            block()
        } finally {
            token.clearActiveCall()
            if (previous != null) {
                currentToken.set(previous)
            } else {
                currentToken.remove()
            }
        }
    }

    override fun newCall(request: Request): Call {
        val call = delegate.newCall(request)
        currentToken.get()?.attach(call)
        return call
    }
}
