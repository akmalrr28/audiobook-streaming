package com.example.audiobookstreamer.player.lazymp4

import com.example.audiobookstreamer.data.model.BookChapter
import com.example.audiobookstreamer.player.EmbeddedChapterExtractor
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import kotlin.math.min

/**
 * Loads embedded M4B chapters asynchronously AFTER audio playback starts, without touching
 * large cover art or audio payloads during cold start.
 *
 * Supports both Nero `chpl` inside `udta` and QuickTime chapter text tracks (`hdlr == "text"`).
 */
object LazyMp4ChapterLoader {

    private const val BOX_CHPL = 0x6368706c // 'chpl'
    private const val MAX_CHPL_BYTES = 512 * 1024
    private const val MAX_QT_BATCH_SPAN_BYTES = 256 * 1024

    @Throws(IOException::class)
    fun loadChapters(
        header: LazyMp4Header,
        reader: ByteRangeReader
    ): List<BookChapter> {
        val durationMs = (header.durationUs / 1_000L).coerceAtLeast(0L)

        // 1. Prefer Nero `chpl` inside `udta` (single tiny read, skips `meta`/`covr` completely).
        val udtaBox = header.udtaBox
        if (udtaBox != null) {
            val chplChapters = runCatching {
                loadNeroChplChapters(udtaBox, reader, durationMs)
            }.getOrDefault(emptyList())
            if (chplChapters.isNotEmpty()) {
                return chplChapters
            }
        }

        // 2. Fallback to QuickTime chapter text track (`hdlr == "text"`).
        val qtTrack = header.chapterTrack
        if (qtTrack != null) {
            val qtChapters = runCatching {
                loadQuickTimeChapters(qtTrack, reader, durationMs)
            }.getOrDefault(emptyList())
            if (qtChapters.isNotEmpty()) {
                return qtChapters
            }
        }

        return emptyList()
    }

    private fun loadNeroChplChapters(
        udtaBox: BoxRange,
        reader: ByteRangeReader,
        durationMs: Long
    ): List<BookChapter> {
        val chplBox = LazyMp4HeaderParser.findChildBox(reader, udtaBox, BOX_CHPL) ?: return emptyList()
        if (chplBox.payloadSize < 9L || chplBox.payloadSize > MAX_CHPL_BYTES) return emptyList()

        val data = reader.readFully(chplBox.payloadOffset, chplBox.payloadSize.toInt())
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val version = data[0].toInt() and 0xFF
        var pos = 4 // version + flags
        val count: Int
        if (version == 1) {
            if (data.size < 9) return emptyList()
            pos += 4 // unknown/reserved uint32 in Nero chpl v1
            count = data[pos++].toInt() and 0xFF
        } else {
            if (data.size < 5) return emptyList()
            count = data[pos++].toInt() and 0xFF
        }

        val rawChapters = ArrayList<EmbeddedChapterExtractor.RawChapter>(count)
        for (i in 0 until count) {
            if (pos + 9 > data.size) break
            val start100Ns = buf.getLong(pos)
            pos += 8
            val titleLen = data[pos++].toInt() and 0xFF
            if (pos + titleLen > data.size) break
            val title = String(data, pos, titleLen, Charsets.UTF_8)
            pos += titleLen
            val startMs = (start100Ns / 10_000L).coerceAtLeast(0L)
            rawChapters.add(
                EmbeddedChapterExtractor.RawChapter(
                    startTimeMs = startMs,
                    title = title
                )
            )
        }
        return EmbeddedChapterExtractor.normalizeChapters(rawChapters, durationMs)
    }

    private fun loadQuickTimeChapters(
        track: QuickTimeChapterTrackMeta,
        reader: ByteRangeReader,
        durationMs: Long
    ): List<BookChapter> {
        val sampleCount = track.sampleSizes.size
        if (sampleCount == 0 || track.chunkOffsets.isEmpty()) return emptyList()

        // Compute start time of each chapter sample from stts.
        val sampleStartMs = LongArray(sampleCount)
        var sIdx = 0
        var timeUnits = 0L
        for (entry in track.sttsEntries) {
            for (k in 0 until entry.sampleCount) {
                if (sIdx >= sampleCount) break
                sampleStartMs[sIdx] = (LazyMp4HeaderParser.scaleToMicros(timeUnits, track.timescale) / 1_000L)
                timeUnits += entry.sampleDelta.toLong()
                sIdx++
            }
        }

        // Compute byte offset of each chapter sample from stsc + stco.
        val sampleOffsets = LongArray(sampleCount)
        var curSample = 0
        var stscIdx = 0
        for (chunkZero in track.chunkOffsets.indices) {
            val chunkOne = chunkZero + 1
            while (stscIdx + 1 < track.stscEntries.size &&
                track.stscEntries[stscIdx + 1].firstChunk <= chunkOne
            ) {
                stscIdx++
            }
            val countInChunk = track.stscEntries[stscIdx].samplesPerChunk
            var offset = track.chunkOffsets[chunkZero]
            for (j in 0 until countInChunk) {
                if (curSample >= sampleCount) break
                sampleOffsets[curSample] = offset
                offset += track.sampleSizes[curSample].toLong()
                curSample++
            }
        }

        val minOffset = sampleOffsets.minOrNull() ?: return emptyList()
        val maxEnd = (0 until sampleCount).maxOf { sampleOffsets[it] + track.sampleSizes[it] }
        val span = maxEnd - minOffset

        val rawChapters = ArrayList<EmbeddedChapterExtractor.RawChapter>(sampleCount)
        if (span in 1L..MAX_QT_BATCH_SPAN_BYTES) {
            // Fast path: all chapter strings sit together (e.g. 3.78 KB at EOF) -> 1 single Range read!
            val block = reader.readRange(minOffset, span.toInt())
            for (i in 0 until sampleCount) {
                val relStart = (sampleOffsets[i] - minOffset).toInt()
                val size = track.sampleSizes[i]
                if (relStart >= 0 && relStart + size <= block.size) {
                    val title = decodeQuickTimeTextSample(block, relStart, size)
                    rawChapters.add(
                        EmbeddedChapterExtractor.RawChapter(
                            startTimeMs = sampleStartMs[i],
                            title = title
                        )
                    )
                }
            }
        } else {
            // Interleaved chapter samples scattered across mdat: read individually (bounded).
            for (i in 0 until sampleCount) {
                val size = track.sampleSizes[i]
                if (size <= 2 || size > 4096) continue
                val sampleBytes = reader.readRange(sampleOffsets[i], size)
                val title = decodeQuickTimeTextSample(sampleBytes, 0, sampleBytes.size)
                rawChapters.add(
                    EmbeddedChapterExtractor.RawChapter(
                        startTimeMs = sampleStartMs[i],
                        title = title
                    )
                )
            }
        }

        return EmbeddedChapterExtractor.normalizeChapters(rawChapters, durationMs)
    }

    internal fun decodeQuickTimeTextSample(data: ByteArray, offset: Int, length: Int): String {
        if (length < 2 || offset + 2 > data.size) return ""
        val declaredLen = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
        val avail = min(declaredLen, min(length - 2, data.size - offset - 2))
        if (avail <= 0) return ""
        val textStart = offset + 2

        // Handle UTF-16 BOM if present (0xFE 0xFF = BE, 0xFF 0xFE = LE).
        if (avail >= 2) {
            val b0 = data[textStart].toInt() and 0xFF
            val b1 = data[textStart + 1].toInt() and 0xFF
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(data, textStart + 2, avail - 2, Charset.forName("UTF-16BE")).trim()
            }
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(data, textStart + 2, avail - 2, Charset.forName("UTF-16LE")).trim()
            }
        }
        return String(data, textStart, avail, Charsets.UTF_8).trim()
    }
}
