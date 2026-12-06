package com.example.audiobookstreamer.player

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.audio.ToFloatPcmAudioProcessor

/**
 * Custom [AudioProcessorChain] that runs silence skipping and [SonicAudioProcessor] (speed/pitch)
 * in 16-bit PCM, then converts the final output to 32-bit float PCM (`ENCODING_PCM_FLOAT`).
 *
 * Why: On Qualcomm/ColorOS/Realme Android 10 devices, vendor `AudioPolicyManager` intercepts
 * standard `PCM_16BIT` media tracks with `Force Direct Flag` and routes them through `direct_pcm`
 * (`compress-offload-playback2`, `DirectOutputThread`). Under 2.4 GHz Wi-Fi + Bluetooth A2DP
 * coexistence, that direct offload path stalls and deadlocks `audioserver` (`TimeCheck timeout`),
 * dropping Bluetooth A2DP routing back to the phone speaker. Outputting `ENCODING_PCM_FLOAT`
 * bypasses `direct_pcm` and routes cleanly through Android's shared `MIXER` thread (`deep_buffer` /
 * `primary output`) on every API 26+ device.
 */
@OptIn(UnstableApi::class)
internal class MixerSafeAudioProcessorChain(
    private val silenceSkippingAudioProcessor: SilenceSkippingAudioProcessor = SilenceSkippingAudioProcessor(),
    private val sonicAudioProcessor: SonicAudioProcessor = SonicAudioProcessor(),
    private val toFloatPcmAudioProcessor: ToFloatPcmAudioProcessor = ToFloatPcmAudioProcessor()
) : AudioProcessorChain {

    private val processors: Array<AudioProcessor> = arrayOf(
        silenceSkippingAudioProcessor,
        sonicAudioProcessor,
        toFloatPcmAudioProcessor
    )

    override fun getAudioProcessors(): Array<AudioProcessor> = processors

    override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
        sonicAudioProcessor.setSpeed(playbackParameters.speed)
        sonicAudioProcessor.setPitch(playbackParameters.pitch)
        return playbackParameters
    }

    override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
        silenceSkippingAudioProcessor.setEnabled(skipSilenceEnabled)
        return skipSilenceEnabled
    }

    override fun getMediaDuration(playoutDuration: Long): Long {
        return if (sonicAudioProcessor.isActive) {
            sonicAudioProcessor.getMediaDuration(playoutDuration)
        } else {
            playoutDuration
        }
    }

    override fun getSkippedOutputFrameCount(): Long {
        return silenceSkippingAudioProcessor.skippedFrames
    }
}
