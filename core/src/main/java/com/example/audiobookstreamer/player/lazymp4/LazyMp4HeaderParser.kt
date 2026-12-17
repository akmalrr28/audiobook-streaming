package com.example.audiobookstreamer.player.lazymp4

import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin MP4/M4B box-tree parser that reads only box headers and tiny metadata tables
 * (`mvhd`, `mdhd`, `stsd`/`esds`, `stts`, `stsc`, `stco`) while skipping huge `stsz`, `udta`,
 * and `mdat` payloads via bounded byte-range reads.
 */
object LazyMp4HeaderParser {

    private const val BOX_FTYP = 0x66747970 // 'ftyp'
    private const val BOX_MOOV = 0x6d6f6f76 // 'moov'
    private const val BOX_MVEX = 0x6d766578 // 'mvex' (fragmented MP4 marker)
    private const val BOX_MVHD = 0x6d766864 // 'mvhd'
    private const val BOX_TRAK = 0x7472616b // 'trak'
    private const val BOX_TKHD = 0x746b6864 // 'tkhd'
    private const val BOX_EDTS = 0x65647473 // 'edts'
    private const val BOX_ELST = 0x656c7374 // 'elst'
    private const val BOX_MDIA = 0x6d646961 // 'mdia'
    private const val BOX_MDHD = 0x6d646864 // 'mdhd'
    private const val BOX_HDLR = 0x68646c72 // 'hdlr'
    private const val BOX_MINF = 0x6d696e66 // 'minf'
    private const val BOX_STBL = 0x7374626c // 'stbl'
    private const val BOX_STSD = 0x73747364 // 'stsd'
    private const val BOX_MP4A = 0x6d703461 // 'mp4a'
    private const val BOX_ESDS = 0x65736473 // 'esds'
    private const val BOX_STTS = 0x73747473 // 'stts'
    private const val BOX_STSC = 0x73747363 // 'stsc'
    private const val BOX_STSZ = 0x7374737a // 'stsz'
    private const val BOX_STCO = 0x7374636f // 'stco'
    private const val BOX_CO64 = 0x636f3634 // 'co64'
    private const val BOX_TREF = 0x74726566 // 'tref'
    private const val BOX_CHAP = 0x63686170 // 'chap'
    private const val BOX_UDTA = 0x75647461 // 'udta'

    private const val HANDLER_SOUN = 0x736f756e // 'soun'
    private const val HANDLER_TEXT = 0x74657874 // 'text'
    private const val HANDLER_SBTL = 0x7362746c // 'sbtl'

    private const val MAX_TOP_LEVEL_BOXES = 64
    private const val MAX_STTS_ENTRIES = 2_048
    private const val MAX_STSC_ENTRIES = 65_536
    private const val MAX_EAGER_STCO_ENTRIES = 65_536
    private const val MAX_CHAPTER_TRACK_SAMPLES = 4_096

    @Throws(IOException::class, UnsupportedLazyMp4Exception::class)
    fun parse(reader: ByteRangeReader): LazyMp4Header {
        val moovBox = findMoovBox(reader)
            ?: throw UnsupportedLazyMp4Exception("No moov box found")

        var movieTimescale = 0L
        var movieDurationUnits = 0L
        var audioTrack: AudioTrackMeta? = null
        var chapterRefTrackId: Int? = null
        val textTracks = mutableListOf<QuickTimeChapterTrackMeta>()
        var udtaBox: BoxRange? = null

        var pos = moovBox.payloadOffset
        val moovEnd = moovBox.endOffset

        while (pos + 8L <= moovEnd) {
            val (type, box) = readBoxHeader(reader, pos, moovEnd) ?: break
            when (type) {
                BOX_MVEX -> throw UnsupportedLazyMp4Exception("Fragmented MP4 (mvex) uses standard extractor")
                BOX_MVHD -> {
                    val mvhd = parseMvhd(reader, box)
                    movieTimescale = mvhd.first
                    movieDurationUnits = mvhd.second
                }
                BOX_TRAK -> {
                    val parsedTrak = parseTrak(reader, box)
                    when (parsedTrak) {
                        is ParsedTrak.Audio -> {
                            if (audioTrack == null) {
                                audioTrack = parsedTrak.meta
                                chapterRefTrackId = parsedTrak.chapterRefTrackId
                            }
                        }
                        is ParsedTrak.ChapterText -> {
                            textTracks.add(parsedTrak.meta)
                        }
                        ParsedTrak.Other -> Unit
                    }
                }
                BOX_UDTA -> {
                    if (udtaBox == null) {
                        udtaBox = box
                    }
                }
            }
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }

        val resolvedAudio = audioTrack
            ?: throw UnsupportedLazyMp4Exception("No supported AAC audio track found in moov")

        val selectedChapterTrack = if (chapterRefTrackId != null) {
            textTracks.firstOrNull { it.trackId == chapterRefTrackId } ?: textTracks.firstOrNull()
        } else {
            textTracks.firstOrNull()
        }

        val audioDurationUs = if (resolvedAudio.timescale > 0L && resolvedAudio.durationUnits > 0L) {
            scaleToMicros(resolvedAudio.durationUnits, resolvedAudio.timescale)
        } else {
            0L
        }
        val movieDurationUs = if (movieTimescale > 0L && movieDurationUnits > 0L) {
            scaleToMicros(movieDurationUnits, movieTimescale)
        } else {
            0L
        }
        val computedSttsUs = computeDurationUsFromStts(resolvedAudio.sttsEntries, resolvedAudio.timescale)
        val durationUs = when {
            audioDurationUs > 0L -> audioDurationUs
            movieDurationUs > 0L -> movieDurationUs
            computedSttsUs > 0L -> computedSttsUs
            else -> throw UnsupportedLazyMp4Exception("Unable to determine audiobook duration")
        }

        return LazyMp4Header(
            movieTimescale = movieTimescale,
            movieDurationUnits = movieDurationUnits,
            durationUs = durationUs,
            moovBox = moovBox,
            audioTrack = resolvedAudio,
            chapterTrack = selectedChapterTrack,
            udtaBox = udtaBox
        )
    }

    private fun findMoovBox(reader: ByteRangeReader): BoxRange? {
        var pos = 0L
        var sawFtyp = false
        for (i in 0 until MAX_TOP_LEVEL_BOXES) {
            val totalLen = reader.totalLength
            if (totalLen > 0L && pos + 8L > totalLen) break
            val header = try {
                readBoxHeader(reader, pos, totalLen)
            } catch (_: EOFException) {
                break
            } ?: break
            val (type, box) = header
            if (i == 0 && type != BOX_FTYP && type != BOX_MOOV) {
                throw UnsupportedLazyMp4Exception("Not an MP4/M4B container (first box=0x${type.toString(16)})")
            }
            if (type == BOX_FTYP) {
                sawFtyp = true
            }
            if (type == BOX_MOOV) {
                return box
            }
            if (box.size <= 0L || box.endOffset <= pos) break
            pos = box.endOffset
        }
        if (!sawFtyp) {
            throw UnsupportedLazyMp4Exception("Missing ftyp box")
        }
        return null
    }

    private sealed interface ParsedTrak {
        data class Audio(val meta: AudioTrackMeta, val chapterRefTrackId: Int?) : ParsedTrak
        data class ChapterText(val meta: QuickTimeChapterTrackMeta) : ParsedTrak
        data object Other : ParsedTrak
    }

    private fun parseTrak(reader: ByteRangeReader, trakBox: BoxRange): ParsedTrak {
        var trackId = 0
        var editMediaTimeOffset = 0L
        var parsedMdia: ParsedTrak? = null
        var pendingMdiaBox: BoxRange? = null
        var chapterRefTrackId: Int? = null

        var pos = trakBox.payloadOffset
        val end = trakBox.endOffset
        while (pos + 8L <= end) {
            val (type, box) = readBoxHeader(reader, pos, end) ?: break
            when (type) {
                BOX_TKHD -> trackId = parseTkhdTrackId(reader, box)
                BOX_EDTS -> editMediaTimeOffset = parseEdtsMediaTimeOffset(reader, box)
                BOX_MDIA -> {
                    // Parse `mdia` immediately BEFORE advancing past `mdia.endOffset` to `tref`.
                    // This ensures reading `stco` near the end of `mdia` populates the 64 KB
                    // read-ahead span that already covers `tref`, the chapter `trak`, and `udta`
                    // in a single forward HTTP Range request (avoiding a backward read!).
                    if (trackId != 0) {
                        parsedMdia = parseMdia(reader, box, trackId, editMediaTimeOffset, null)
                    } else {
                        pendingMdiaBox = box
                    }
                }
                BOX_TREF -> chapterRefTrackId = parseTrefChapterTrackId(reader, box)
            }
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }

        val resolved = parsedMdia
            ?: pendingMdiaBox?.let { parseMdia(reader, it, trackId, editMediaTimeOffset, chapterRefTrackId) }
            ?: return ParsedTrak.Other

        return when (resolved) {
            is ParsedTrak.Audio -> resolved.copy(
                chapterRefTrackId = chapterRefTrackId ?: resolved.chapterRefTrackId
            )
            else -> resolved
        }
    }

    private fun parseMdia(
        reader: ByteRangeReader,
        mdiaBox: BoxRange,
        trackId: Int,
        editMediaTimeOffset: Long,
        chapterRefTrackId: Int?
    ): ParsedTrak {
        var timescale = 0L
        var durationUnits = 0L
        var handlerType = 0
        var minfBox: BoxRange? = null

        var pos = mdiaBox.payloadOffset
        val end = mdiaBox.endOffset
        while (pos + 8L <= end) {
            val (type, box) = readBoxHeader(reader, pos, end) ?: break
            when (type) {
                BOX_MDHD -> {
                    val mdhd = parseMdhd(reader, box)
                    timescale = mdhd.first
                    durationUnits = mdhd.second
                }
                BOX_HDLR -> handlerType = parseHdlrType(reader, box)
                BOX_MINF -> minfBox = box
            }
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }

        val minf = minfBox ?: return ParsedTrak.Other
        val stblBox = findChildBox(reader, minf, BOX_STBL) ?: return ParsedTrak.Other

        return when (handlerType) {
            HANDLER_SOUN -> {
                val audioMeta = parseAudioStbl(
                    reader = reader,
                    stblBox = stblBox,
                    trackId = trackId,
                    timescale = timescale,
                    durationUnits = durationUnits,
                    editMediaTimeOffset = editMediaTimeOffset
                )
                ParsedTrak.Audio(audioMeta, chapterRefTrackId)
            }
            HANDLER_TEXT, HANDLER_SBTL -> {
                val chapterMeta = parseChapterTextStbl(
                    reader = reader,
                    stblBox = stblBox,
                    trackId = trackId,
                    timescale = timescale
                )
                if (chapterMeta != null) ParsedTrak.ChapterText(chapterMeta) else ParsedTrak.Other
            }
            else -> ParsedTrak.Other
        }
    }

    private fun parseAudioStbl(
        reader: ByteRangeReader,
        stblBox: BoxRange,
        trackId: Int,
        timescale: Long,
        durationUnits: Long,
        editMediaTimeOffset: Long
    ): AudioTrackMeta {
        var stsdInfo: StsdAacInfo? = null
        var sttsEntries: List<SttsEntry>? = null
        var stscEntries: List<StscEntry>? = null
        var constantSampleSize = 0
        var sampleCount = -1
        var stszEntriesOffset = -1L
        var chunkCount = -1
        var isCo64 = false
        var stcoEntriesOffset = -1L
        var eagerChunkOffsets: LongArray? = null

        var pos = stblBox.payloadOffset
        val end = stblBox.endOffset
        while (pos + 8L <= end) {
            val (type, box) = readBoxHeader(reader, pos, end) ?: break
            when (type) {
                BOX_STSD -> stsdInfo = parseStsdAac(reader, box)
                BOX_STTS -> sttsEntries = parseStts(reader, box)
                BOX_STSC -> stscEntries = parseStsc(reader, box)
                BOX_STSZ -> {
                    // Read ONLY the 12-byte stsz header (version/flags + sample_size + sample_count).
                    // Skip the megabytes of sample size entries!
                    if (box.payloadSize < 12L) {
                        throw UnsupportedLazyMp4Exception("Malformed stsz box")
                    }
                    val hdr = reader.readFully(box.payloadOffset, 12)
                    val buf = bigEndian(hdr)
                    buf.int // version + flags
                    constantSampleSize = buf.int
                    sampleCount = buf.int
                    stszEntriesOffset = box.payloadOffset + 12L
                    if (sampleCount <= 0) {
                        throw UnsupportedLazyMp4Exception("Empty audio track (sampleCount=$sampleCount)")
                    }
                }
                BOX_STCO, BOX_CO64 -> {
                    if (box.payloadSize < 8L) {
                        throw UnsupportedLazyMp4Exception("Malformed stco/co64 box")
                    }
                    isCo64 = (type == BOX_CO64)
                    val hdr = reader.readFully(box.payloadOffset, 8)
                    val buf = bigEndian(hdr)
                    buf.int // version + flags
                    chunkCount = buf.int
                    stcoEntriesOffset = box.payloadOffset + 8L
                    if (chunkCount <= 0) {
                        throw UnsupportedLazyMp4Exception("Empty chunk offset table")
                    }
                    val entryBytes = if (isCo64) 8 else 4
                    if (chunkCount <= MAX_EAGER_STCO_ENTRIES) {
                        val tableBytes = reader.readFully(stcoEntriesOffset, chunkCount * entryBytes)
                        val tableBuf = bigEndian(tableBytes)
                        val offsets = LongArray(chunkCount)
                        if (isCo64) {
                            for (i in 0 until chunkCount) {
                                offsets[i] = tableBuf.long
                            }
                        } else {
                            for (i in 0 until chunkCount) {
                                offsets[i] = tableBuf.int.toLong() and 0xFFFFFFFFL
                            }
                        }
                        eagerChunkOffsets = offsets
                    }
                }
            }
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }

        val resolvedStsd = stsdInfo
            ?: throw UnsupportedLazyMp4Exception("Audio track is not AAC (mp4a/esds missing)")
        val resolvedStts = sttsEntries?.takeIf { it.isNotEmpty() }
            ?: throw UnsupportedLazyMp4Exception("Missing audio stts table")
        val resolvedStsc = stscEntries?.takeIf { it.isNotEmpty() }
            ?: throw UnsupportedLazyMp4Exception("Missing audio stsc table")
        if (sampleCount <= 0 || stszEntriesOffset < 0L) {
            throw UnsupportedLazyMp4Exception("Missing audio stsz table")
        }
        if (chunkCount <= 0 || stcoEntriesOffset < 0L) {
            throw UnsupportedLazyMp4Exception("Missing audio stco/co64 table")
        }

        return AudioTrackMeta(
            trackId = trackId,
            timescale = timescale.takeIf { it > 0L } ?: resolvedStsd.sampleRate.toLong(),
            durationUnits = durationUnits,
            editListMediaTimeOffset = editMediaTimeOffset,
            channelCount = resolvedStsd.channelCount,
            sampleRate = resolvedStsd.sampleRate,
            averageBitrate = resolvedStsd.averageBitrate,
            maxBitrate = resolvedStsd.maxBitrate,
            audioSpecificConfig = resolvedStsd.audioSpecificConfig,
            sttsEntries = resolvedStts,
            stscEntries = resolvedStsc,
            constantSampleSize = constantSampleSize,
            sampleCount = sampleCount,
            stszEntriesOffset = stszEntriesOffset,
            chunkCount = chunkCount,
            isCo64 = isCo64,
            stcoEntriesOffset = stcoEntriesOffset,
            eagerChunkOffsets = eagerChunkOffsets
        )
    }

    private fun parseChapterTextStbl(
        reader: ByteRangeReader,
        stblBox: BoxRange,
        trackId: Int,
        timescale: Long
    ): QuickTimeChapterTrackMeta? {
        if (timescale <= 0L) return null
        var sttsEntries: List<SttsEntry> = emptyList()
        var stscEntries: List<StscEntry> = emptyList()
        var sampleSizes: IntArray? = null
        var chunkOffsets: LongArray? = null

        var pos = stblBox.payloadOffset
        val end = stblBox.endOffset
        while (pos + 8L <= end) {
            val (type, box) = readBoxHeader(reader, pos, end) ?: break
            when (type) {
                BOX_STTS -> {
                    sttsEntries = runCatching { parseStts(reader, box) }.getOrDefault(emptyList())
                }
                BOX_STSC -> {
                    stscEntries = runCatching { parseStsc(reader, box) }.getOrDefault(emptyList())
                }
                BOX_STSZ -> {
                    if (box.payloadSize >= 12L) {
                        val hdr = reader.readFully(box.payloadOffset, 12)
                        val buf = bigEndian(hdr)
                        buf.int
                        val constSize = buf.int
                        val count = buf.int
                        if (count in 1..MAX_CHAPTER_TRACK_SAMPLES) {
                            sampleSizes = if (constSize > 0) {
                                IntArray(count) { constSize }
                            } else {
                                val data = reader.readFully(box.payloadOffset + 12L, count * 4)
                                val db = bigEndian(data)
                                IntArray(count) { db.int }
                            }
                        }
                    }
                }
                BOX_STCO, BOX_CO64 -> {
                    if (box.payloadSize >= 8L) {
                        val is64 = (type == BOX_CO64)
                        val hdr = reader.readFully(box.payloadOffset, 8)
                        val buf = bigEndian(hdr)
                        buf.int
                        val count = buf.int
                        if (count in 1..MAX_CHAPTER_TRACK_SAMPLES) {
                            val entryBytes = if (is64) 8 else 4
                            val data = reader.readFully(box.payloadOffset + 8L, count * entryBytes)
                            val db = bigEndian(data)
                            chunkOffsets = if (is64) {
                                LongArray(count) { db.long }
                            } else {
                                LongArray(count) { db.int.toLong() and 0xFFFFFFFFL }
                            }
                        }
                    }
                }
            }
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }

        val sizes = sampleSizes ?: return null
        val offsets = chunkOffsets ?: return null
        if (sttsEntries.isEmpty() || stscEntries.isEmpty()) return null

        return QuickTimeChapterTrackMeta(
            trackId = trackId,
            timescale = timescale,
            sttsEntries = sttsEntries,
            stscEntries = stscEntries,
            sampleSizes = sizes,
            chunkOffsets = offsets
        )
    }

    private data class StsdAacInfo(
        val channelCount: Int,
        val sampleRate: Int,
        val averageBitrate: Int,
        val maxBitrate: Int,
        val audioSpecificConfig: ByteArray
    )

    private fun parseStsdAac(reader: ByteRangeReader, stsdBox: BoxRange): StsdAacInfo {
        if (stsdBox.payloadSize < 16L || stsdBox.payloadSize > 65_536L) {
            throw UnsupportedLazyMp4Exception("Unsupported stsd size: ${stsdBox.payloadSize}")
        }
        val payload = reader.readFully(stsdBox.payloadOffset, stsdBox.payloadSize.toInt())
        val buf = bigEndian(payload)
        buf.int // version + flags
        val entryCount = buf.int
        if (entryCount < 1) {
            throw UnsupportedLazyMp4Exception("Empty stsd")
        }

        // Scan sample entries for mp4a.
        var pos = 8
        for (i in 0 until entryCount) {
            if (pos + 8 > payload.size) break
            val entrySize = buf.getInt(pos)
            val entryType = buf.getInt(pos + 4)
            if (entrySize < 36 || pos + entrySize > payload.size) break
            if (entryType == BOX_MP4A) {
                val channelCount = buf.getShort(pos + 24).toInt() and 0xFFFF
                val sampleRateFixed = buf.getInt(pos + 32)
                val sampleRate = (sampleRateFixed ushr 16) and 0xFFFF

                // AudioSampleEntry header is 36 bytes (or +20 bytes for QuickTime version 1/2).
                val soundVersion = buf.getShort(pos + 16).toInt() and 0xFFFF
                val childStart = when (soundVersion) {
                    0 -> pos + 36
                    1 -> pos + 36 + 16
                    2 -> pos + 36 + 36
                    else -> pos + 36
                }
                val esds = findAndParseEsds(payload, childStart, pos + entrySize)
                    ?: throw UnsupportedLazyMp4Exception("mp4a missing esds/AudioSpecificConfig")

                return StsdAacInfo(
                    channelCount = channelCount.takeIf { it > 0 } ?: 2,
                    sampleRate = sampleRate.takeIf { it > 0 } ?: 44_100,
                    averageBitrate = esds.averageBitrate,
                    maxBitrate = esds.maxBitrate,
                    audioSpecificConfig = esds.audioSpecificConfig
                )
            }
            pos += entrySize
        }
        throw UnsupportedLazyMp4Exception("No mp4a entry in stsd")
    }

    private data class EsdsInfo(
        val averageBitrate: Int,
        val maxBitrate: Int,
        val audioSpecificConfig: ByteArray
    )

    private fun findAndParseEsds(data: ByteArray, start: Int, end: Int): EsdsInfo? {
        val buf = bigEndian(data)
        var pos = start
        while (pos + 8 <= end) {
            val size = buf.getInt(pos)
            val type = buf.getInt(pos + 4)
            if (size < 8 || pos + size > end) break
            if (type == BOX_ESDS) {
                return parseEsdsPayload(data, pos + 12, pos + size)
            }
            // QuickTime sound version 1/2 wraps esds inside a 'wave' atom.
            if (type == 0x77617665) { // 'wave'
                val nested = findAndParseEsds(data, pos + 8, pos + size)
                if (nested != null) return nested
            }
            pos += size
        }
        return null
    }

    private fun parseEsdsPayload(data: ByteArray, start: Int, end: Int): EsdsInfo? {
        var pos = start
        fun readExpandableLength(): Int {
            var length = 0
            var count = 0
            while (pos < end && count < 4) {
                val b = data[pos++].toInt() and 0xFF
                length = (length shl 7) or (b and 0x7F)
                count++
                if ((b and 0x80) == 0) break
            }
            return length
        }

        if (pos >= end) return null
        val esTag = data[pos++].toInt() and 0xFF
        if (esTag != 0x03) return null // ES_DescrTag
        readExpandableLength()
        if (pos + 3 > end) return null
        pos += 2 // ES_ID
        val flags = data[pos++].toInt() and 0xFF
        if ((flags and 0x80) != 0) pos += 2 // streamDependenceFlag
        if ((flags and 0x40) != 0) {
            if (pos >= end) return null
            val urlLen = data[pos++].toInt() and 0xFF
            pos += urlLen
        }
        if ((flags and 0x20) != 0) pos += 2 // OCRstreamFlag

        if (pos >= end) return null
        val decCfgTag = data[pos++].toInt() and 0xFF
        if (decCfgTag != 0x04) return null // DecoderConfigDescrTag
        readExpandableLength()
        if (pos + 13 > end) return null
        val objectTypeIndication = data[pos++].toInt() and 0xFF
        // 0x40 = MPEG-4 Audio (AAC), 0x67 = MPEG-2 AAC LC.
        if (objectTypeIndication != 0x40 && objectTypeIndication != 0x67) {
            return null
        }
        pos += 1 // streamType
        pos += 3 // bufferSizeDB
        val maxBitrate = readIntBigEndian(data, pos)
        pos += 4
        val avgBitrate = readIntBigEndian(data, pos)
        pos += 4

        if (pos >= end) return null
        val decSpecTag = data[pos++].toInt() and 0xFF
        if (decSpecTag != 0x05) return null // DecSpecificInfoTag
        val ascLen = readExpandableLength()
        if (ascLen <= 0 || pos + ascLen > end) return null
        val asc = data.copyOfRange(pos, pos + ascLen)
        return EsdsInfo(
            averageBitrate = avgBitrate,
            maxBitrate = maxBitrate,
            audioSpecificConfig = asc
        )
    }

    private fun parseMvhd(reader: ByteRangeReader, box: BoxRange): Pair<Long, Long> {
        val toRead = minOf(box.payloadSize, 36L).toInt()
        if (toRead < 20) return 0L to 0L
        val buf = bigEndian(reader.readFully(box.payloadOffset, toRead))
        val version = buf.get(0).toInt() and 0xFF
        return if (version == 0) {
            val timescale = buf.getInt(12).toLong() and 0xFFFFFFFFL
            val duration = buf.getInt(16).toLong() and 0xFFFFFFFFL
            timescale to duration
        } else {
            if (toRead < 32) return 0L to 0L
            val timescale = buf.getInt(20).toLong() and 0xFFFFFFFFL
            val duration = buf.getLong(24)
            timescale to duration
        }
    }

    private fun parseMdhd(reader: ByteRangeReader, box: BoxRange): Pair<Long, Long> {
        val toRead = minOf(box.payloadSize, 36L).toInt()
        if (toRead < 20) return 0L to 0L
        val buf = bigEndian(reader.readFully(box.payloadOffset, toRead))
        val version = buf.get(0).toInt() and 0xFF
        return if (version == 0) {
            val timescale = buf.getInt(12).toLong() and 0xFFFFFFFFL
            val duration = buf.getInt(16).toLong() and 0xFFFFFFFFL
            timescale to duration
        } else {
            if (toRead < 32) return 0L to 0L
            val timescale = buf.getInt(20).toLong() and 0xFFFFFFFFL
            val duration = buf.getLong(24)
            timescale to duration
        }
    }

    private fun parseTkhdTrackId(reader: ByteRangeReader, box: BoxRange): Int {
        val toRead = minOf(box.payloadSize, 28L).toInt()
        if (toRead < 16) return 0
        val buf = bigEndian(reader.readFully(box.payloadOffset, toRead))
        val version = buf.get(0).toInt() and 0xFF
        return if (version == 0) {
            buf.getInt(12)
        } else {
            if (toRead < 24) 0 else buf.getInt(20)
        }
    }

    private fun parseEdtsMediaTimeOffset(reader: ByteRangeReader, edtsBox: BoxRange): Long {
        val elstBox = findChildBox(reader, edtsBox, BOX_ELST) ?: return 0L
        if (elstBox.payloadSize < 8L || elstBox.payloadSize > 4_096L) {
            throw UnsupportedLazyMp4Exception("Unsupported elst size")
        }
        val data = reader.readFully(elstBox.payloadOffset, elstBox.payloadSize.toInt())
        val buf = bigEndian(data)
        val version = buf.get(0).toInt() and 0xFF
        val entryCount = buf.getInt(4)
        if (entryCount == 0) return 0L
        if (entryCount > 2) {
            throw UnsupportedLazyMp4Exception("Complex multi-entry edit list ($entryCount entries)")
        }

        // Standard AAC audiobooks have 1 entry (optional encoder priming mediaTime >= 0),
        // or 2 entries where entry 0 is a tiny empty lead-in (mediaTime == -1) followed by main audio.
        var pos = 8
        var resolvedMediaTime = 0L
        for (i in 0 until entryCount) {
            val mediaTime: Long
            val mediaRateInt: Short
            if (version == 0) {
                if (pos + 12 > data.size) break
                buf.getInt(pos) // segmentDuration
                mediaTime = buf.getInt(pos + 4).toLong()
                mediaRateInt = buf.getShort(pos + 8)
                pos += 12
            } else {
                if (pos + 20 > data.size) break
                buf.getLong(pos) // segmentDuration
                mediaTime = buf.getLong(pos + 8)
                mediaRateInt = buf.getShort(pos + 16)
                pos += 20
            }
            if (mediaRateInt != 1.toShort()) {
                throw UnsupportedLazyMp4Exception("Non-1.0 edit list media rate")
            }
            if (mediaTime >= 0L) {
                resolvedMediaTime = mediaTime
            } else if (entryCount == 1) {
                throw UnsupportedLazyMp4Exception("Single empty edit list entry")
            }
        }
        return resolvedMediaTime
    }

    private fun parseTrefChapterTrackId(reader: ByteRangeReader, trefBox: BoxRange): Int? {
        val chapBox = findChildBox(reader, trefBox, BOX_CHAP) ?: return null
        if (chapBox.payloadSize < 4L) return null
        val bytes = reader.readFully(chapBox.payloadOffset, 4)
        return bigEndian(bytes).int
    }

    private fun parseHdlrType(reader: ByteRangeReader, box: BoxRange): Int {
        if (box.payloadSize < 12L) return 0
        val bytes = reader.readFully(box.payloadOffset, 12)
        return bigEndian(bytes).getInt(8)
    }

    private fun parseStts(reader: ByteRangeReader, box: BoxRange): List<SttsEntry> {
        if (box.payloadSize < 8L) throw UnsupportedLazyMp4Exception("Malformed stts")
        val hdr = bigEndian(reader.readFully(box.payloadOffset, 8))
        hdr.int // version + flags
        val count = hdr.int
        if (count < 0 || count > MAX_STTS_ENTRIES) {
            throw UnsupportedLazyMp4Exception("stts entry count too large for lazy reader ($count)")
        }
        if (count == 0) return emptyList()
        val data = reader.readFully(box.payloadOffset + 8L, count * 8)
        val buf = bigEndian(data)
        val list = ArrayList<SttsEntry>(count)
        for (i in 0 until count) {
            val sampleCount = buf.int
            val sampleDelta = buf.int
            if (sampleCount > 0 && sampleDelta >= 0) {
                list.add(SttsEntry(sampleCount, sampleDelta))
            }
        }
        return list
    }

    private fun parseStsc(reader: ByteRangeReader, box: BoxRange): List<StscEntry> {
        if (box.payloadSize < 8L) throw UnsupportedLazyMp4Exception("Malformed stsc")
        val hdr = bigEndian(reader.readFully(box.payloadOffset, 8))
        hdr.int // version + flags
        val count = hdr.int
        if (count < 0 || count > MAX_STSC_ENTRIES) {
            throw UnsupportedLazyMp4Exception("stsc entry count too large for lazy reader ($count)")
        }
        if (count == 0) return emptyList()
        val data = reader.readFully(box.payloadOffset + 8L, count * 12)
        val buf = bigEndian(data)
        val list = ArrayList<StscEntry>(count)
        for (i in 0 until count) {
            val firstChunk = buf.int
            val samplesPerChunk = buf.int
            val sampleDescIdx = buf.int
            list.add(StscEntry(firstChunk, samplesPerChunk, sampleDescIdx))
        }
        return list
    }

    internal fun findChildBox(reader: ByteRangeReader, container: BoxRange, targetType: Int): BoxRange? {
        var pos = container.payloadOffset
        val end = container.endOffset
        while (pos + 8L <= end) {
            val (type, box) = readBoxHeader(reader, pos, end) ?: break
            if (type == targetType) return box
            if (box.endOffset <= pos) break
            pos = box.endOffset
        }
        return null
    }

    internal fun readBoxHeader(
        reader: ByteRangeReader,
        offset: Long,
        parentEnd: Long
    ): Pair<Int, BoxRange>? {
        val raw = reader.readRange(offset, 8)
        if (raw.size < 8) return null
        val buf = bigEndian(raw)
        val size32 = buf.int.toLong() and 0xFFFFFFFFL
        val type = buf.int
        val resolvedSize: Long
        val headerSize: Int
        when (size32) {
            1L -> {
                val ext = reader.readFully(offset + 8L, 8)
                resolvedSize = bigEndian(ext).long
                headerSize = 16
            }
            0L -> {
                resolvedSize = if (parentEnd > offset) {
                    parentEnd - offset
                } else if (reader.totalLength > offset) {
                    reader.totalLength - offset
                } else {
                    throw UnsupportedLazyMp4Exception("Indeterminate box size=0 with unknown file length")
                }
                headerSize = 8
            }
            else -> {
                resolvedSize = size32
                headerSize = 8
            }
        }
        if (resolvedSize < headerSize) return null
        val clampedSize = if (parentEnd > 0L && offset + resolvedSize > parentEnd) {
            parentEnd - offset
        } else {
            resolvedSize
        }
        return type to BoxRange(offset = offset, size = clampedSize, headerSize = headerSize)
    }

    private fun computeDurationUsFromStts(stts: List<SttsEntry>, timescale: Long): Long {
        if (timescale <= 0L) return 0L
        var totalUnits = 0L
        for (entry in stts) {
            totalUnits += entry.sampleCount.toLong() * entry.sampleDelta.toLong()
        }
        return scaleToMicros(totalUnits, timescale)
    }

    internal fun scaleToMicros(units: Long, timescale: Long): Long {
        if (timescale <= 0L || units <= 0L) return 0L
        val seconds = units / timescale
        val remainder = units % timescale
        return seconds * 1_000_000L + (remainder * 1_000_000L) / timescale
    }

    private fun bigEndian(bytes: ByteArray): ByteBuffer =
        ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)

    private fun readIntBigEndian(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}
