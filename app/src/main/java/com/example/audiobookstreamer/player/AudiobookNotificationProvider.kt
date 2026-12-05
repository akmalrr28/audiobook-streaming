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
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.ui.common.TimeFormatter
import com.google.common.collect.ImmutableList

/**
 * Custom [MediaNotification.Provider] delivering rich, non-stretched cover art backgrounds:
 * - **Android 13+ (API 33+):** Delegates to Media3's native [DefaultMediaNotificationProvider],
 *   where Android SystemUI renders `MediaMetadata.artworkData` as a native full-bleed background.
 * - **Android 12 and below (e.g. Android 10):** Builds a custom scrimmed full-bleed cover art
 *   `RemoteViews` notification:
 *     - **Compact (64dp / lock screen):** Slim view with book title, chapter, and Quick Rewind / Play-Pause / Quick Forward.
 *     - **Expanded (164dp / swiped down):** Full chapter progress bar + elapsed/duration timestamps and
 *       5-button transport (Prev Chapter · Quick Rewind · Play/Pause · Quick Forward · Next Chapter).
 */
@OptIn(UnstableApi::class)
class AudiobookNotificationProvider(
    context: Context,
    private val bookCoverRepository: BookCoverRepository,
    private val playerStateProvider: () -> PlayerUiState,
    private val settingsProvider: () -> WebDavSettings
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
        val uiState = playerStateProvider()
        val settings = settingsProvider()

        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook Streamer"
        val subtitle = metadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook"
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val canPrev = player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)
        val canNext = player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)

        val skipBackLabel = PlaybackRewindConfig.clampSkipSec(settings.skipBackSeconds).toString()
        val skipForwardLabel = PlaybackRewindConfig.clampSkipSec(settings.skipForwardSeconds).toString()

        val coverPath = bookCoverRepository.getCachedCoverPath(uiState.activeBookId)
        val (compactBg, expandedBg) = resolveNotificationBackgrounds(coverPath)

        // Current-chapter progress window for the expanded notification seeker bar
        val seekerWindow = ChapterNavigator.resolveSeekerWindow(
            chapters = uiState.chapters,
            activeChapterIndex = uiState.activeChapterIndex,
            totalDurationMs = uiState.durationMs
        )
        val currentBookPosMs = player.currentPosition.coerceAtLeast(0L)
        val chapterElapsedMs = seekerWindow.positionInWindowMs(currentBookPosMs)
        val chapterDurationMs = seekerWindow.durationMs
        val chapterProgressFraction = seekerWindow.fractionForBookPosition(currentBookPosMs)

        val prevIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_SEEK_TO_PREVIOUS
        )
        val rewindIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_SEEK_BACK
        )
        val playPauseIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_PLAY_PAUSE
        )
        val forwardIntent = actionFactory.createMediaActionPendingIntent(
            mediaSession,
            Player.COMMAND_SEEK_FORWARD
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
            setTextViewText(R.id.notif_rewind_label, skipBackLabel)
            setTextViewText(R.id.notif_forward_label, skipForwardLabel)
            setOnClickPendingIntent(R.id.notif_rewind, rewindIntent)
            setImageViewResource(
                R.id.notif_play_pause,
                if (isPlaying) R.drawable.ic_notif_pause else R.drawable.ic_notif_play
            )
            setOnClickPendingIntent(R.id.notif_play_pause, playPauseIntent)
            setOnClickPendingIntent(R.id.notif_forward, forwardIntent)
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

            if (chapterDurationMs > 0L) {
                setViewVisibility(R.id.notif_progress_row, View.VISIBLE)
                setTextViewText(R.id.notif_elapsed, TimeFormatter.formatMs(chapterElapsedMs))
                setTextViewText(R.id.notif_duration, TimeFormatter.formatMs(chapterDurationMs))
                setProgressBar(
                    R.id.notif_progress_bar,
                    PROGRESS_MAX,
                    (chapterProgressFraction * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX),
                    false
                )
            } else {
                setViewVisibility(R.id.notif_progress_row, View.GONE)
            }

            setTextViewText(R.id.notif_rewind_label, skipBackLabel)
            setTextViewText(R.id.notif_forward_label, skipForwardLabel)
            setOnClickPendingIntent(R.id.notif_rewind, rewindIntent)
            setOnClickPendingIntent(R.id.notif_forward, forwardIntent)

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
        const val PROGRESS_MAX = 1000
        // Match real Android notification banner aspect ratios (360dp x 64dp and 360dp x 164dp).
        const val COMPACT_BG_WIDTH_PX = 720
        const val COMPACT_BG_HEIGHT_PX = 128
        const val EXPANDED_BG_WIDTH_PX = 720
        const val EXPANDED_BG_HEIGHT_PX = 328
    }
}
