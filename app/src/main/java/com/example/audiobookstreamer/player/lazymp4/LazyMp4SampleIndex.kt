package com.example.audiobookstreamer.player.lazymp4

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Pure Kotlin random-access MP4 sample index that lazily pages `stsz` (and `stco`/`co64` if large)
 * in bounded 64 KB windows so cold start and mid-book seeks never download the entire sample table.
 *
 * Thread safety: synchronized on page caches and sequential cursor state.
 */
class LazyMp4SampleIndex(
    val header: LazyMp4Header,
    private val reader: ByteRangeReader,
    private val stszPageSamples: Int = DEFAULT_STSZ_PAGE_SAMPLES,
    private val maxStszPages: Int = DEFAULT_MAX_STSZ_PAGES
) {
    private val audio = header.audioTrack
    val sampleCount: Int = audio.sampleCount
    val durationUs: Long = header.durationUs

    // Lightweight per-chunk sample start index & count computed from stsc (typically <10 KB RAM).
    private val chunkFirstSample: IntArray
    private val chunkSampleCount: IntArray

    // Prefix sums for stts to map sampleIndex <-> presentation timestamp in O(1)/O(log N).
    private val sttsStartSample: IntArray
    private val sttsStartTimeUnits: LongArray
    private val sttsDeltas: IntArray
    private val sttsCounts: IntArray

    // LRU unaligned span cache for stsz (16,384 samples/span = 64 KB/span, max 16 spans = 1 MB RAM).
    // Anchoring each fetched span at chunk start guarantees 100% single-HTTP-request resume & seek.
    private data class StszSpan(
        val startSample: Int,
        val sizes: IntArray
    ) {
        val endSampleExclusive: Int get() = startSample + sizes.size
    }

    private val stszSpans = ArrayDeque<StszSpan>(maxStszPages + 1)

    // LRU page cache for lazy stco/co64 (only used if chunkCount > 65,536).
    private val stcoPageCache = object : LinkedHashMap<Int, LongArray>(9, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, LongArray>?): Boolean {
            return size > 8
        }
    }

    // Sequential read cursor so reading sample k+1 after sample k is O(1).
    private var cursorSampleIndex: Int = -1
    private var cursorChunkIndex: Int = -1
    private var cursorNextByteOffset: Long = -1L

    init {
        val chunkCount = audio.chunkCount
        chunkFirstSample = IntArray(chunkCount)
        chunkSampleCount = IntArray(chunkCount)

        val stsc = audio.stscEntries
        var runningSample = 0
        var stscIdx = 0
        for (chunkZeroBased in 0 until chunkCount) {
            val chunkOneBased = chunkZeroBased + 1
            while (stscIdx + 1 < stsc.size && stsc[stscIdx + 1].firstChunk <= chunkOneBased) {
                stscIdx++
            }
            val samplesHere = stsc[stscIdx].samplesPerChunk.coerceAtLeast(0)
            chunkFirstSample[chunkZeroBased] = runningSample
            chunkSampleCount[chunkZeroBased] = samplesHere
            runningSample += samplesHere
        }

        val stts = audio.sttsEntries
        sttsStartSample = IntArray(stts.size)
        sttsStartTimeUnits = LongArray(stts.size)
        sttsDeltas = IntArray(stts.size)
        sttsCounts = IntArray(stts.size)
        var sAcc = 0
        var tAcc = 0L
        for (i in stts.indices) {
            sttsStartSample[i] = sAcc
            sttsStartTimeUnits[i] = tAcc
            sttsDeltas[i] = stts[i].sampleDelta
            sttsCounts[i] = stts[i].sampleCount
            sAcc += stts[i].sampleCount
            tAcc += stts[i].sampleCount.toLong() * stts[i].sampleDelta.toLong()
        }
    }

    /**
     * Maps a presentation time in microseconds to the nearest audio sample index at or before [timeUs].
     */
    fun sampleIndexForTimeUs(timeUs: Long): Int {
        if (sampleCount <= 0) return 0
        if (timeUs <= 0L) return 0
        val rawUnits = microsToUnits(timeUs, audio.timescale) + audio.editListMediaTimeOffset
        if (rawUnits <= 0L) return 0

        // Binary search in sttsStartTimeUnits.
        var lo = 0
        var hi = sttsStartTimeUnits.size - 1
        var idx = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (sttsStartTimeUnits[mid] <= rawUnits) {
                idx = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        val delta = sttsDeltas[idx].coerceAtLeast(1)
        val unitsIntoRun = (rawUnits - sttsStartTimeUnits[idx]).coerceAtLeast(0L)
        val offsetInRun = (unitsIntoRun / delta).coerceAtMost((sttsCounts[idx] - 1).coerceAtLeast(0).toLong()).toInt()
        return (sttsStartSample[idx] + offsetInRun).coerceIn(0, sampleCount - 1)
    }

    /**
     * Returns presentation timestamp in microseconds for [sampleIndex].
     */
    fun sampleTimeUs(sampleIndex: Int): Long {
        val clamped = sampleIndex.coerceIn(0, (sampleCount - 1).coerceAtLeast(0))
        val idx = findSttsRunIndex(clamped)
        val rawUnits = sttsStartTimeUnits[idx] +
            (clamped - sttsStartSample[idx]).toLong() * sttsDeltas[idx].toLong()
        val adjustedUnits = (rawUnits - audio.editListMediaTimeOffset).coerceAtLeast(0L)
        return LazyMp4HeaderParser.scaleToMicros(adjustedUnits, audio.timescale)
    }

    /**
     * Returns sample duration in microseconds for [sampleIndex].
     */
    fun sampleDurationUs(sampleIndex: Int): Long {
        val clamped = sampleIndex.coerceIn(0, (sampleCount - 1).coerceAtLeast(0))
        val idx = findSttsRunIndex(clamped)
        return LazyMp4HeaderParser.scaleToMicros(sttsDeltas[idx].toLong(), audio.timescale)
    }

    /**
     * Resolves exact byte offset, size, timestamp, and duration for [sampleIndex].
     * Lazily loads only the 64 KB `stsz` page(s) covering the sample's chunk.
     */
    @Synchronized
    @Throws(IOException::class)
    fun getSampleLocation(sampleIndex: Int): SampleLocation {
        require(sampleIndex in 0 until sampleCount) {
            "sampleIndex out of bounds: $sampleIndex (count=$sampleCount)"
        }

        // Fast path: sequential sample within the same chunk.
        if (cursorSampleIndex >= 0 &&
            sampleIndex == cursorSampleIndex + 1 &&
            cursorChunkIndex in chunkFirstSample.indices
        ) {
            val size = getSampleSizeLocked(sampleIndex, anchorSample = sampleIndex)
            val timeUs = sampleTimeUs(sampleIndex)
            val durUs = sampleDurationUs(sampleIndex)
            val chunkEndSample = chunkFirstSample[cursorChunkIndex] + chunkSampleCount[cursorChunkIndex]
            if (sampleIndex < chunkEndSample) {
                val offset = cursorNextByteOffset
                cursorSampleIndex = sampleIndex
                cursorNextByteOffset = offset + size
                return SampleLocation(sampleIndex, offset, size, timeUs, durUs)
            }
            val nextChunk = cursorChunkIndex + 1
            if (nextChunk < chunkFirstSample.size && sampleIndex == chunkFirstSample[nextChunk]) {
                val offset = getChunkOffsetLocked(nextChunk)
                cursorSampleIndex = sampleIndex
                cursorChunkIndex = nextChunk
                cursorNextByteOffset = offset + size
                return SampleLocation(sampleIndex, offset, size, timeUs, durUs)
            }
        }

        // Random access path: find chunk via binary search and anchor stsz span at firstSampleInChunk
        // so summing [firstSampleInChunk .. sampleIndex] is guaranteed to issue at most 1 HTTP request.
        val chunkIdx = findChunkIndex(sampleIndex)
        val firstSampleInChunk = chunkFirstSample[chunkIdx]
        var offset = getChunkOffsetLocked(chunkIdx)
        val size = getSampleSizeLocked(sampleIndex, anchorSample = firstSampleInChunk)
        val timeUs = sampleTimeUs(sampleIndex)
        val durUs = sampleDurationUs(sampleIndex)
        if (audio.constantSampleSize > 0) {
            offset += (sampleIndex - firstSampleInChunk).toLong() * audio.constantSampleSize.toLong()
        } else {
            for (s in firstSampleInChunk until sampleIndex) {
                offset += getSampleSizeLocked(s, anchorSample = firstSampleInChunk).toLong()
            }
        }

        cursorSampleIndex = sampleIndex
        cursorChunkIndex = chunkIdx
        cursorNextByteOffset = offset + size

        return SampleLocation(sampleIndex, offset, size, timeUs, durUs)
    }

    private fun getSampleSizeLocked(sampleIndex: Int, anchorSample: Int): Int {
        if (audio.constantSampleSize > 0) return audio.constantSampleSize
        for (i in stszSpans.lastIndex downTo 0) {
            val span = stszSpans[i]
            if (sampleIndex >= span.startSample && sampleIndex < span.endSampleExclusive) {
                if (i != stszSpans.lastIndex) {
                    stszSpans.removeAt(i)
                    stszSpans.addLast(span)
                }
                return span.sizes[sampleIndex - span.startSample]
            }
        }
        val span = loadStszSpanLocked(anchorSample = anchorSample.coerceAtMost(sampleIndex), requiredSample = sampleIndex)
        return span.sizes[sampleIndex - span.startSample]
    }

    private fun loadStszSpanLocked(anchorSample: Int, requiredSample: Int): StszSpan {
        val startSample = anchorSample.coerceIn(0, (sampleCount - 1).coerceAtLeast(0))
        val minCount = (requiredSample - startSample + 1).coerceAtLeast(1)
        val count = min(maxOf(stszPageSamples, minCount), sampleCount - startSample)
        val byteOffset = audio.stszEntriesOffset + startSample.toLong() * 4L
        val byteLength = count * 4
        val raw = if (reader is PagedByteRangeReader) {
            reader.readExactSingleShot(byteOffset, byteLength).also {
                if (it.size < byteLength) {
                    throw java.io.EOFException("Unexpected EOF reading stsz span at $byteOffset")
                }
            }
        } else {
            reader.readFully(byteOffset, byteLength)
        }
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        val sizes = IntArray(count) { buf.int }
        val span = StszSpan(startSample, sizes)
        if (stszSpans.size >= maxStszPages) {
            stszSpans.removeFirst()
        }
        stszSpans.addLast(span)
        return span
    }

    private fun getChunkOffsetLocked(chunkIndex: Int): Long {
        val eager = audio.eagerChunkOffsets
        if (eager != null) return eager[chunkIndex]

        val pageIndex = chunkIndex / STCO_PAGE_ENTRIES
        val offsetInPage = chunkIndex % STCO_PAGE_ENTRIES
        val page = stcoPageCache[pageIndex] ?: loadStcoPageLocked(pageIndex)
        return page[offsetInPage]
    }

    private fun loadStcoPageLocked(pageIndex: Int): LongArray {
        val firstChunk = pageIndex * STCO_PAGE_ENTRIES
        val count = min(STCO_PAGE_ENTRIES, audio.chunkCount - firstChunk)
        val entryBytes = if (audio.isCo64) 8 else 4
        val byteOffset = audio.stcoEntriesOffset + firstChunk.toLong() * entryBytes.toLong()
        val byteLength = count * entryBytes
        val raw = if (reader is PagedByteRangeReader) {
            reader.readExactSingleShot(byteOffset, byteLength).also {
                if (it.size < byteLength) {
                    throw java.io.EOFException("Unexpected EOF reading stco page at $byteOffset")
                }
            }
        } else {
            reader.readFully(byteOffset, byteLength)
        }
        val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)
        val offsets = if (audio.isCo64) {
            LongArray(count) { buf.long }
        } else {
            LongArray(count) { buf.int.toLong() and 0xFFFFFFFFL }
        }
        stcoPageCache[pageIndex] = offsets
        return offsets
    }

    private fun findChunkIndex(sampleIndex: Int): Int {
        var lo = 0
        var hi = chunkFirstSample.size - 1
        var best = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (chunkFirstSample[mid] <= sampleIndex) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    private fun findSttsRunIndex(sampleIndex: Int): Int {
        var lo = 0
        var hi = sttsStartSample.size - 1
        var best = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (sttsStartSample[mid] <= sampleIndex) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return best
    }

    private fun microsToUnits(timeUs: Long, timescale: Long): Long {
        if (timeUs <= 0L || timescale <= 0L) return 0L
        val seconds = timeUs / 1_000_000L
        val remUs = timeUs % 1_000_000L
        // Round to nearest timescale unit so sampleTimeUs -> sampleIndexForTimeUs does not drift by -1 sample.
        return seconds * timescale + (remUs * timescale + 500_000L) / 1_000_000L
    }

    companion object {
        const val DEFAULT_STSZ_PAGE_SAMPLES = 65_536 // 65,536 * 4 bytes = 256 KB (~1.7h audio per fetch)
        const val DEFAULT_MAX_STSZ_PAGES = 8 // Max 2 MB RAM
        private const val STCO_PAGE_ENTRIES = 8_192 // 32 KB (stco) or 64 KB (co64)
    }
}
