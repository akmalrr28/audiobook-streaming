package com.example.audiobookstreamer.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.example.audiobookstreamer.R
import com.example.audiobookstreamer.data.library.BookCoverRepository
import com.google.common.collect.ImmutableList

/**
 * Custom [MediaNotification.Provider] delivering rich, non-stretched cover art backgrounds:
 * - **Android 13+ (API 33+):** Delegates to Media3's native [DefaultMediaNotificationProvider],
 *   where Android SystemUI renders `MediaMetadata.artworkData` as a native full-bleed background.
 * - **Android 12 and below (e.g. Android 10):** Builds a custom scrimmed full-bleed cover art
 *   `RemoteViews` notification (pre-cropped to exact banner ratios + `centerCrop`) with warm amber
 *   primary Play/Pause button and chapter Prev/Next controls.
 */
@OptIn(UnstableApi::class)
class AudiobookNotificationProvider(
    context: Context,
    private val bookCoverRepository: BookCoverRepository,
    private val activeBookIdProvider: () -> String
) : MediaNotification.Provider {

    private val appContext = context.applicationContext
    private val defaultProvider = DefaultMediaNotificationProvider(appContext).apply {
        setSmallIcon(R.drawable.ic_notif_headphones)
    }

    private val cacheLock = Any()
    private var cachedCoverPath: String? = null
    private var cachedCompactBg: Bitmap? = null
    private var cachedExpandedBg: Bitmap? = null

    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback
    ): MediaNotification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return defaultProvider.createNotification(
                mediaSession,
                customLayout,
                actionFactory,
                onNotificationChangedCallback
            )
        }

        ensureNotificationChannel()

        val player = mediaSession.player
        val metadata = player.mediaMetadata
        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook Streamer"
        val subtitle = metadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook"
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val canPrev = player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)
        val canNext = player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)

        val activeBookId = activeBookIdProvider()
        val coverPath = bookCoverRepository.getCachedCoverPath(activeBookId)
        val (compactBg, expandedBg) = resolveNotificationBackgrounds(coverPath)

        val prevIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_SEEK_TO_PREVIOUS
        )
        val playPauseIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_PLAY_PAUSE
        )
        val nextIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_SEEK_TO_NEXT
        )
        val stopIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_STOP
        )

        val compactViews = RemoteViews(appContext.packageName, R.layout.notification_audiobook_compact).apply {
            setTextViewText(R.id.notif_title, title)
            setTextViewText(R.id.notif_subtitle, subtitle)
            if (compactBg != null) {
                setViewVisibility(R.id.notif_bg_art, View.VISIBLE)
                setImageViewBitmap(R.id.notif_bg_art, compactBg)
            } else {
                setViewVisibility(R.id.notif_bg_art, View.GONE)
            }
            setImageViewResource(
                R.id.notif_play_pause,
                if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
            )
            setOnClickPendingIntent(R.id.notif_play_pause, playPauseIntent)
            setViewVisibility(R.id.notif_prev, if (canPrev) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.notif_next, if (canNext) View.VISIBLE else View.GONE)
            if (canPrev) setOnClickPendingIntent(R.id.notif_prev, prevIntent)
            if (canNext) setOnClickPendingIntent(R.id.notif_next, nextIntent)
        }

        val expandedViews = RemoteViews(appContext.packageName, R.layout.notification_audiobook_expanded).apply {
            setTextViewText(R.id.notif_title, title)
            setTextViewText(R.id.notif_subtitle, subtitle)
            if (expandedBg != null) {
                setViewVisibility(R.id.notif_bg_art, View.VISIBLE)
                setImageViewBitmap(R.id.notif_bg_art, expandedBg)
            } else {
                setViewVisibility(R.id.notif_bg_art, View.GONE)
            }
            setImageViewResource(
                R.id.notif_play_pause,
                if (isPlaying) R.drawable.ic_notif_pause_dark else R.drawable.ic_notif_play_dark
            )
            setOnClickPendingIntent(R.id.notif_play_pause, playPauseIntent)
            setViewVisibility(R.id.notif_prev, if (canPrev) View.VISIBLE else View.INVISIBLE)
            setViewVisibility(R.id.notif_next, if (canNext) View.VISIBLE else View.INVISIBLE)
            if (canPrev) setOnClickPendingIntent(R.id.notif_prev, prevIntent)
            if (canNext) setOnClickPendingIntent(R.id.notif_next, nextIntent)
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_headphones)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(mediaSession.sessionActivity)
            .setDeleteIntent(stopIntent)
            .setCustomContentView(compactViews)
            .setCustomBigContentView(expandedViews)
            .setColor(0xFF1B1815.toInt())
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()

        return MediaNotification(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID, notification)
    }

    override fun handleCustomCommand(
        session: MediaSession,
        action: String,
        extras: Bundle
    ): Boolean = defaultProvider.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo {
        return defaultProvider.getNotificationChannelInfo()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun resolveNotificationBackgrounds(coverPath: String?): Pair<Bitmap?, Bitmap?> {
        if (coverPath.isNullOrBlank()) return null to null
        synchronized(cacheLock) {
            if (coverPath == cachedCoverPath && cachedCompactBg != null && cachedExpandedBg != null) {
                return cachedCompactBg to cachedExpandedBg
            }
            val source = runCatching { BitmapFactory.decodeFile(coverPath) }.getOrNull()
                ?: return null to null
            return try {
                val compact = NotificationArtworkCropper.createScrimmedBackground(
                    source = source,
                    targetWidthPx = COMPACT_BG_WIDTH_PX,
                    targetHeightPx = COMPACT_BG_HEIGHT_PX,
                    verticalBias = 0.36f
                )
                val expanded = NotificationArtworkCropper.createScrimmedBackground(
                    source = source,
                    targetWidthPx = EXPANDED_BG_WIDTH_PX,
                    targetHeightPx = EXPANDED_BG_HEIGHT_PX,
                    verticalBias = 0.36f
                )
                cachedCoverPath = coverPath
                cachedCompactBg = compact
                cachedExpandedBg = expanded
                compact to expanded
            } finally {
                source.recycle()
            }
        }
    }

    private companion object {
        const val CHANNEL_ID = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        const val CHANNEL_NAME = "Audiobook playback"
        // Match real Android notification banner aspect ratios (360dp x 64dp and 360dp x 128dp).
        const val COMPACT_BG_WIDTH_PX = 720
        const val COMPACT_BG_HEIGHT_PX = 128
        const val EXPANDED_BG_WIDTH_PX = 720
        const val EXPANDED_BG_HEIGHT_PX = 256
    }
}
