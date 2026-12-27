package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.core.CoreLogger
import com.example.audiobookstreamer.data.model.WebDavAccount
import com.example.audiobookstreamer.player.lazymp4.CallCancellationToken
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.LazyMp4SampleIndex
import com.example.audiobookstreamer.player.lazymp4.PagedByteRangeReader
import java.io.IOException
import java.io.OutputStream
import kotlin.math.min

/**
 * Streams raw AAC samples from a remote `.m4b`/`.m4a`/`.mp4` directly out of `mdat` wrapped in
 * 7-byte ADTS headers, using `:core`'s [LazyMp4SampleIndex] + [DesktopDiskRangeCache.streamRange].
 *
 * Completely bypasses downloading multi-megabyte `moov`/`stsz` tables (identical to Android's
 * `LazyM4bMediaSource`) and flushes the very first AAC frames as soon as the first TCP packet arrives.
 */
object LazyMp4AdtsStreamer {

    private const val TAG = "LazyMp4AdtsStreamer"
    private const val INITIAL_FLUSH_BYTES = 16 * 1024
    private const val STEADY_FLUSH_BYTES = 64 * 1024
    private const val INITIAL_RUN_SAMPLES = 512
    private const val STEADY_RUN_SAMPLES = 8192

    @Throws(IOException::class)
    fun streamFromMs(
        remoteUrl: String,
        header: LazyMp4Header,
        cache: DesktopDiskRangeCache,
        startMs: Long,
        token: CallCancellationToken,
        output: OutputStream,
        sharedSampleIndex: LazyMp4SampleIndex? = null,
        accountId: String = WebDavAccount.PRIMARY_ID
    ): Long {
        val adts = AdtsFrameWriter.fromAudioTrack(header.audioTrack)
            ?: throw IOException("Audio track is not ADTS-compatible AAC")

        val tStart = System.nanoTime()
        val sampleIndex = sharedSampleIndex ?: LazyMp4SampleIndex(
            header = header,
            reader = PagedByteRangeReader(
                delegate = OkHttpCachedByteRangeReader(cache, remoteUrl, token, accountId),
                pageSizeBytes = 64 * 1024,
                maxCachedPages = 8
            ),
            stszPageSamples = STSZ_PAGE_SAMPLES,
            maxStszPages = MAX_STSZ_PAGES
        )
        val totalSamples = sampleIndex.sampleCount
        if (totalSamples <= 0) return 0L

        val startSample = sampleIndex.sampleIndexForTimeUs(startMs.coerceAtLeast(0L) * 1_000L)
        val actualStartMs = sampleIndex.sampleTimeUs(startSample) / 1_000L

        val headerBuf = ByteArray(AdtsFrameWriter.HEADER_SIZE)
        var currentSample = startSample
        var firstAudioFlushed = false
        var bytesSinceFlush = 0

        while (currentSample < totalSamples && !token.isCanceled) {
            // Keep the very first run short (512 samples ~= 20s) so we never cross into a second
            // stsz page before flushing the first audio frame; switch to 8192 (~3 MB) once playing.
            val maxSamplesThisRun = if (firstAudioFlushed) STEADY_RUN_SAMPLES else INITIAL_RUN_SAMPLES
            val firstLoc = sampleIndex.getSampleLocation(currentSample)
            val runSizes = ArrayList<Int>(256)
            val runStartOffset = firstLoc.byteOffset
            var expectedNextOffset = firstLoc.byteOffset

            var idx = currentSample
            while (idx < totalSamples && runSizes.size < maxSamplesThisRun && !token.isCanceled) {
                val loc = if (idx == currentSample) firstLoc else sampleIndex.getSampleLocation(idx)
                if (loc.byteOffset != expectedNextOffset) break
                if (loc.sizeBytes <= 0 || loc.sizeBytes > MAX_AAC_FRAME_BYTES) {
                    // Skip malformed/empty sample cleanly
                    if (runSizes.isEmpty()) {
                        currentSample++
                        idx++
                        expectedNextOffset = loc.byteOffset + loc.sizeBytes.coerceAtLeast(0)
                        continue
                    } else {
                        break
                    }
                }
                runSizes.add(loc.sizeBytes)
                expectedNextOffset += loc.sizeBytes
                idx++
            }

            if (runSizes.isEmpty()) {
                currentSample++
                continue
            }

            val runEndInclusive = expectedNextOffset - 1L
            var sampleCursorInRun = 0
            var remainingInSample = runSizes[0]
            var needAdtsHeader = true

            cache.streamRange(
                url = remoteUrl,
                startOffset = runStartOffset,
                endOffsetInclusive = runEndInclusive,
                token = token,
                accountId = accountId
            ) { wireBytes, wireLen ->
                var off = 0
                var rem = wireLen
                while (rem > 0 && sampleCursorInRun < runSizes.size) {
                    if (needAdtsHeader) {
                        val frameSize = runSizes[sampleCursorInRun]
                        adts.writeHeader(headerBuf, 0, frameSize)
                        output.write(headerBuf, 0, AdtsFrameWriter.HEADER_SIZE)
                        bytesSinceFlush += AdtsFrameWriter.HEADER_SIZE
                        needAdtsHeader = false
                    }
                    val toWrite = min(rem, remainingInSample)
                    output.write(wireBytes, off, toWrite)
                    off += toWrite
                    rem -= toWrite
                    remainingInSample -= toWrite
                    bytesSinceFlush += toWrite

                    if (remainingInSample == 0) {
                        sampleCursorInRun++
                        if (sampleCursorInRun < runSizes.size) {
                            remainingInSample = runSizes[sampleCursorInRun]
                            needAdtsHeader = true
                        }
                    }

                    val flushThreshold = if (firstAudioFlushed) STEADY_FLUSH_BYTES else INITIAL_FLUSH_BYTES
                    if (bytesSinceFlush >= flushThreshold) {
                        output.flush()
                        bytesSinceFlush = 0
                        if (!firstAudioFlushed) {
                            firstAudioFlushed = true
                            val elapsedMs = (System.nanoTime() - tStart) / 1_000_000L
                            CoreLogger.i(
                                TAG,
                                "First ADTS audio flushed in ${elapsedMs}ms (startSample=$startSample, startMs=${actualStartMs}ms)"
                            )
                        }
                    }
                }
            }

            if (bytesSinceFlush > 0 && !token.isCanceled) {
                output.flush()
                bytesSinceFlush = 0
            }
            if (!token.isCanceled && sampleCursorInRun < runSizes.size) {
                throw IOException(
                    "Truncated AAC sample run at sample ${currentSample + sampleCursorInRun}/${currentSample + runSizes.size}"
                )
            }
            currentSample += sampleCursorInRun
        }

        return actualStartMs
    }

    private const val MAX_AAC_FRAME_BYTES = 64 * 1024
    // 16,384 samples = 64 KB per stsz page (~6.5–13 min audio; 4x faster than 256 KB on slow Koofr links)
    const val STSZ_PAGE_SAMPLES = 16_384
    const val MAX_STSZ_PAGES = 32
}
