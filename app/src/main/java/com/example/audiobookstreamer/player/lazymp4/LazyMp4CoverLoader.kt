package com.example.audiobookstreamer.player.lazymp4

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin lazy MP4/M4B cover art extractor that walks only box headers inside
 * `udta -> meta -> ilst -> covr -> data` via bounded HTTP Range requests, skipping
 * audio (`mdat`) and sample tables (`stsz`) completely.
 */
object LazyMp4CoverLoader {

    private const val BOX_META = 0x6d657461 // 'meta'
    private const val BOX_ILST = 0x696c7374 // 'ilst'
    private const val BOX_COVR = 0x636f7672 // 'covr'
    private const val BOX_DATA = 0x64617461 // 'data'
    private const val BOX_HDLR = 0x68646c72 // 'hdlr'

    private const val DATA_TYPE_JPEG = 13
    private const val DATA_TYPE_PNG = 14
    private const val DATA_TYPE_IMPLICIT = 0

    private const val MAX_COVER_BYTES = 8 * 1024 * 1024 // 8 MB hard cap for safety

    /**
     * Extracts raw embedded JPEG/PNG cover art bytes from [header]'s `udta` box, or returns `null`
     * if the audiobook has no embedded artwork.
     */
    @Throws(IOException::class)
    fun loadCoverBytes(
        header: LazyMp4Header,
        reader: ByteRangeReader
    ): ByteArray? {
        val udtaBox = header.udtaBox ?: return null
        val metaBox = LazyMp4HeaderParser.findChildBox(reader, udtaBox, BOX_META) ?: return null
        val metaChildrenContainer = resolveMetaChildrenContainer(metaBox, reader) ?: return null
        val ilstBox = LazyMp4HeaderParser.findChildBox(reader, metaChildrenContainer, BOX_ILST)
            ?: return null
        val covrBox = LazyMp4HeaderParser.findChildBox(reader, ilstBox, BOX_COVR) ?: return null
        val dataBox = LazyMp4HeaderParser.findChildBox(reader, covrBox, BOX_DATA) ?: return null

        // iTunes `data` box payload: 4-byte type indicator + 4-byte locale + raw image bytes.
        if (dataBox.payloadSize <= 8L || dataBox.payloadSize > MAX_COVER_BYTES) {
            return null
        }

        val dataHeader = reader.readFully(dataBox.payloadOffset, 8)
        val typeIndicator = ByteBuffer.wrap(dataHeader).order(ByteOrder.BIG_ENDIAN).int and 0x00FFFFFF
        if (typeIndicator != DATA_TYPE_JPEG &&
            typeIndicator != DATA_TYPE_PNG &&
            typeIndicator != DATA_TYPE_IMPLICIT
        ) {
            return null
        }

        val imageOffset = dataBox.payloadOffset + 8L
        val imageLength = (dataBox.payloadSize - 8L).toInt()
        if (imageLength <= 0) return null

        val imageBytes = if (reader is PagedByteRangeReader) {
            reader.readExactSingleShot(imageOffset, imageLength)
        } else {
            reader.readRange(imageOffset, imageLength)
        }
        return imageBytes.takeIf { it.isNotEmpty() && looksLikeImage(it) }
    }

    /**
     * ISO BMFF defines `meta` as a FullBox (4-byte version/flags before children), whereas some
     * legacy QuickTime encoders omit the 4-byte header. Detects both layouts cleanly.
     */
    private fun resolveMetaChildrenContainer(
        metaBox: BoxRange,
        reader: ByteRangeReader
    ): BoxRange? {
        if (metaBox.payloadSize < 12L) return null
        val probe = reader.readRange(metaBox.payloadOffset, 12)
        if (probe.size < 8) return null
        val buf = ByteBuffer.wrap(probe).order(ByteOrder.BIG_ENDIAN)
        val firstFour = buf.getInt(0)
        val nextFour = buf.getInt(4)

        // If offset +4 is already a known child box ('hdlr' or 'ilst') with valid size in firstFour,
        // treat `meta` as a plain container without FullBox version/flags.
        if ((nextFour == BOX_HDLR || nextFour == BOX_ILST) &&
            firstFour >= 8 &&
            firstFour.toLong() <= metaBox.payloadSize
        ) {
            return metaBox
        }

        // Standard ISO FullBox: skip 4-byte version/flags.
        return BoxRange(
            offset = metaBox.offset,
            size = metaBox.size,
            headerSize = metaBox.headerSize + 4
        )
    }

    private fun looksLikeImage(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        val isJpeg = b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF
        val isPng = b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47
        val isWebp = b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46
        return isJpeg || isPng || isWebp
    }
}
