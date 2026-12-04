package com.example.audiobookstreamer.player.lazymp4

/**
 * Byte range `[offset, offset + size)` of an MP4 box inside the remote file.
 */
data class BoxRange(
    val offset: Long,
    val size: Long,
    val headerSize: Int = 8
) {
    val payloadOffset: Long get() = offset + headerSize
    val payloadSize: Long get() = (size - headerSize).coerceAtLeast(0L)
    val endOffset: Long get() = offset + size
}

data class SttsEntry(
    val sampleCount: Int,
    val sampleDelta: Int
)

data class StscEntry(
    val firstChunk: Int, // 1-based per ISO/IEC 14496-12
    val samplesPerChunk: Int,
    val sampleDescriptionIndex: Int
)

/**
 * Metadata for the primary AAC audio track parsed lazily without downloading `stsz` bulk data.
 */
data class AudioTrackMeta(
    val trackId: Int,
    val timescale: Long,
    val durationUnits: Long,
    val editListMediaTimeOffset: Long,
    val channelCount: Int,
    val sampleRate: Int,
    val averageBitrate: Int,
    val maxBitrate: Int,
    val audioSpecificConfig: ByteArray,
    val sttsEntries: List<SttsEntry>,
    val stscEntries: List<StscEntry>,
    val constantSampleSize: Int,
    val sampleCount: Int,
    val stszEntriesOffset: Long,
    val chunkCount: Int,
    val isCo64: Boolean,
    val stcoEntriesOffset: Long,
    val eagerChunkOffsets: LongArray?
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioTrackMeta) return false
        return trackId == other.trackId &&
            timescale == other.timescale &&
            durationUnits == other.durationUnits &&
            editListMediaTimeOffset == other.editListMediaTimeOffset &&
            channelCount == other.channelCount &&
            sampleRate == other.sampleRate &&
            averageBitrate == other.averageBitrate &&
            maxBitrate == other.maxBitrate &&
            audioSpecificConfig.contentEquals(other.audioSpecificConfig) &&
            sttsEntries == other.sttsEntries &&
            stscEntries == other.stscEntries &&
            constantSampleSize == other.constantSampleSize &&
            sampleCount == other.sampleCount &&
            stszEntriesOffset == other.stszEntriesOffset &&
            chunkCount == other.chunkCount &&
            isCo64 == other.isCo64 &&
            stcoEntriesOffset == other.stcoEntriesOffset &&
            (eagerChunkOffsets contentEquals other.eagerChunkOffsets)
    }

    override fun hashCode(): Int {
        var result = trackId
        result = 31 * result + timescale.hashCode()
        result = 31 * result + durationUnits.hashCode()
        result = 31 * result + audioSpecificConfig.contentHashCode()
        result = 31 * result + sampleCount
        result = 31 * result + chunkCount
        return result
    }
}

/**
 * Lightweight metadata for an optional QuickTime chapter text track (`hdlr == "text"`).
 * Actual text samples are fetched asynchronously after audio playback starts.
 */
data class QuickTimeChapterTrackMeta(
    val trackId: Int,
    val timescale: Long,
    val sttsEntries: List<SttsEntry>,
    val stscEntries: List<StscEntry>,
    val sampleSizes: IntArray,
    val chunkOffsets: LongArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QuickTimeChapterTrackMeta) return false
        return trackId == other.trackId &&
            timescale == other.timescale &&
            sttsEntries == other.sttsEntries &&
            stscEntries == other.stscEntries &&
            sampleSizes.contentEquals(other.sampleSizes) &&
            chunkOffsets.contentEquals(other.chunkOffsets)
    }

    override fun hashCode(): Int {
        var result = trackId
        result = 31 * result + timescale.hashCode()
        result = 31 * result + sampleSizes.contentHashCode()
        result = 31 * result + chunkOffsets.contentHashCode()
        return result
    }
}

/**
 * Parsed top-level & `moov` metadata needed to immediately stream audio at any position
 * while deferring `stsz`, `udta` (`chpl`/`covr`), and QuickTime chapter sample downloads.
 */
data class LazyMp4Header(
    val movieTimescale: Long,
    val movieDurationUnits: Long,
    val durationUs: Long,
    val moovBox: BoxRange,
    val audioTrack: AudioTrackMeta,
    val chapterTrack: QuickTimeChapterTrackMeta?,
    val udtaBox: BoxRange?
)

/**
 * Exact byte location and presentation timing of a single AAC frame inside `mdat`.
 */
data class SampleLocation(
    val sampleIndex: Int,
    val byteOffset: Long,
    val sizeBytes: Int,
    val timeUs: Long,
    val durationUs: Long
)

/**
 * Signals that the remote file is not suitable for lazy M4B streaming (e.g. non-AAC codec,
 * fragmented MP4, complex edit list, or non-MP4 format) so [LazyM4bMediaSource] cleanly falls
 * back to Media3's standard [Mp4Extractor].
 */
class UnsupportedLazyMp4Exception(message: String) : Exception(message)
