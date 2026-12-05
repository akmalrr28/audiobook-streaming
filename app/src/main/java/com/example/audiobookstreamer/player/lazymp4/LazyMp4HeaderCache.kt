package com.example.audiobookstreamer.player.lazymp4

import android.content.Context
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * Lightweight persistent on-device store (`filesDir/mp4_headers/`) for parsed [LazyMp4Header]
 * structs (typically 4–40 KB per audiobook).
 *
 * Stored separately from ExoPlayer's `SimpleCache` (just like `book_covers/` and Room chapters)
 * so clearing audio cache never forces re-probing remote MP4 `moov` / `stco` headers on cold start.
 */
class LazyMp4HeaderCache(
    private val cacheDir: File
) {
    constructor(context: Context) : this(File(context.applicationContext.filesDir, DIR_NAME))

    private val lock = Any()

    fun get(bookId: String): LazyMp4Header? {
        if (bookId.isBlank()) return null
        val file = fileFor(bookId)
        if (!file.isFile) return null
        return synchronized(lock) {
            runCatching {
                decode(file.readBytes())
            }.onFailure { err ->
                Log.w(TAG, "Failed reading cached MP4 header, deleting corrupt entry: ${err.message}")
                runCatching { file.delete() }
            }.getOrNull()
        }
    }

    fun put(bookId: String, header: LazyMp4Header) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            runCatching {
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs()
                }
                val bytes = encode(header)
                val target = fileFor(bookId)
                val tmp = File(cacheDir, "${target.name}.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    tmp.delete()
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed writing cached MP4 header: ${err.message}")
            }
        }
    }

    fun delete(bookId: String) {
        if (bookId.isBlank()) return
        synchronized(lock) {
            runCatching { fileFor(bookId).delete() }
        }
    }

    private fun fileFor(bookId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(bookId.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$hex.bin")
    }

    companion object {
        private const val TAG = "LazyMp4HeaderCache"
        private const val DIR_NAME = "mp4_headers"
        private const val MAGIC = 0x4C4D3442 // "LM4B"
        private const val FORMAT_VERSION = 1

        internal fun encode(header: LazyMp4Header): ByteArray {
            val baos = ByteArrayOutputStream(8 * 1024)
            DataOutputStream(baos).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(FORMAT_VERSION)
                out.writeLong(header.movieTimescale)
                out.writeLong(header.movieDurationUnits)
                out.writeLong(header.durationUs)
                writeBoxRange(out, header.moovBox)

                // Audio track
                val a = header.audioTrack
                out.writeInt(a.trackId)
                out.writeLong(a.timescale)
                out.writeLong(a.durationUnits)
                out.writeLong(a.editListMediaTimeOffset)
                out.writeInt(a.channelCount)
                out.writeInt(a.sampleRate)
                out.writeInt(a.averageBitrate)
                out.writeInt(a.maxBitrate)
                out.writeInt(a.audioSpecificConfig.size)
                out.write(a.audioSpecificConfig)

                out.writeInt(a.sttsEntries.size)
                for (e in a.sttsEntries) {
                    out.writeInt(e.sampleCount)
                    out.writeInt(e.sampleDelta)
                }

                out.writeInt(a.stscEntries.size)
                for (e in a.stscEntries) {
                    out.writeInt(e.firstChunk)
                    out.writeInt(e.samplesPerChunk)
                    out.writeInt(e.sampleDescriptionIndex)
                }

                out.writeInt(a.constantSampleSize)
                out.writeInt(a.sampleCount)
                out.writeLong(a.stszEntriesOffset)
                out.writeInt(a.chunkCount)
                out.writeBoolean(a.isCo64)
                out.writeLong(a.stcoEntriesOffset)

                val eager = a.eagerChunkOffsets
                if (eager != null) {
                    out.writeInt(eager.size)
                    for (off in eager) out.writeLong(off)
                } else {
                    out.writeInt(-1)
                }

                // Optional QuickTime chapter track
                val ch = header.chapterTrack
                if (ch != null) {
                    out.writeBoolean(true)
                    out.writeInt(ch.trackId)
                    out.writeLong(ch.timescale)
                    out.writeInt(ch.sttsEntries.size)
                    for (e in ch.sttsEntries) {
                        out.writeInt(e.sampleCount)
                        out.writeInt(e.sampleDelta)
                    }
                    out.writeInt(ch.stscEntries.size)
                    for (e in ch.stscEntries) {
                        out.writeInt(e.firstChunk)
                        out.writeInt(e.samplesPerChunk)
                        out.writeInt(e.sampleDescriptionIndex)
                    }
                    out.writeInt(ch.sampleSizes.size)
                    for (s in ch.sampleSizes) out.writeInt(s)
                    out.writeInt(ch.chunkOffsets.size)
                    for (off in ch.chunkOffsets) out.writeLong(off)
                } else {
                    out.writeBoolean(false)
                }

                // Optional udta box
                val udta = header.udtaBox
                if (udta != null) {
                    out.writeBoolean(true)
                    writeBoxRange(out, udta)
                } else {
                    out.writeBoolean(false)
                }
            }
            return baos.toByteArray()
        }

        internal fun decode(bytes: ByteArray): LazyMp4Header {
            DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
                val magic = inp.readInt()
                require(magic == MAGIC) { "Invalid header magic: $magic" }
                val version = inp.readInt()
                require(version == FORMAT_VERSION) { "Unsupported header cache version: $version" }

                val movieTimescale = inp.readLong()
                val movieDurationUnits = inp.readLong()
                val durationUs = inp.readLong()
                val moovBox = readBoxRange(inp)

                val trackId = inp.readInt()
                val timescale = inp.readLong()
                val durationUnits = inp.readLong()
                val editListOffset = inp.readLong()
                val channelCount = inp.readInt()
                val sampleRate = inp.readInt()
                val averageBitrate = inp.readInt()
                val maxBitrate = inp.readInt()
                val ascLen = inp.readInt()
                require(ascLen in 0..4096) { "Invalid ASC length: $ascLen" }
                val asc = ByteArray(ascLen)
                inp.readFully(asc)

                val sttsSize = inp.readInt()
                val sttsEntries = List(sttsSize) {
                    SttsEntry(inp.readInt(), inp.readInt())
                }
                val stscSize = inp.readInt()
                val stscEntries = List(stscSize) {
                    StscEntry(inp.readInt(), inp.readInt(), inp.readInt())
                }

                val constantSampleSize = inp.readInt()
                val sampleCount = inp.readInt()
                val stszEntriesOffset = inp.readLong()
                val chunkCount = inp.readInt()
                val isCo64 = inp.readBoolean()
                val stcoEntriesOffset = inp.readLong()
                val eagerCount = inp.readInt()
                val eagerOffsets = if (eagerCount >= 0) {
                    LongArray(eagerCount) { inp.readLong() }
                } else {
                    null
                }

                val audioTrack = AudioTrackMeta(
                    trackId = trackId,
                    timescale = timescale,
                    durationUnits = durationUnits,
                    editListMediaTimeOffset = editListOffset,
                    channelCount = channelCount,
                    sampleRate = sampleRate,
                    averageBitrate = averageBitrate,
                    maxBitrate = maxBitrate,
                    audioSpecificConfig = asc,
                    sttsEntries = sttsEntries,
                    stscEntries = stscEntries,
                    constantSampleSize = constantSampleSize,
                    sampleCount = sampleCount,
                    stszEntriesOffset = stszEntriesOffset,
                    chunkCount = chunkCount,
                    isCo64 = isCo64,
                    stcoEntriesOffset = stcoEntriesOffset,
                    eagerChunkOffsets = eagerOffsets
                )

                val chapterTrack = if (inp.readBoolean()) {
                    val cTrackId = inp.readInt()
                    val cTimescale = inp.readLong()
                    val cStts = List(inp.readInt()) { SttsEntry(inp.readInt(), inp.readInt()) }
                    val cStsc = List(inp.readInt()) { StscEntry(inp.readInt(), inp.readInt(), inp.readInt()) }
                    val cSizes = IntArray(inp.readInt()) { inp.readInt() }
                    val cOffsets = LongArray(inp.readInt()) { inp.readLong() }
                    QuickTimeChapterTrackMeta(
                        trackId = cTrackId,
                        timescale = cTimescale,
                        sttsEntries = cStts,
                        stscEntries = cStsc,
                        sampleSizes = cSizes,
                        chunkOffsets = cOffsets
                    )
                } else {
                    null
                }

                val udtaBox = if (inp.readBoolean()) readBoxRange(inp) else null

                return LazyMp4Header(
                    movieTimescale = movieTimescale,
                    movieDurationUnits = movieDurationUnits,
                    durationUs = durationUs,
                    moovBox = moovBox,
                    audioTrack = audioTrack,
                    chapterTrack = chapterTrack,
                    udtaBox = udtaBox
                )
            }
        }

        private fun writeBoxRange(out: DataOutputStream, box: BoxRange) {
            out.writeLong(box.offset)
            out.writeLong(box.size)
            out.writeInt(box.headerSize)
        }

        private fun readBoxRange(inp: DataInputStream): BoxRange {
            return BoxRange(
                offset = inp.readLong(),
                size = inp.readLong(),
                headerSize = inp.readInt()
            )
        }
    }
}
