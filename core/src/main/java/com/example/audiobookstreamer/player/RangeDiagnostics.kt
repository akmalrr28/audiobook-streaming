package com.example.audiobookstreamer.player

import com.example.audiobookstreamer.core.CoreLogger
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.atomic.AtomicInteger

/**
 * Safe HTTP range diagnostics captured from OkHttp traffic without logging credentials.
 */
data class RangeDiagnostics(
    val requestCount: Int = 0,
    val lastHttpCode: Int? = null,
    val lastRequestRange: String? = null,
    val lastContentRange: String? = null,
    val acceptRanges: String? = null,
    val protocol: String? = null,
    val hasSeen206: Boolean = false
) {
    val isRangeSupported: Boolean
        get() = hasSeen206 || lastHttpCode == 206 || acceptRanges.equals("bytes", ignoreCase = true)
}

/**
 * Observes HTTP status codes and Range/Content-Range headers to verify partial-content streaming.
 * Never reads or logs Authorization headers or passwords.
 */
class RangeTrackingInterceptor(
    private val onDiagnosticsUpdated: (RangeDiagnostics) -> Unit
) : Interceptor {
    private val counter = AtomicInteger(0)
    @Volatile
    private var seen206 = false

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val requestRange = request.header("Range")
        val response = chain.proceed(request)

        if (response.code == 206) {
            seen206 = true
        }
        val diagnostics = RangeDiagnostics(
            requestCount = counter.incrementAndGet(),
            lastHttpCode = response.code,
            lastRequestRange = requestRange,
            lastContentRange = response.header("Content-Range"),
            acceptRanges = response.header("Accept-Ranges"),
            protocol = response.protocol.toString(),
            hasSeen206 = seen206
        )
        onDiagnosticsUpdated(diagnostics)

        CoreLogger.i(
            TAG,
            "#${diagnostics.requestCount} HTTP ${request.method} (${diagnostics.protocol}) ${request.url.encodedPath} -> ${response.code} " +
                "(Range=${requestRange ?: "none"}, Content-Range=${diagnostics.lastContentRange ?: "none"}, " +
                "Accept-Ranges=${diagnostics.acceptRanges ?: "none"}, Content-Length=${response.header("Content-Length") ?: "unknown"})"
        )
        return response
    }

    private companion object {
        const val TAG = "WebDavRange"
    }
}
