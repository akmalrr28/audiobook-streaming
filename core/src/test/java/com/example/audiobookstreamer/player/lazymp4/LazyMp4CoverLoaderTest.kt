package com.example.audiobookstreamer.player.lazymp4

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

class LazyMp4CoverLoaderTest {

    private class MemoryReader(private val bytes: ByteArray) : ByteRangeReader {
        override val totalLength: Long = bytes.size.toLong()
        override fun readRange(offset: Long, length: Int): ByteArray {
            if (offset >= bytes.size || length <= 0) return ByteArray(0)
            val end = min(bytes.size.toLong(), offset + length.toLong()).toInt()
            return bytes.copyOfRange(offset.toInt(), end)
        }
    }

    @Test
    fun `extracts JPEG cover art from standard ISO FullBox meta ilst covr`() {
        val fakeJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01
        )
        val dataBox = box("data", intBytes(13) + intBytes(0) + fakeJpeg)
        val covrBox = box("covr", dataBox)
        val ilstBox = box("ilst", box("©nam", ByteArray(12)) + covrBox)
        val hdlrBox = box("hdlr", ByteArray(24))
        // ISO FullBox meta has 4-byte version/flags before children.
        val metaBox = box("meta", ByteArray(4) + hdlrBox + ilstBox)
        val udtaBox = box("udta", metaBox)

        val header = stubHeaderWithUdta(udtaBox.size.toLong())
        val extracted = LazyMp4CoverLoader.loadCoverBytes(header, PagedByteRangeReader(MemoryReader(udtaBox)))
        assertArrayEquals(fakeJpeg, extracted)
    }

    @Test
    fun `extracts PNG cover art from non-FullBox QuickTime meta`() {
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47,
            0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00
        )
        val dataBox = box("data", intBytes(14) + intBytes(0) + fakePng)
        val ilstBox = box("ilst", box("covr", dataBox))
        // Legacy QuickTime meta without 4-byte version/flags.
        val metaBox = box("meta", ilstBox)
        val udtaBox = box("udta", metaBox)

        val header = stubHeaderWithUdta(udtaBox.size.toLong())
        val extracted = LazyMp4CoverLoader.loadCoverBytes(header, MemoryReader(udtaBox))
        assertArrayEquals(fakePng, extracted)
    }

    @Test
    fun `returns null when udta has no covr box`() {
        val ilstBox = box("ilst", box("©nam", ByteArray(12)))
        val metaBox = box("meta", ByteArray(4) + ilstBox)
        val udtaBox = box("udta", metaBox)

        val header = stubHeaderWithUdta(udtaBox.size.toLong())
        assertNull(LazyMp4CoverLoader.loadCoverBytes(header, MemoryReader(udtaBox)))
    }

    private fun stubHeaderWithUdta(udtaSize: Long): LazyMp4Header {
        val dummyAudio = AudioTrackMeta(
            trackId = 1,
            timescale = 22_050,
            durationUnits = 22_050,
            editListMediaTimeOffset = 0L,
            channelCount = 2,
            sampleRate = 22_050,
            averageBitrate = 64_000,
            maxBitrate = 64_000,
            audioSpecificConfig = byteArrayOf(0x12, 0x10),
            sttsEntries = listOf(SttsEntry(1, 1024)),
            stscEntries = listOf(StscEntry(1, 1, 1)),
            constantSampleSize = 100,
            sampleCount = 1,
            stszEntriesOffset = 0L,
            chunkCount = 1,
            isCo64 = false,
            stcoEntriesOffset = 0L,
            eagerChunkOffsets = longArrayOf(0L)
        )
        return LazyMp4Header(
            movieTimescale = 1_000,
            movieDurationUnits = 1_000,
            durationUs = 1_000_000L,
            moovBox = BoxRange(0L, udtaSize),
            audioTrack = dummyAudio,
            chapterTrack = null,
            udtaBox = BoxRange(0L, udtaSize)
        )
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(8 + payload.size)
        buf.put(type.toByteArray(Charsets.ISO_8859_1))
        buf.put(payload)
        return buf.array()
    }

    private fun intBytes(value: Int): ByteArray {
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array()
    }
}
