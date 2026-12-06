package com.example.audiobookstreamer.player

import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import com.google.common.collect.ImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MixerSafeAudioProcessorChainTest {

    @Test
    fun pcm16InputProducesFloatOutputAtNormalAndVariableSpeed() {
        val chain = MixerSafeAudioProcessorChain()
        val pipeline = AudioProcessingPipeline(ImmutableList.copyOf(chain.audioProcessors))

        val inputFormat = AudioProcessor.AudioFormat(
            /* sampleRate= */ 44_100,
            /* channelCount= */ 2,
            /* encoding= */ C.ENCODING_PCM_16BIT
        )
        val normalOutputFormat = pipeline.configure(inputFormat)
        pipeline.flush()

        assertEquals(44_100, normalOutputFormat.sampleRate)
        assertEquals(2, normalOutputFormat.channelCount)
        assertEquals(C.ENCODING_PCM_FLOAT, normalOutputFormat.encoding)
        assertTrue(pipeline.isOperational)

        // Feed 16 stereo PCM_16BIT samples (64 bytes) -> must emit 128 bytes of PCM_FLOAT.
        val pcm16 = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder())
        for (i in 0 until 32) {
            pcm16.putShort((i * 512).toShort())
        }
        pcm16.flip()

        pipeline.queueInput(pcm16)
        pipeline.queueEndOfStream()

        var emittedFloatBytes = 0
        while (true) {
            val out = pipeline.output
            if (!out.hasRemaining()) break
            emittedFloatBytes += out.remaining()
            out.position(out.limit())
        }
        assertEquals(128, emittedFloatBytes)

        // Switching playback speed (SonicAudioProcessor) must still emit PCM_FLOAT.
        chain.applyPlaybackParameters(PlaybackParameters(1.5f, 1.0f))
        val speedOutputFormat = pipeline.configure(inputFormat)
        pipeline.flush()
        assertEquals(C.ENCODING_PCM_FLOAT, speedOutputFormat.encoding)
        assertEquals(1_500L, chain.getMediaDuration(1_000L))
    }
}
