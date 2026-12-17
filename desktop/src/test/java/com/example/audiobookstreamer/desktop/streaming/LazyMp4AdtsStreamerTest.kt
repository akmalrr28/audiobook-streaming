package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.player.lazymp4.AudioTrackMeta
import com.example.audiobookstreamer.player.lazymp4.BoxRange
import com.example.audiobookstreamer.player.lazymp4.LazyMp4Header
import com.example.audiobookstreamer.player.lazymp4.StscEntry
import com.example.audiobookstreamer.player.lazymp4.SttsEntry
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicBoolean

class LazyMp4AdtsStreamerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `adts frame writer generates valid 7-byte MPEG-4 ADTS headers for AAC-LC and HE-AAC`() {
        // AAC-LC (2), 44100 Hz (index 4), stereo (2) -> 0x12 0x10
        val trackLc = sampleTrackMeta(
            sampleRate = 44100,
            channels = 2,
            asc = byteArrayOf(0x12, 0x10)
        )
        val writer = AdtsFrameWriter.fromAudioTrack(trackLc)
        assertNotNull(writer)
        assertEquals(1, writer!!.profileMinusOne)
        assertEquals(4, writer.samplingFrequencyIndex)
        assertEquals(2, writer.channelConfiguration)

        val header = ByteArray(7)
        writer.writeHeader(header, 0, rawAacFrameSize = 100)
        assertEquals(0xFF, header[0].toInt() and 0xFF)
        assertEquals(0xF1, header[1].toInt() and 0xFF)
        val decodedPacketLen = (((header[3].toInt() and 0x03) shl 11) or
            ((header[4].toInt() and 0xFF) shl 3) or
            ((header[5].toInt() and 0xE0) ushr 5))
        assertEquals(107, decodedPacketLen)

        // HE-AAC (objectType = 5), 22050 Hz (index 7), mono (1) -> (5<<3)|(7>>1)=0x2B, ((7&1)<<7)|(1<<3)=0x88
        val trackHe = sampleTrackMeta(
            sampleRate = 22050,
            channels = 1,
            asc = byteArrayOf(0x2B, 0x88.toByte())
        )
        val heWriter = AdtsFrameWriter.fromAudioTrack(trackHe)
        assertNotNull(heWriter)
        assertEquals(1, heWriter!!.profileMinusOne) // maps HE-AAC to ADTS AAC-LC profile
        assertEquals(7, heWriter.samplingFrequencyIndex)
        assertEquals(1, heWriter.channelConfiguration)
    }

    @Test
    fun `lazy-aac proxy endpoint wraps mdat frames in ADTS and seeks directly to startMs`() {
        // 4 synthetic AAC frames (64 bytes each) placed at offset 1024 inside a mock remote file
        val frame0 = ByteArray(64) { 0x11 }
        val frame1 = ByteArray(64) { 0x22 }
        val frame2 = ByteArray(64) { 0x33 }
        val frame3 = ByteArray(64) { 0x44 }
        val remoteBytes = ByteArray(8192)
        System.arraycopy(frame0, 0, remoteBytes, 1024, 64)
        System.arraycopy(frame1, 0, remoteBytes, 1088, 64)
        System.arraycopy(frame2, 0, remoteBytes, 1152, 64)
        System.arraycopy(frame3, 0, remoteBytes, 1216, 64)

        val running = AtomicBoolean(true)
        val originServer = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        val originPort = originServer.localPort
        val originThread = Thread {
            while (running.get() && !originServer.isClosed) {
                val socket = runCatching { originServer.accept() }.getOrNull() ?: break
                socket.use { conn ->
                    val reader = BufferedReader(InputStreamReader(conn.getInputStream()))
                    val reqLine = reader.readLine() ?: return@use
                    val method = reqLine.substringBefore(' ')
                    var rangeHeader: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Range:", ignoreCase = true)) {
                            rangeHeader = line.substringAfter(':').trim()
                        }
                    }
                    val out = conn.getOutputStream()
                    if (method == "HEAD") {
                        out.write("HTTP/1.1 200 OK\r\nAccept-Ranges: bytes\r\nContent-Length: ${remoteBytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    } else if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                        val parts = rangeHeader.removePrefix("bytes=").split('-')
                        val start = parts[0].toInt()
                        val end = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toInt()
                            ?.coerceAtMost(remoteBytes.lastIndex) ?: remoteBytes.lastIndex
                        val slice = remoteBytes.copyOfRange(start, end + 1)
                        out.write(
                            ("HTTP/1.1 206 Partial Content\r\nAccept-Ranges: bytes\r\nContent-Range: bytes $start-$end/${remoteBytes.size}\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n").toByteArray()
                        )
                        out.write(slice)
                    }
                    out.flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val header = LazyMp4Header(
                movieTimescale = 1000L,
                movieDurationUnits = 4000L,
                durationUs = 4_000_000L,
                moovBox = BoxRange(offset = 7000L, size = 1000L),
                audioTrack = AudioTrackMeta(
                    trackId = 1,
                    timescale = 1000L, // 1 sample = 1000ms for crystal-clear test math
                    durationUnits = 4000L,
                    editListMediaTimeOffset = 0L,
                    channelCount = 2,
                    sampleRate = 44100,
                    averageBitrate = 64000,
                    maxBitrate = 64000,
                    audioSpecificConfig = byteArrayOf(0x12, 0x10),
                    sttsEntries = listOf(SttsEntry(sampleCount = 4, sampleDelta = 1000)),
                    stscEntries = listOf(StscEntry(firstChunk = 1, samplesPerChunk = 4, sampleDescriptionIndex = 1)),
                    constantSampleSize = 64,
                    sampleCount = 4,
                    stszEntriesOffset = 0L,
                    chunkCount = 1,
                    isCo64 = false,
                    stcoEntriesOffset = 0L,
                    eagerChunkOffsets = longArrayOf(1024L)
                ),
                chapterTrack = null,
                udtaBox = null
            )

            val diskCache = DesktopDiskRangeCache(
                cacheDir = File(tempFolder.root, "cache"),
                settingsProvider = { WebDavSettings("http://127.0.0.1:$originPort/", "u", "p") }
            )
            LocalWebDavRangeProxy(diskCache).use { proxy ->
                proxy.start()
                // Request starting at 2000ms -> should emit ONLY frame2 and frame3 (2 × (7 + 64) = 142 bytes)
                val url = proxy.lazyAacUrlFor("http://127.0.0.1:$originPort/JadeCity.m4b", header, startMs = 2000L, generation = 1L)
                val respBytes = OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    assertEquals(200, resp.code)
                    assertEquals("audio/aac", resp.header("Content-Type"))
                    resp.body.bytes()
                }
                assertEquals(2 * (7 + 64), respBytes.size)
                // First emitted ADTS packet payload must be frame2 (0x33)
                assertEquals(0xFF, respBytes[0].toInt() and 0xFF)
                assertEquals(0xF1, respBytes[1].toInt() and 0xFF)
                assertArrayEquals(frame2, respBytes.copyOfRange(7, 71))
                // Second emitted ADTS packet payload must be frame3 (0x44)
                assertEquals(0xFF, respBytes[71].toInt() and 0xFF)
                assertEquals(0xF1, respBytes[72].toInt() and 0xFF)
                assertArrayEquals(frame3, respBytes.copyOfRange(78, 142))
            }
        } finally {
            running.set(false)
            runCatching { originServer.close() }
            originThread.join(1_000L)
        }
    }

    private fun sampleTrackMeta(sampleRate: Int, channels: Int, asc: ByteArray) = AudioTrackMeta(
        trackId = 1,
        timescale = sampleRate.toLong(),
        durationUnits = sampleRate.toLong(),
        editListMediaTimeOffset = 0L,
        channelCount = channels,
        sampleRate = sampleRate,
        averageBitrate = 64000,
        maxBitrate = 64000,
        audioSpecificConfig = asc,
        sttsEntries = emptyList(),
        stscEntries = emptyList(),
        constantSampleSize = 0,
        sampleCount = 0,
        stszEntriesOffset = 0L,
        chunkCount = 0,
        isCo64 = false,
        stcoEntriesOffset = 0L,
        eagerChunkOffsets = null
    )
}
