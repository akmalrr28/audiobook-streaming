package com.example.audiobookstreamer.data.webdav

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client configuration with HTTP/1.1 and persistent connection pooling
 * sized for parallel bounded Range prefetching plus Library/Settings traffic.
 */
object WebDavNetworkPool {
    // Keep idle HTTP/1.1 sockets shorter than typical home Wi-Fi NAT / CDN timeouts (~60s)
    // so resuming after a pause never writes onto a half-open zombie TCP socket.
    private val connectionPool = ConnectionPool(8, 45, TimeUnit.SECONDS)

    private val dispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 8
    }

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Releases idle sockets and shuts down OkHttp's non-daemon dispatcher threads cleanly
     * during Desktop JVM shutdown so the process exits immediately without hanging.
     */
    fun shutdown() {
        runCatching { dispatcher.cancelAll() }
        runCatching { connectionPool.evictAll() }
        runCatching { dispatcher.executorService.shutdownNow() }
    }
}
