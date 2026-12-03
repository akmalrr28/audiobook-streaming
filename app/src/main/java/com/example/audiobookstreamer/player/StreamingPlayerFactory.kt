package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.audiobookstreamer.data.model.WebDavSettings
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Builds ExoPlayer instances backed by OkHttpDataSource with Basic authentication,
 * network wake lock, audio focus handling, and headphone-unplug protection.
 */
object StreamingPlayerFactory {

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        settingsProvider: () -> WebDavSettings,
        onRangeDiagnostics: (RangeDiagnostics) -> Unit
    ): ExoPlayer {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(BasicAuthInterceptor(settingsProvider))
            .addNetworkInterceptor(RangeTrackingInterceptor(onDiagnosticsUpdated = onRangeDiagnostics))
            .build()

        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(dataSourceFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()

        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
    }
}
