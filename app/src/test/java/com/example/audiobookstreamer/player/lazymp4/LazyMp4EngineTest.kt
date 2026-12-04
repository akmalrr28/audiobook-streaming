package com.example.audiobookstreamer.player.lazymp4

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

class LazyMp4EngineTest {

    private class InMemoryByteRangeReader(
        private val bytes: ByteArray
    ) : ByteRangeReader {
        var readCallCount: Int = 0
            private set
        var totalBytesRead: Long = 0L
            private set

        override val totalLength: Long = bytes.size.toLong()

        override fun readRange(offset: Long, length: Int): ByteArray {
            readCallCount++
            if (offset >= bytes.size || length <= 0) return ByteArray(0)
            val end = min(bytes.size.toLong(), offset + length.toLong()).toInt()
            val slice = bytes.copyOfRange(offset.toInt(), end)
            totalBytesRead += slice.size
            return slice
        }
    }

    @Test
    fun `faststart m4b skips huge stsz and cover art during header probe and indexes accurately`() {
        val sampleCount = 50_000
        val sampleSizes = IntArray(sampleCount) { 40 + (it % 25) }
        val chunkSizeSamples = 1_000 // 50 chunks
        val audioSpecificConfig = byteArrayOf(0x15, 0x10, 0x56, 0xE5.toByte(), 0xB8.toByte())

        val m4b = buildSyntheticM4b(
            faststart = true,
            useCo64 = false,
            sampleRate = 22_050,
            frameDelta = 2_048,
            sampleSizes = sampleSizes,
            chunkSizeSamples = chunkSizeSamples,
            audioSpecificConfig = audioSpecificConfig,
            coverArtPaddingBytes = 250_000,
            neroChapters = listOf(
                0L to "Intro",
                600_000L to "Chapter 1",
                1_800_000L to "Chapter 2"
            )
        )

        val rawReader = InMemoryByteRangeReader(m4b.bytes)
        val pagedReader = PagedByteRangeReader(rawReader, pageSizeBytes = 64 * 1024)

        val header = LazyMp4HeaderParser.parse(pagedReader)

        // Header probe MUST NOT download the 200 KB stsz payload or 250 KB cover art.
        assertTrue(
            "Expected lazy probe to read far less than moov (${header.moovBox.size}B), but read ${rawReader.totalBytesRead}B",
            rawReader.totalBytesRead < 160_000L
        )
        assertEquals("Expected exactly 2 bounded range requests during faststart probe (0..64K + stco)", 2, rawReader.readCallCount)

        assertEquals(22_050, header.audioTrack.sampleRate)
        assertEquals(2, header.audioTrack.channelCount)
        assertEquals(sampleCount, header.audioTrack.sampleCount)
        assertEquals(50, header.audioTrack.chunkCount)
        assertArrayEquals(audioSpecificConfig, header.audioTrack.audioSpecificConfig)

        val index = LazyMp4SampleIndex(header, pagedReader, stszPageSamples = 4_096)

        // Verify sample 0 hits RAM span (0 extra reads!), mid-book seek hits 1 single unsplit stsz read!
        val readsBeforeZero = rawReader.readCallCount
        val loc0 = index.getSampleLocation(0)
        assertEquals("Sample 0 stsz should reuse initial 64 KB header span", readsBeforeZero, rawReader.readCallCount)
        assertEquals(m4b.expectedSampleOffsets[0], loc0.byteOffset)
        assertEquals(sampleSizes[0], loc0.sizeBytes)
        assertEquals(0L, loc0.timeUs)

        val readsBeforeMid = rawReader.readCallCount
        val midIdx = 25_123
        val locMid = index.getSampleLocation(midIdx)
        assertEquals("Mid-book seek should issue exactly 1 unsplit stsz Range request", readsBeforeMid + 1, rawReader.readCallCount)
        assertEquals(m4b.expectedSampleOffsets[midIdx], locMid.byteOffset)
        assertEquals(sampleSizes[midIdx], locMid.sizeBytes)

        // Sequential continuation across chunk boundary (25_999 -> 26_000).
        val locBeforeBoundary = index.getSampleLocation(25_999)
        assertEquals(m4b.expectedSampleOffsets[25_999], locBeforeBoundary.byteOffset)
        val locAtBoundary = index.getSampleLocation(26_000)
        assertEquals(m4b.expectedSampleOffsets[26_000], locAtBoundary.byteOffset)
        assertEquals(sampleSizes[26_000], locAtBoundary.sizeBytes)

        // Time <-> sample round-trip.
        val midTimeUs = index.sampleTimeUs(midIdx)
        assertEquals(midIdx, index.sampleIndexForTimeUs(midTimeUs))

        // Background Nero chpl chapter loading skips cover art and returns all 3 chapters.
        val bytesBeforeChapters = rawReader.totalBytesRead
        val chapters = LazyMp4ChapterLoader.loadChapters(header, pagedReader)
        assertEquals(3, chapters.size)
        assertEquals("Intro", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Chapter 1", chapters[1].title)
        assertEquals(600_000L, chapters[1].startMs)
        assertEquals("Chapter 2", chapters[2].title)
        assertEquals(1_800_000L, chapters[2].startMs)
        assertTrue(
            "Chapter load should skip 250 KB cover art",
            (rawReader.totalBytesRead - bytesBeforeChapters) < 150_000L
        )
    }

    @Test
    fun `non-faststart m4b with co64 and QuickTime chapter track skips mdat during probe`() {
        val sampleSizes = IntArray(400) { 64 }
        val m4b = buildSyntheticM4b(
            faststart = false,
            useCo64 = true,
            sampleRate = 44_100,
            frameDelta = 1_024,
            sampleSizes = sampleSizes,
            chunkSizeSamples = 100,
            audioSpecificConfig = byteArrayOf(0x12, 0x10),
            coverArtPaddingBytes = 0,
            neroChapters = emptyList(),
            quickTimeChapters = listOf(
                0L to "Prologue",
                4_000L to "Part One"
            )
        )

        val rawReader = InMemoryByteRangeReader(m4b.bytes)
        val pagedReader = PagedByteRangeReader(rawReader, pageSizeBytes = 16 * 1024)
        val header = LazyMp4HeaderParser.parse(pagedReader)

        assertTrue(header.audioTrack.isCo64)
        assertEquals(400, header.audioTrack.sampleCount)
        val index = LazyMp4SampleIndex(header, pagedReader)
        assertEquals(m4b.expectedSampleOffsets[0], index.getSampleLocation(0).byteOffset)
        assertEquals(m4b.expectedSampleOffsets[250], index.getSampleLocation(250).byteOffset)

        val chapters = LazyMp4ChapterLoader.loadChapters(header, pagedReader)
        assertEquals(2, chapters.size)
        assertEquals("Prologue", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals("Part One", chapters[1].title)
        assertEquals(4_000L, chapters[1].startMs)
    }

    @Test
    fun `QuickTime text decoder handles UTF-8 and UTF-16BE BOM`() {
        val utf8 = byteArrayOf(0x00, 0x05) + "Hello".toByteArray(Charsets.UTF_8)
        assertEquals("Hello", LazyMp4ChapterLoader.decodeQuickTimeTextSample(utf8, 0, utf8.size))

        val utf16BePayload = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            "Ch 1".toByteArray(Charsets.UTF_16BE)
        val utf16Be = byteArrayOf(0x00, utf16BePayload.size.toByte()) + utf16BePayload
        assertEquals("Ch 1", LazyMp4ChapterLoader.decodeQuickTimeTextSample(utf16Be, 0, utf16Be.size))
    }

    @Test
    fun `fragmented mp4 and non-mp4 trigger clean UnsupportedLazyMp4Exception fallback`() {
        // Non-MP4 bytes (ID3 MP3 header).
        val mp3Reader = InMemoryByteRangeReader("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000hello".toByteArray())
        try {
            LazyMp4HeaderParser.parse(mp3Reader)
            fail("Expected UnsupportedLazyMp4Exception for non-MP4")
        } catch (_: UnsupportedLazyMp4Exception) {
            // Expected
        }

        // Fragmented MP4 containing mvex inside moov.
        val ftyp = box("ftyp", "M4B ".toByteArray() + ByteArray(4))
        val mvex = box("mvex", ByteArray(8))
        val moov = box("moov", mvex)
        val fmp4Reader = InMemoryByteRangeReader(ftyp + moov)
        try {
            LazyMp4HeaderParser.parse(fmp4Reader)
            fail("Expected UnsupportedLazyMp4Exception for fragmented MP4")
        } catch (_: UnsupportedLazyMp4Exception) {
            // Expected
        }
    }

    @Test
    fun `PagedByteRangeReader coalesces small reads within same page`() {
        val data = ByteArray(128 * 1024) { (it and 0xFF).toByte() }
        val raw = InMemoryByteRangeReader(data)
        val paged = PagedByteRangeReader(raw, pageSizeBytes = 64 * 1024)

        val a = paged.readRange(0, 16)
        val b = paged.readRange(100, 32)
        val c = paged.readRange(60_000, 64)

        assertEquals(1, raw.readCallCount)
        assertArrayEquals(data.copyOfRange(0, 16), a)
        assertArrayEquals(data.copyOfRange(100, 132), b)
        assertArrayEquals(data.copyOfRange(60_000, 60_064), c)
    }

    // --- Synthetic MP4/M4B Builder Helpers ---

    private data class SyntheticM4b(
        val bytes: ByteArray,
        val expectedSampleOffsets: LongArray
    )

    private fun buildSyntheticM4b(
        faststart: Boolean,
        useCo64: Boolean,
        sampleRate: Int,
        frameDelta: Int,
        sampleSizes: IntArray,
        chunkSizeSamples: Int,
        audioSpecificConfig: ByteArray,
        coverArtPaddingBytes: Int,
        neroChapters: List<Pair<Long, String>>,
        quickTimeChapters: List<Pair<Long, String>> = emptyList()
    ): SyntheticM4b {
        val ftyp = box("ftyp", "M4B \u0000\u0000\u0000\u0000M4B isom".toByteArray(Charsets.ISO_8859_1))

        // Audio bytes inside mdat.
        val audioPayloadSize = sampleSizes.sum()
        val qtSampleBlobs = quickTimeChapters.map { (_, title) ->
            val utf8 = title.toByteArray(Charsets.UTF_8)
            byteArrayOf(((utf8.size ushr 8) and 0xFF).toByte(), (utf8.size and 0xFF).toByte()) + utf8
        }
        val qtTotalBytes = qtSampleBlobs.sumOf { it.size }
        val mdatPayload = ByteArray(audioPayloadSize + qtTotalBytes)
        var qtPos = audioPayloadSize
        val qtRelOffsets = LongArray(qtSampleBlobs.size)
        for (i in qtSampleBlobs.indices) {
            qtRelOffsets[i] = qtPos.toLong()
            System.arraycopy(qtSampleBlobs[i], 0, mdatPayload, qtPos, qtSampleBlobs[i].size)
            qtPos += qtSampleBlobs[i].size
        }
        val mdat = box("mdat", mdatPayload)

        val chunkCount = (sampleSizes.size + chunkSizeSamples - 1) / chunkSizeSamples
        val chunkRelOffsets = LongArray(chunkCount)
        var running = 0L
        for (c in 0 until chunkCount) {
            chunkRelOffsets[c] = running
            val start = c * chunkSizeSamples
            val end = min(sampleSizes.size, start + chunkSizeSamples)
            for (s in start until end) {
                running += sampleSizes[s]
            }
        }

        fun buildMoov(mdatDataStartOffset: Long): ByteArray {
            val totalUnits = sampleSizes.size.toLong() * frameDelta.toLong()
            val durationMs = (totalUnits * 1_000L) / sampleRate.toLong()
            val mvhd = buildMvhd(timescale = 1_000, duration = durationMs.toInt())
            val tkhd = buildTkhd(trackId = 1)
            val mdhd = buildMdhd(timescale = sampleRate, duration = totalUnits)
            val hdlr = buildHdlr("soun")
            val stsd = buildStsdMp4a(channelCount = 2, sampleRate = sampleRate, asc = audioSpecificConfig)
            val stts = buildStts(listOf(sampleSizes.size to frameDelta))
            val stscEntries = mutableListOf(Triple(1, chunkSizeSamples, 1))
            val remainder = sampleSizes.size % chunkSizeSamples
            if (remainder != 0) {
                stscEntries.add(Triple(chunkCount, remainder, 1))
            }
            val stsc = buildStsc(stscEntries)
            val stsz = buildStsz(sampleSizes)
            val absChunkOffsets = LongArray(chunkCount) { mdatDataStartOffset + chunkRelOffsets[it] }
            val stco = if (useCo64) buildCo64(absChunkOffsets) else buildStco(absChunkOffsets)

            val stbl = box("stbl", stsd + stts + stsc + stsz + stco)
            val minf = box("minf", stbl)
            val mdia = box("mdia", mdhd + hdlr + minf)
            val audioTrak = box("trak", tkhd + mdia)

            val qtTrak = if (quickTimeChapters.isNotEmpty()) {
                val qtDurations = quickTimeChapters.mapIndexed { idx, (startMs, _) ->
                    val nextStart = quickTimeChapters.getOrNull(idx + 1)?.first ?: durationMs
                    1 to (nextStart - startMs).coerceAtLeast(1L).toInt()
                }
                val qtOffsets = LongArray(qtSampleBlobs.size) { mdatDataStartOffset + qtRelOffsets[it] }
                val qtStbl = box(
                    "stbl",
                    buildStts(qtDurations) +
                        buildStsc(listOf(Triple(1, 1, 1))) +
                        buildStsz(IntArray(qtSampleBlobs.size) { qtSampleBlobs[it].size }) +
                        if (useCo64) buildCo64(qtOffsets) else buildStco(qtOffsets)
                )
                val qtMdia = box("mdia", buildMdhd(1_000, durationMs) + buildHdlr("text") + box("minf", qtStbl))
                box("trak", buildTkhd(2) + qtMdia)
            } else {
                ByteArray(0)
            }

            val udtaChildren = ByteArrayOutputStream()
            if (coverArtPaddingBytes > 0) {
                udtaChildren.write(box("meta", ByteArray(4 + coverArtPaddingBytes)))
            }
            if (neroChapters.isNotEmpty()) {
                udtaChildren.write(buildChpl(neroChapters))
            }
            val udta = if (udtaChildren.size() > 0) box("udta", udtaChildren.toByteArray()) else ByteArray(0)

            return box("moov", mvhd + audioTrak + qtTrak + udta)
        }

        val finalBytes: ByteArray
        val mdatDataStart: Long
        if (faststart) {
            val probeMoov = buildMoov(0L)
            mdatDataStart = ftyp.size.toLong() + probeMoov.size.toLong() + 8L
            val realMoov = buildMoov(mdatDataStart)
            finalBytes = ftyp + realMoov + mdat
        } else {
            mdatDataStart = ftyp.size.toLong() + 8L
            val realMoov = buildMoov(mdatDataStart)
            finalBytes = ftyp + mdat + realMoov
        }

        val expectedOffsets = LongArray(sampleSizes.size)
        var off = mdatDataStart
        for (i in sampleSizes.indices) {
            expectedOffsets[i] = off
            off += sampleSizes[i]
        }
        return SyntheticM4b(finalBytes, expectedOffsets)
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val buf = ByteBuffer.allocate(8 + payload.size).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(8 + payload.size)
        buf.put(type.toByteArray(Charsets.ISO_8859_1))
        buf.put(payload)
        return buf.array()
    }

    private fun buildMvhd(timescale: Int, duration: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0) // version 0
        buf.putInt(0) // creation
        buf.putInt(0) // mod
        buf.putInt(timescale)
        buf.putInt(duration)
        buf.putInt(0x00010000) // rate 1.0
        return box("mvhd", buf.array())
    }

    private fun buildTkhd(trackId: Int): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0) // version 0
        buf.putInt(0)
        buf.putInt(0)
        buf.putInt(trackId)
        buf.putInt(0)
        buf.putInt(0)
        return box("tkhd", buf.array())
    }

    private fun buildMdhd(timescale: Int, duration: Long): ByteArray {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x01000000) // version 1
        buf.putLong(0L)
        buf.putLong(0L)
        buf.putInt(timescale)
        buf.putLong(duration)
        return box("mdhd", buf.array())
    }

    private fun buildHdlr(handler: String): ByteArray {
        val buf = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(0)
        buf.put(handler.toByteArray(Charsets.ISO_8859_1))
        return box("hdlr", buf.array())
    }

    private fun buildStsdMp4a(channelCount: Int, sampleRate: Int, asc: ByteArray): ByteArray {
        val esdsPayload = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 0)) // version/flags
            write(0x03) // ES_DescrTag
            write(20 + asc.size)
            write(byteArrayOf(0, 1, 0)) // ES_ID + flags
            write(0x04) // DecoderConfigDescrTag
            write(15 + asc.size)
            write(0x40) // MPEG-4 Audio (AAC)
            write(0x15)
            write(byteArrayOf(0, 0, 0))
            write(byteArrayOf(0, 0, 0xFA.toByte(), 0)) // maxBitrate 64000
            write(byteArrayOf(0, 0, 0xFA.toByte(), 0)) // avgBitrate 64000
            write(0x05) // DecSpecificInfoTag
            write(asc.size)
            write(asc)
        }.toByteArray()
        val esds = box("esds", esdsPayload)

        val mp4aPayload = ByteBuffer.allocate(28 + esds.size).order(ByteOrder.BIG_ENDIAN)
        mp4aPayload.put(ByteArray(6)) // reserved
        mp4aPayload.putShort(1) // data_ref_index
        mp4aPayload.put(ByteArray(8)) // reserved
        mp4aPayload.putShort(channelCount.toShort())
        mp4aPayload.putShort(16) // sampleSize
        mp4aPayload.putInt(0)
        mp4aPayload.putInt(sampleRate shl 16)
        mp4aPayload.put(esds)
        val mp4a = box("mp4a", mp4aPayload.array())

        val stsdPayload = ByteBuffer.allocate(8 + mp4a.size).order(ByteOrder.BIG_ENDIAN)
        stsdPayload.putInt(0)
        stsdPayload.putInt(1)
        stsdPayload.put(mp4a)
        return box("stsd", stsdPayload.array())
    }

    private fun buildStts(entries: List<Pair<Int, Int>>): ByteArray {
        val buf = ByteBuffer.allocate(8 + entries.size * 8).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(entries.size)
        for ((cnt, delta) in entries) {
            buf.putInt(cnt)
            buf.putInt(delta)
        }
        return box("stts", buf.array())
    }

    private fun buildStsc(entries: List<Triple<Int, Int, Int>>): ByteArray {
        val buf = ByteBuffer.allocate(8 + entries.size * 12).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(entries.size)
        for ((fc, spc, sdi) in entries) {
            buf.putInt(fc)
            buf.putInt(spc)
            buf.putInt(sdi)
        }
        return box("stsc", buf.array())
    }

    private fun buildStsz(sizes: IntArray): ByteArray {
        val buf = ByteBuffer.allocate(12 + sizes.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(0) // variable sample size
        buf.putInt(sizes.size)
        for (s in sizes) buf.putInt(s)
        return box("stsz", buf.array())
    }

    private fun buildStco(offsets: LongArray): ByteArray {
        val buf = ByteBuffer.allocate(8 + offsets.size * 4).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(offsets.size)
        for (o in offsets) buf.putInt(o.toInt())
        return box("stco", buf.array())
    }

    private fun buildCo64(offsets: LongArray): ByteArray {
        val buf = ByteBuffer.allocate(8 + offsets.size * 8).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putInt(offsets.size)
        for (o in offsets) buf.putLong(o)
        return box("co64", buf.array())
    }

    private fun buildChpl(chapters: List<Pair<Long, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(1, 0, 0, 0)) // version 1 + flags
        out.write(byteArrayOf(0, 0, 0, 0)) // reserved uint32
        out.write(chapters.size)
        val tsBuf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        for ((startMs, title) in chapters) {
            tsBuf.clear()
            tsBuf.putLong(startMs * 10_000L) // 100-ns units
            out.write(tsBuf.array())
            val utf8 = title.toByteArray(Charsets.UTF_8)
            out.write(utf8.size)
            out.write(utf8)
        }
        return box("chpl", out.toByteArray())
    }
}
