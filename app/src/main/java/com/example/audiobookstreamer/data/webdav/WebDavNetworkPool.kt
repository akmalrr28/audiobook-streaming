package com.example.audiobookstreamer.data.webdav

import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client configuration with HTTP/1.1 and persistent connection pooling
 * to avoid HTTP/2 single-stream throttling and repeated TLS handshakes on high-RTT WebDAV hosts.
 */
object WebDavNetworkPool {
    private val connectionPool = ConnectionPool(5, 5, TimeUnit.MINUTES)

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .protocols(listOf(Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
