package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.util.concurrent.atomic.AtomicLong

/**
 * Snapshot of live network transfer throughput and bytes downloaded for the current stream.
 */
data class TransferStats(
    val bytesPerSecond: Long = 0L,
    val totalBytesDownloaded: Long = 0L
)

/**
 * Tracks network transfer throughput from [OkHttpDataSource] without blocking I/O threads.
 */
@OptIn(UnstableApi::class)
class NetworkTransferTracker(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onStatsUpdated: (TransferStats) -> Unit
) : TransferListener {

    private val totalBytes = AtomicLong(0L)
    private var windowStartMs = 0L
    private var windowBytes = 0L
    private var lastByteMs = 0L
    private var lastEmitMs = 0L
    private var lastSpeedBytesPerSec = 0L

    fun reset() {
        totalBytes.set(0L)
        synchronized(this) {
            windowStartMs = 0L
            windowBytes = 0L
            lastByteMs = 0L
            lastEmitMs = 0L
            lastSpeedBytesPerSec = 0L
        }
        onStatsUpdated(TransferStats())
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        recordTransferStart()
    }

    override fun onBytesTransferred(
        source: DataSource,
        dataSpec: DataSpec,
        isNetwork: Boolean,
        bytesTransferred: Int
    ) {
        if (!isNetwork || bytesTransferred <= 0) return
        recordBytesTransferred(bytesTransferred)
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        recordTransferEnd()
    }

    internal fun recordTransferStart() {
        val now = clockMs()
        synchronized(this) {
            // Reset the sampling window on each new network transfer so multi-second server TTFB
            // gaps between bounded Range requests don't artificially drag down active throughput.
            windowStartMs = now
            windowBytes = 0L
            lastByteMs = now
            if (lastEmitMs == 0L) {
                lastEmitMs = now
            }
        }
    }

    internal fun recordBytesTransferred(bytesTransferred: Int) {
        if (bytesTransferred <= 0) return
        val newTotal = totalBytes.addAndGet(bytesTransferred.toLong())
        val now = clockMs()
        var emitStats: TransferStats? = null

        synchronized(this) {
            if (windowStartMs == 0L || (lastByteMs > 0L && now - lastByteMs > IDLE_GAP_RESET_MS)) {
                windowStartMs = now
                windowBytes = 0L
            }
            lastByteMs = now
            windowBytes += bytesTransferred
            val windowElapsed = now - windowStartMs
            val sinceEmit = now - lastEmitMs
            if (windowElapsed >= SAMPLE_WINDOW_MS) {
                lastSpeedBytesPerSec = (windowBytes * 1000L) / windowElapsed.coerceAtLeast(1L)
                windowStartMs = now
                windowBytes = 0L
                lastEmitMs = now
                emitStats = TransferStats(lastSpeedBytesPerSec, newTotal)
            } else if (sinceEmit >= EMIT_INTERVAL_MS) {
                val instantSpeed = if (windowElapsed > 100L) {
                    (windowBytes * 1000L) / windowElapsed
                } else {
                    lastSpeedBytesPerSec
                }
                lastEmitMs = now
                emitStats = TransferStats(instantSpeed, newTotal)
            }
        }
        emitStats?.let(onStatsUpdated)
    }

    internal fun recordTransferEnd() {
        val total = totalBytes.get()
        val now = clockMs()
        val speed = synchronized(this) {
            val elapsed = now - windowStartMs
            if (windowBytes > 0L && elapsed >= 50L) {
                lastSpeedBytesPerSec = (windowBytes * 1000L) / elapsed
            }
            lastSpeedBytesPerSec
        }
        onStatsUpdated(TransferStats(speed, total))
    }

    private companion object {
        const val SAMPLE_WINDOW_MS = 1_000L
        const val EMIT_INTERVAL_MS = 400L
        const val IDLE_GAP_RESET_MS = 1_500L
    }
}
