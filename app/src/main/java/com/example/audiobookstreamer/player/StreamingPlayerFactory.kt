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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Builds ExoPlayer instances backed by OkHttpDataSource with Basic authentication.
 */
object StreamingPlayerFactory {

    @OptIn(UnstableApi::class)
    fun create(
        context: Context,
        settings: WebDavSettings,
        onRangeDiagnostics: (RangeDiagnostics) -> Unit
    ): ExoPlayer {
        val allowedHost = settings.baseUrl.trim().toHttpUrlOrNull()?.host.orEmpty()

        val okHttpClientBuilder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)

        if (allowedHost.isNotEmpty() && settings.username.isNotBlank()) {
            okHttpClientBuilder.addInterceptor(
                BasicAuthInterceptor(
                    allowedHost = allowedHost,
                    username = settings.username,
                    password = settings.password
                )
            )
        }

        okHttpClientBuilder.addNetworkInterceptor(
            RangeTrackingInterceptor(onDiagnosticsUpdated = onRangeDiagnostics)
        )

        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClientBuilder.build())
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
            .build()
    }
}
