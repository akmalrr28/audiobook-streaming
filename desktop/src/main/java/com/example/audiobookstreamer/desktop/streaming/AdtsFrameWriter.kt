package com.example.audiobookstreamer.desktop.streaming

import com.example.audiobookstreamer.player.lazymp4.AudioTrackMeta

/**
 * Generates standard 7-byte ISO/IEC 14496-3 ADTS headers for raw AAC frames extracted by
 * `:core`'s `LazyMp4SampleIndex`, allowing `libmpv` to decode and play raw `mdat` AAC audio
 * immediately without downloading multi-megabyte MP4 `moov` / `stsz` tables.
 */
class AdtsFrameWriter private constructor(
    val profileMinusOne: Int,
    val samplingFrequencyIndex: Int,
    val channelConfiguration: Int
) {
    /**
     * Writes a 7-byte ADTS header (without CRC, MPEG-4) into [dst] starting at [offset].
     */
    fun writeHeader(dst: ByteArray, offset: Int, rawAacFrameSize: Int) {
        val packetLen = rawAacFrameSize + HEADER_SIZE
        dst[offset] = 0xFF.toByte()
        dst[offset + 1] = 0xF1.toByte() // MPEG-4 (0), Layer 00, protection_absent = 1
        dst[offset + 2] = (
            ((profileMinusOne and 0x03) shl 6) or
                ((samplingFrequencyIndex and 0x0F) shl 2) or
                ((channelConfiguration ushr 2) and 0x01)
            ).toByte()
        dst[offset + 3] = (
            ((channelConfiguration and 0x03) shl 6) or
                ((packetLen ushr 11) and 0x03)
            ).toByte()
        dst[offset + 4] = ((packetLen ushr 3) and 0xFF).toByte()
        dst[offset + 5] = ((((packetLen and 0x07) shl 5) or 0x1F)).toByte()
        dst[offset + 6] = 0xFC.toByte() // VBR fullness 0x7FF, 1 raw data block (0)
    }

    companion object {
        const val HEADER_SIZE = 7

        private val SAMPLE_RATES = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000,
            24000, 22050, 16000, 12000, 11025, 8000, 7350
        )

        fun fromAudioTrack(track: AudioTrackMeta): AdtsFrameWriter? {
            val asc = track.audioSpecificConfig
            var objectType = 2 // AAC-LC default
            var freqIdx = frequencyIndexFor(track.sampleRate)
            var chanCfg = track.channelCount.coerceIn(1, 7)

            if (asc.size >= 2) {
                val b0 = asc[0].toInt() and 0xFF
                val b1 = asc[1].toInt() and 0xFF
                val parsedObj = (b0 ushr 3) and 0x1F
                val parsedFreq = ((b0 and 0x07) shl 1) or ((b1 ushr 7) and 0x01)
                val parsedChan = (b1 ushr 3) and 0x0F

                if (parsedObj > 0 && parsedObj != 31) {
                    objectType = parsedObj
                }
                if (parsedFreq in 0..12) {
                    freqIdx = parsedFreq
                }
                if (parsedChan in 1..7) {
                    chanCfg = parsedChan
                }
            }

            if (freqIdx !in 0..12) return null

            // ADTS only encodes 2-bit profile (0=Main, 1=LC, 2=SSR, 3=LTP).
            // HE-AAC (5 = SBR, 29 = PS) uses AAC-LC (1) in the ADTS header; FFmpeg auto-detects SBR/PS.
            val profileMinusOne = when (objectType) {
                1 -> 0
                2, 5, 29 -> 1
                3 -> 2
                4 -> 3
                else -> return null
            }

            return AdtsFrameWriter(
                profileMinusOne = profileMinusOne,
                samplingFrequencyIndex = freqIdx,
                channelConfiguration = chanCfg
            )
        }

        private fun frequencyIndexFor(sampleRate: Int): Int {
            return SAMPLE_RATES.indexOf(sampleRate)
        }
    }
}
