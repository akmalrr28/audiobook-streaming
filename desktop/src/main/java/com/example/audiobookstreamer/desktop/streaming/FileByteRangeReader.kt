package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.player.lazymp4.ByteRangeReader
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

/**
 * Local-disk [ByteRangeReader] backed by a read-only [RandomAccessFile], enabling offline
 * embedded chapter and cover art extraction for downloaded `.m4b`/`.m4a`/`.mp4` audiobooks.
 */
class FileByteRangeReader(
    file: File
) : ByteRangeReader, Closeable {

    private val raf = RandomAccessFile(file, "r")
    override val totalLength: Long = file.length()

    @Synchronized
    @Throws(IOException::class)
    override fun readRange(offset: Long, length: Int): ByteArray {
        require(offset >= 0L) { "offset must be non-negative: $offset" }
        require(length >= 0) { "length must be non-negative: $length" }
        if (length == 0 || offset >= totalLength) return ByteArray(0)

        val toRead = min(length.toLong(), totalLength - offset).toInt()
        val buffer = ByteArray(toRead)
        raf.seek(offset)
        var filled = 0
        while (filled < toRead) {
            val read = raf.read(buffer, filled, toRead - filled)
            if (read <= 0) break
            filled += read
        }
        return if (filled == toRead) buffer else buffer.copyOf(filled)
    }

    override fun close() {
        runCatching { raf.close() }
    }
}
