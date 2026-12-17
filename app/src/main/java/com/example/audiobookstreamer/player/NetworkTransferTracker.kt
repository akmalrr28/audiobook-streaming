package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * Tracks network transfer throughput from [OkHttpDataSource] without blocking I/O threads.
 * Delegates throughput math to `:core`'s [TransferThroughputMeter].
 */
@OptIn(UnstableApi::class)
class NetworkTransferTracker(
    clockMs: () -> Long = { System.currentTimeMillis() },
    onStatsUpdated: (TransferStats) -> Unit
) : TransferListener {

    private val meter = TransferThroughputMeter(clockMs = clockMs, onStatsUpdated = onStatsUpdated)

    fun reset() = meter.reset()

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        meter.recordTransferStart()
    }

    override fun onBytesTransferred(
        source: DataSource,
        dataSpec: DataSpec,
        isNetwork: Boolean,
        bytesTransferred: Int
    ) {
        if (!isNetwork || bytesTransferred <= 0) return
        meter.recordBytesTransferred(bytesTransferred)
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        meter.recordTransferEnd()
    }

    internal fun recordTransferStart() = meter.recordTransferStart()
    internal fun recordBytesTransferred(bytesTransferred: Int) = meter.recordBytesTransferred(bytesTransferred)
    internal fun recordTransferEnd() = meter.recordTransferEnd()
}
