package com.example.audiobookstreamer.player.lazymp4

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LazyMp4HeaderCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripsFullHeaderWithChaptersAndUdta() {
        val cache = LazyMp4HeaderCache(tempFolder.newFolder("headers"))
        val original = LazyMp4Header(
            movieTimescale = 1000L,
            movieDurationUnits = 3_600_000L,
            durationUs = 3_600_000_000L,
            moovBox = BoxRange(offset = 32L, size = 6_493_626L, headerSize = 8),
            audioTrack = AudioTrackMeta(
                trackId = 1,
                timescale = 22_050L,
                durationUnits = 79_380_000L,
                editListMediaTimeOffset = 1024L,
                channelCount = 2,
                sampleRate = 22_050,
                averageBitrate = 64_000,
                maxBitrate = 96_000,
                audioSpecificConfig = byteArrayOf(0x13, 0x90.toByte()),
                sttsEntries = listOf(SttsEntry(100_000, 1024), SttsEntry(1, 512)),
                stscEntries = listOf(StscEntry(1, 200, 1), StscEntry(500, 128, 1)),
                constantSampleSize = 0,
                sampleCount = 100_001,
                stszEntriesOffset = 123_456L,
                chunkCount = 3,
                isCo64 = false,
                stcoEntriesOffset = 4_761_843L,
                eagerChunkOffsets = longArrayOf(6_500_000L, 6_600_000L, 6_700_000L)
            ),
            chapterTrack = QuickTimeChapterTrackMeta(
                trackId = 2,
                timescale = 1000L,
                sttsEntries = listOf(SttsEntry(2, 1_800_000)),
                stscEntries = listOf(StscEntry(1, 1, 1)),
                sampleSizes = intArrayOf(12, 14),
                chunkOffsets = longArrayOf(6_500_010L, 6_600_010L)
            ),
            udtaBox = BoxRange(offset = 6_000_000L, size = 400_000L, headerSize = 8)
        )

        val bookId = "https://app.koofr.net/dav/Koofr/Audiobook/Demon%20in%20White.m4b"
        assertNull(cache.get(bookId))

        cache.put(bookId, original)
        val restored = cache.get(bookId)
        assertNotNull(restored)
        assertEquals(original, restored)

        cache.delete(bookId)
        assertNull(cache.get(bookId))
    }

    @Test
    fun roundTripsHeaderWithoutOptionalFields() {
        val cache = LazyMp4HeaderCache(tempFolder.newFolder("headers_min"))
        val original = LazyMp4Header(
            movieTimescale = 1000L,
            movieDurationUnits = 1000L,
            durationUs = 1_000_000L,
            moovBox = BoxRange(offset = 100L, size = 5000L, headerSize = 8),
            audioTrack = AudioTrackMeta(
                trackId = 1,
                timescale = 44_100L,
                durationUnits = 44_100L,
                editListMediaTimeOffset = 0L,
                channelCount = 1,
                sampleRate = 44_100,
                averageBitrate = 64_000,
                maxBitrate = 64_000,
                audioSpecificConfig = byteArrayOf(0x12, 0x08),
                sttsEntries = listOf(SttsEntry(43, 1024)),
                stscEntries = listOf(StscEntry(1, 43, 1)),
                constantSampleSize = 256,
                sampleCount = 43,
                stszEntriesOffset = 0L,
                chunkCount = 1,
                isCo64 = true,
                stcoEntriesOffset = 999L,
                eagerChunkOffsets = null
            ),
            chapterTrack = null,
            udtaBox = null
        )

        cache.put("book://test", original)
        assertEquals(original, cache.get("book://test"))
    }
}
