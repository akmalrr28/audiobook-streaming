package com.example.audiobookstreamer.player.lazymp4

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.SampleQueue
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.Loader
import androidx.media3.extractor.AacUtil
import java.io.EOFException
import java.io.IOException
import kotlin.math.min

/**
 * Custom [MediaPeriod] that streams AAC frames directly from an unmodified remote `.m4b`
 * using [LazyMp4SampleIndex] and bounded HTTP Range chunks fed into Media3's [SampleQueue].
 */
@OptIn(UnstableApi::class)
internal class LazyM4bMediaPeriod(
    private val uri: Uri,
    private val dataSourceFactory: DataSource.Factory,
    private val sampleIndex: LazyMp4SampleIndex,
    private val loadErrorHandlingPolicy: LoadErrorHandlingPolicy,
    allocator: Allocator,
    private val onFirstAudioFrameQueued: () -> Unit,
    private val cancellableCallFactory: CancellableCallFactory? = null,
    private val cacheKey: String? = null
) : MediaPeriod, Loader.Callback<LazyM4bMediaPeriod.AudioChunkLoadable> {

    private val audioFormat: Format = buildAudioFormat(sampleIndex.header.audioTrack)
    private val trackGroups: TrackGroupArray = TrackGroupArray(TrackGroup(audioFormat))
    private val sampleQueue: SampleQueue = SampleQueue.createWithoutDrm(allocator)
    private val loader: Loader = Loader("LazyM4bAudioLoader")

    private val queueLock = Any()

    private var callback: MediaPeriod.Callback? = null
    private var trackSelected: Boolean = false
    private var seenFirstTrackSelection: Boolean = false
    private var released: Boolean = false
    private var notifiedFirstAudio: Boolean = false
    private var hasCompletedInitialChunk: Boolean = false

    // State protected by [queueLock] (written on playback thread on seek/init, read/advanced on loader thread).
    private var activeGeneration: Int = 0
    private var nextSampleIndex: Int = 0
    private var loadingFinished: Boolean = false
    private var lastSeekPositionUs: Long = 0L
    private var pendingResetPositionUs: Long = C.TIME_UNSET

    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        this.callback = callback
        synchronized(queueLock) {
            val clampedUs = positionUs.coerceIn(0L, sampleIndex.durationUs)
            val startIdx = sampleIndex.sampleIndexForTimeUs(clampedUs)
            lastSeekPositionUs = sampleIndex.sampleTimeUs(startIdx)
            nextSampleIndex = startIdx
            loadingFinished = startIdx >= sampleIndex.sampleCount
            sampleQueue.reset()
            sampleQueue.format(audioFormat)
        }
        callback.onPrepared(this)
    }

    override fun maybeThrowPrepareError() {
        // Header was already parsed in LazyM4bMediaSource before creating this period.
    }

    override fun getTrackGroups(): TrackGroupArray = trackGroups

    override fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long
    ): Long {
        var resolvedPositionUs = positionUs
        for (i in selections.indices) {
            if (streams[i] != null && (selections[i] == null || !mayRetainStreamFlags[i])) {
                streams[i] = null
                trackSelected = false
            }
            if (streams[i] == null && selections[i] != null) {
                streams[i] = LazySampleStream()
                streamResetFlags[i] = true
                trackSelected = true
            }
        }

        if (!seenFirstTrackSelection) {
            seenFirstTrackSelection = true
            if (trackSelected) {
                val clampedUs = positionUs.coerceIn(0L, sampleIndex.durationUs)
                val targetSample = sampleIndex.sampleIndexForTimeUs(clampedUs)
                val targetTimeUs = sampleIndex.sampleTimeUs(targetSample)
                synchronized(queueLock) {
                    activeGeneration++
                    sampleQueue.reset()
                    sampleQueue.format(audioFormat)
                    nextSampleIndex = targetSample
                    loadingFinished = targetSample >= sampleIndex.sampleCount
                    lastSeekPositionUs = targetTimeUs
                    pendingResetPositionUs = C.TIME_UNSET
                }
                resolvedPositionUs = targetTimeUs
            }
        } else if (trackSelected && streams.any { it != null }) {
            // Re-selection after disable: reset stream to requested position.
            if (streamResetFlags.any { it }) {
                resolvedPositionUs = seekToUs(positionUs)
            }
        } else if (!trackSelected && loader.isLoading) {
            loader.cancelLoading()
        }

        return resolvedPositionUs
    }

    override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) {
        synchronized(queueLock) {
            if (pendingResetPositionUs != C.TIME_UNSET) return
            sampleQueue.discardTo(positionUs, false, true)
        }
    }

    override fun readDiscontinuity(): Long = C.TIME_UNSET

    override fun seekToUs(positionUs: Long): Long {
        val clampedUs = positionUs.coerceIn(0L, sampleIndex.durationUs)
        val targetSample = sampleIndex.sampleIndexForTimeUs(clampedUs)
        val snappedUs = sampleIndex.sampleTimeUs(targetSample)

        synchronized(queueLock) {
            // Fast path: seek directly inside RAM SampleQueue buffer (e.g. -15s / +30s skips).
            if (pendingResetPositionUs == C.TIME_UNSET &&
                sampleQueue.seekTo(snappedUs, /* allowTimeBeyondBuffer= */ false)
            ) {
                lastSeekPositionUs = snappedUs
                return snappedUs
            }

            // Network/cache seek path: invalidate in-flight chunk, reset SampleQueue immediately.
            activeGeneration++
            sampleQueue.reset()
            sampleQueue.format(audioFormat)
            nextSampleIndex = targetSample
            loadingFinished = targetSample >= sampleIndex.sampleCount
            lastSeekPositionUs = snappedUs
            pendingResetPositionUs = snappedUs
            hasCompletedInitialChunk = false
        }

        if (loader.isLoading) {
            Log.d(TAG, "seekToUs(${snappedUs / 1_000L}ms) cache miss -> canceling in-flight chunk (gen=$activeGeneration)")
            loader.cancelLoading()
        } else {
            Log.d(TAG, "seekToUs(${snappedUs / 1_000L}ms) cache miss -> starting chunk (gen=$activeGeneration)")
            startNextChunkLoad()
        }
        return snappedUs
    }

    override fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters): Long {
        if (sampleIndex.sampleCount <= 0) return 0L
        val clampedUs = positionUs.coerceIn(0L, sampleIndex.durationUs)
        val idx = sampleIndex.sampleIndexForTimeUs(clampedUs)
        val firstSyncUs = sampleIndex.sampleTimeUs(idx)
        val secondSyncUs = if (idx + 1 < sampleIndex.sampleCount) {
            sampleIndex.sampleTimeUs(idx + 1)
        } else {
            firstSyncUs
        }
        return seekParameters.resolveSeekPositionUs(clampedUs, firstSyncUs, secondSyncUs)
    }

    override fun getBufferedPositionUs(): Long {
        synchronized(queueLock) {
            if (loadingFinished) return C.TIME_END_OF_SOURCE
            if (pendingResetPositionUs != C.TIME_UNSET) return pendingResetPositionUs
            val largest = sampleQueue.largestQueuedTimestampUs
            return if (largest == Long.MIN_VALUE) lastSeekPositionUs else largest
        }
    }

    override fun getNextLoadPositionUs(): Long = getBufferedPositionUs()

    override fun continueLoading(loadingInfo: LoadingInfo): Boolean {
        if (released || !trackSelected || loader.hasFatalError()) return false
        synchronized(queueLock) {
            if (loadingFinished) return false
        }
        if (loader.isLoading) return true
        return startNextChunkLoad()
    }

    override fun isLoading(): Boolean = loader.isLoading

    override fun reevaluateBuffer(positionUs: Long) {
        // Bounded chunk loading naturally hands back control to DefaultLoadControl after each chunk.
    }

    fun release() {
        released = true
        synchronized(queueLock) {
            activeGeneration++
        }
        loader.release {
            synchronized(queueLock) {
                sampleQueue.release()
            }
        }
        callback = null
    }

    private fun startNextChunkLoad(): Boolean {
        val startSample: Int
        val generation: Int
        val budgetBytes: Int
        synchronized(queueLock) {
            if (released || loadingFinished) return false
            startSample = nextSampleIndex
            if (startSample >= sampleIndex.sampleCount) {
                loadingFinished = true
                return false
            }
            generation = activeGeneration
            budgetBytes = if (hasCompletedInitialChunk) STEADY_CHUNK_BYTES else FIRST_CHUNK_BYTES
        }

        val loadable = AudioChunkLoadable(
            startSampleIndex = startSample,
            maxChunkBytes = budgetBytes,
            generation = generation
        )
        loader.startLoading(
            loadable,
            this,
            loadErrorHandlingPolicy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)
        )
        return true
    }

    override fun onLoadCompleted(
        loadable: AudioChunkLoadable,
        elapsedRealtimeMs: Long,
        loadDurationMs: Long
    ) {
        if (released) return
        val shouldContinue: Boolean
        synchronized(queueLock) {
            if (loadable.generation != activeGeneration) {
                shouldContinue = !loadingFinished
            } else {
                hasCompletedInitialChunk = true
                if (nextSampleIndex >= sampleIndex.sampleCount) {
                    loadingFinished = true
                }
                pendingResetPositionUs = C.TIME_UNSET
                shouldContinue = !loadingFinished
            }
        }
        if (shouldContinue || loadable.queuedAnySample) {
            callback?.onContinueLoadingRequested(this)
        }
    }

    override fun onLoadCanceled(
        loadable: AudioChunkLoadable,
        elapsedRealtimeMs: Long,
        loadDurationMs: Long,
        released: Boolean
    ) {
        if (released || this.released) return
        Log.d(TAG, "onLoadCanceled(gen=${loadable.generation}, activeGen=$activeGeneration, dur=${loadDurationMs}ms)")
        // If a seek incremented activeGeneration while this load was canceling, kick off the new target now.
        callback?.onContinueLoadingRequested(this)
    }

    override fun onLoadError(
        loadable: AudioChunkLoadable,
        elapsedRealtimeMs: Long,
        loadDurationMs: Long,
        error: IOException,
        errorCount: Int
    ): Loader.LoadErrorAction {
        if (released) return Loader.DONT_RETRY
        val isStaleGeneration: Boolean
        val shouldContinueNewGeneration: Boolean
        synchronized(queueLock) {
            isStaleGeneration = loadable.generation != activeGeneration
            shouldContinueNewGeneration = isStaleGeneration && !loadingFinished
        }
        if (isStaleGeneration) {
            Log.d(
                TAG,
                "onLoadError for stale gen=${loadable.generation} (activeGen=$activeGeneration): " +
                    "${error.javaClass.simpleName}; continue=$shouldContinueNewGeneration"
            )
            if (shouldContinueNewGeneration) {
                callback?.onContinueLoadingRequested(this)
            }
            return Loader.DONT_RETRY
        }
        val loadEventInfo = LoadEventInfo(
            LoadEventInfo.getNewId(),
            DataSpec(uri),
            uri,
            emptyMap(),
            elapsedRealtimeMs,
            loadDurationMs,
            0L
        )
        val mediaLoadData = MediaLoadData(C.DATA_TYPE_MEDIA)
        val retryDelayMs = loadErrorHandlingPolicy.getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo(loadEventInfo, mediaLoadData, error, errorCount)
        )
        return if (retryDelayMs == C.TIME_UNSET) {
            Loader.DONT_RETRY_FATAL
        } else {
            Loader.createRetryAction(/* resetErrorCount= */ loadable.queuedAnySample, retryDelayMs)
        }
    }

    private inner class LazySampleStream : SampleStream {
        override fun isReady(): Boolean {
            synchronized(queueLock) {
                if (pendingResetPositionUs != C.TIME_UNSET) return false
                return sampleQueue.isReady(loadingFinished)
            }
        }

        override fun maybeThrowError() {
            synchronized(queueLock) {
                sampleQueue.maybeThrowError()
            }
            loader.maybeThrowError()
        }

        override fun readData(
            formatHolder: FormatHolder,
            buffer: DecoderInputBuffer,
            readFlags: Int
        ): Int {
            synchronized(queueLock) {
                if (pendingResetPositionUs != C.TIME_UNSET) {
                    return C.RESULT_NOTHING_READ
                }
                return sampleQueue.read(formatHolder, buffer, readFlags, loadingFinished)
            }
        }

        override fun skipData(positionUs: Long): Int {
            synchronized(queueLock) {
                if (pendingResetPositionUs != C.TIME_UNSET) return 0
                val skipCount = sampleQueue.getSkipCount(positionUs, loadingFinished)
                sampleQueue.skip(skipCount)
                return skipCount
            }
        }
    }

    internal inner class AudioChunkLoadable(
        private val startSampleIndex: Int,
        private val maxChunkBytes: Int,
        val generation: Int
    ) : Loader.Loadable {

        private val cancelToken = CallCancellationToken()

        @Volatile
        private var canceled: Boolean = false

        @Volatile
        var queuedAnySample: Boolean = false
            private set

        override fun cancelLoad() {
            canceled = true
            cancelToken.cancel()
        }

        @Throws(IOException::class)
        override fun load() {
            val factory = cancellableCallFactory
            if (factory != null) {
                factory.withToken(cancelToken) { loadInternal() }
            } else {
                loadInternal()
            }
        }

        @Throws(IOException::class)
        private fun loadInternal() {
            // Reset per-attempt progress so backoff only resets when THIS attempt advances the queue.
            queuedAnySample = false
            val effectiveStartSample = synchronized(queueLock) {
                if (released || canceled || generation != activeGeneration) return
                // On retry after a mid-chunk network error, resume strictly from the next unqueued
                // sample so SampleQueue never receives duplicate frames with backwards timestamps.
                maxOf(startSampleIndex, nextSampleIndex)
            }

            // 1. Plan a contiguous byte run of AAC samples within maxChunkBytes (lazily fetches stsz page).
            val planned = ArrayList<SampleLocation>(256)
            var currentIdx = effectiveStartSample
            val totalSamples = sampleIndex.sampleCount
            if (currentIdx >= totalSamples) return

            val firstLoc = sampleIndex.getSampleLocation(currentIdx)
            val runStartOffset = firstLoc.byteOffset
            var runEndOffset = firstLoc.byteOffset + firstLoc.sizeBytes
            planned.add(firstLoc)
            currentIdx++

            val startStszPage = effectiveStartSample / LazyMp4SampleIndex.DEFAULT_STSZ_PAGE_SAMPLES
            while (currentIdx < totalSamples && !canceled && !isStale()) {
                val nextPage = currentIdx / LazyMp4SampleIndex.DEFAULT_STSZ_PAGE_SAMPLES
                // Avoid triggering an extra stsz page fetch mid-chunk if we already have >= 128 KB planned.
                if (nextPage != startStszPage && (runEndOffset - runStartOffset) >= MIN_RUN_BEFORE_PAGE_BOUNDARY) {
                    break
                }
                val nextLoc = sampleIndex.getSampleLocation(currentIdx)
                val gap = nextLoc.byteOffset - runEndOffset
                if (gap < 0L || gap > MAX_INTRA_RUN_GAP_BYTES) {
                    break
                }
                val candidateTotal = (nextLoc.byteOffset + nextLoc.sizeBytes) - runStartOffset
                if (candidateTotal > maxChunkBytes) {
                    break
                }
                planned.add(nextLoc)
                runEndOffset = nextLoc.byteOffset + nextLoc.sizeBytes
                currentIdx++
            }

            if (canceled || isStale() || planned.isEmpty()) return

            val runLength = (runEndOffset - runStartOffset).coerceAtLeast(1L)
            val dataSource = dataSourceFactory.createDataSource()
            val specBuilder = DataSpec.Builder()
                .setUri(uri)
                .setPosition(runStartOffset)
                .setLength(runLength)
            if (!cacheKey.isNullOrBlank()) {
                specBuilder.setKey(cacheKey)
            }
            val dataSpec = specBuilder.build()

            try {
                dataSource.open(dataSpec)
                var streamOffset = runStartOffset
                var frameBuf = ByteArray(8 * 1024)
                val parsable = ParsableByteArray()

                for (sample in planned) {
                    if (canceled || isStale()) return

                    // Skip small interleaved gap bytes if any exist between chunks.
                    val gap = sample.byteOffset - streamOffset
                    if (gap > 0L) {
                        skipExact(dataSource, gap, frameBuf)
                        streamOffset += gap
                    }

                    val size = sample.sizeBytes
                    if (size <= 0) {
                        synchronized(queueLock) {
                            if (generation == activeGeneration) {
                                nextSampleIndex = sample.sampleIndex + 1
                            }
                        }
                        continue
                    }

                    if (frameBuf.size < size) {
                        frameBuf = ByteArray(size)
                    }
                    readExact(dataSource, frameBuf, size)
                    streamOffset += size

                    var triggerFirstAudioCallback = false
                    synchronized(queueLock) {
                        if (canceled || generation != activeGeneration) return
                        parsable.reset(frameBuf, size)
                        sampleQueue.sampleData(parsable, size)
                        sampleQueue.sampleMetadata(
                            sample.timeUs,
                            C.BUFFER_FLAG_KEY_FRAME,
                            size,
                            0,
                            null
                        )
                        nextSampleIndex = sample.sampleIndex + 1
                        pendingResetPositionUs = C.TIME_UNSET
                        queuedAnySample = true
                        if (!notifiedFirstAudio) {
                            notifiedFirstAudio = true
                            triggerFirstAudioCallback = true
                        }
                    }

                    if (triggerFirstAudioCallback) {
                        onFirstAudioFrameQueued()
                    }
                }
            } finally {
                runCatching { dataSource.close() }
            }
        }

        private fun isStale(): Boolean = synchronized(queueLock) {
            released || generation != activeGeneration
        }

        @Throws(IOException::class)
        private fun readExact(dataSource: DataSource, dest: ByteArray, length: Int) {
            var offset = 0
            while (offset < length) {
                if (canceled || isStale()) return
                val read = dataSource.read(dest, offset, length - offset)
                if (read == C.RESULT_END_OF_INPUT) {
                    throw EOFException("Unexpected EOF while reading AAC frame (read=$offset/$length)")
                }
                if (read > 0) offset += read
            }
        }

        @Throws(IOException::class)
        private fun skipExact(dataSource: DataSource, bytesToSkip: Long, scratch: ByteArray) {
            var remaining = bytesToSkip
            while (remaining > 0L) {
                if (canceled || isStale()) return
                val toRead = min(remaining, scratch.size.toLong()).toInt()
                val read = dataSource.read(scratch, 0, toRead)
                if (read == C.RESULT_END_OF_INPUT) {
                    throw EOFException("Unexpected EOF while skipping inter-chunk gap")
                }
                if (read > 0) remaining -= read
            }
        }
    }

    companion object {
        private const val TAG = "LazyM4bPeriod"
        private const val FIRST_CHUNK_BYTES = 512 * 1024 // 512 KB (~1 min audio) for fast startup & seek
        private const val STEADY_CHUNK_BYTES = 3 * 1024 * 1024 // 3 MB (~6.5 min audio) maximizes TCP throughput & cuts TTFB overhead
        private const val MIN_RUN_BEFORE_PAGE_BOUNDARY = 512 * 1024L
        private const val MAX_INTRA_RUN_GAP_BYTES = 4 * 1024L

        internal fun buildAudioFormat(audio: AudioTrackMeta): Format {
            val aacConfig = runCatching {
                AacUtil.parseAudioSpecificConfig(audio.audioSpecificConfig)
            }.onFailure { err ->
                Log.w(TAG, "parseAudioSpecificConfig fallback: ${err.message}")
            }.getOrNull()

            return Format.Builder()
                .setId(audio.trackId.toString())
                .setSampleMimeType(MimeTypes.AUDIO_AAC)
                .setCodecs(aacConfig?.codecs)
                .setChannelCount(aacConfig?.channelCount ?: audio.channelCount)
                .setSampleRate(aacConfig?.sampleRateHz ?: audio.sampleRate)
                .setAverageBitrate(audio.averageBitrate.takeIf { it > 0 } ?: Format.NO_VALUE)
                .setPeakBitrate(audio.maxBitrate.takeIf { it > 0 } ?: Format.NO_VALUE)
                .setInitializationData(listOf(audio.audioSpecificConfig))
                .build()
        }
    }
}
