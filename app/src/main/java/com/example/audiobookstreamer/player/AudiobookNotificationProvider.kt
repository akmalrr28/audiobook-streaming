package com.example.audiobookstreamer.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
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
    private val powerManager = appContext.getSystemService(PowerManager::class.java)
    private val defaultProvider = DefaultMediaNotificationProvider.Builder(appContext)
        .setChannelId(CHANNEL_ID)
        .setChannelName(R.string.notification_channel_playback)
        .build()
        .apply {
            setSmallIcon(R.drawable.ic_notif_headphones)
        }

    private val cacheLock = Any()
    private var cachedCoverPath: String? = null
    private var cachedCompactBg: Bitmap? = null
    private var cachedExpandedBg: Bitmap? = null

    private data class ActiveNotificationBinding(
        val mediaSession: MediaSession,
        val customLayout: ImmutableList<CommandButton>,
        val actionFactory: MediaNotification.ActionFactory,
        val callback: MediaNotification.Provider.Callback
    )

    private var activeBinding: ActiveNotificationBinding? = null
    private var lastPostedElapsedSec: Long = -1L
    private var lastPostedProgressStep: Int = -1
    private var lastPostedRealtimeMs: Long = 0L

    /**
     * Pushes a lightweight live update for the custom expanded notification progress bar & elapsed
     * timestamp on Android <= 12 (API <= 32) while audio is actively playing and the screen is on.
     *
     * Media3's `MediaNotificationManager` only calls [createNotification] on discrete state/metadata
     * events (pause, seek, chapter change), so steady playback requires pushing progress refreshes
     * through the provider's [MediaNotification.Provider.Callback].
     */
    fun refreshLiveProgress(force: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        val binding = activeBinding ?: return
        val player = binding.mediaSession.player
        if (!force && !player.isPlaying) return
        if (!force && powerManager?.isInteractive == false) return

        val uiState = playerStateProvider()
        val seekerWindow = ChapterNavigator.resolveSeekerWindow(
            chapters = uiState.chapters,
            activeChapterIndex = uiState.activeChapterIndex,
            totalDurationMs = uiState.durationMs
        )
        if (seekerWindow.durationMs <= 0L) return

        val currentBookPosMs = uiState.currentPositionMs.coerceAtLeast(0L)
        val elapsedSec = seekerWindow.positionInWindowMs(currentBookPosMs) / 1_000L
        val progressStep = (seekerWindow.fractionForBookPosition(currentBookPosMs) * PROGRESS_MAX)
            .toInt()
            .coerceIn(0, PROGRESS_MAX)
        val nowMs = SystemClock.elapsedRealtime()

        if (!force && !shouldPostLiveProgressUpdate(
                elapsedSec = elapsedSec,
                lastPostedElapsedSec = lastPostedElapsedSec,
                progressStep = progressStep,
                lastPostedProgressStep = lastPostedProgressStep,
                nowMs = nowMs,
                lastPostedRealtimeMs = lastPostedRealtimeMs
            )
        ) {
            return
        }

        val updated = buildCustomNotification(
            mediaSession = binding.mediaSession,
            actionFactory = binding.actionFactory
        )
        binding.callback.onNotificationChanged(updated)
    }

    fun clearLiveBinding() {
        activeBinding = null
        lastPostedElapsedSec = -1L
        lastPostedProgressStep = -1
        lastPostedRealtimeMs = 0L
    }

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

        activeBinding = ActiveNotificationBinding(
            mediaSession = mediaSession,
            customLayout = customLayout,
            actionFactory = actionFactory,
            callback = onNotificationChangedCallback
        )
        return buildCustomNotification(mediaSession, actionFactory)
    }

    private fun buildCustomNotification(
        mediaSession: MediaSession,
        actionFactory: MediaNotification.ActionFactory
    ): MediaNotification {
        ensureNotificationChannel()

        val player = mediaSession.player
        val metadata = player.mediaMetadata
        val uiState = playerStateProvider()
        val settings = settingsProvider()

        val title = metadata.title?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook Streamer"
        val subtitle = metadata.artist?.toString()?.takeIf { it.isNotBlank() } ?: "Audiobook"
        val isPlaying = player.playWhenReady && player.playbackState != Player.STATE_ENDED
        val canPrev = uiState.hasPreviousChapter
        val canNext = uiState.hasNextChapter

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
        val currentBookPosMs = uiState.currentPositionMs.coerceAtLeast(0L)
        val chapterElapsedMs = seekerWindow.positionInWindowMs(currentBookPosMs)
        val chapterDurationMs = seekerWindow.durationMs
        val chapterProgressFraction = seekerWindow.fractionForBookPosition(currentBookPosMs)
        val progressStep = (chapterProgressFraction * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX)

        lastPostedElapsedSec = chapterElapsedMs / 1_000L
        lastPostedProgressStep = progressStep
        lastPostedRealtimeMs = SystemClock.elapsedRealtime()

        val prevIntent = actionFactory.createCustomAction(
            mediaSession,
            IconCompat.createWithResource(appContext, R.drawable.ic_notif_prev),
            "Previous chapter",
            PlaybackCommands.ACTION_PREVIOUS_CHAPTER,
            Bundle.EMPTY
        ).actionIntent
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
        val nextIntent = actionFactory.createCustomAction(
            mediaSession,
            IconCompat.createWithResource(appContext, R.drawable.ic_notif_next),
            "Next chapter",
            PlaybackCommands.ACTION_NEXT_CHAPTER,
            Bundle.EMPTY
        ).actionIntent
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
                    progressStep,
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

    internal companion object {
        const val CHANNEL_ID = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID
        const val CHANNEL_NAME = "Audiobook playback"
        const val PROGRESS_MAX = 1000
        const val MIN_LIVE_UPDATE_INTERVAL_MS = 900L
        // Match real Android notification banner aspect ratios (360dp x 64dp and 360dp x 164dp)
        // in compact RGB_565 (~370 KB combined) so 1 Hz live progress updates stay lightweight over Binder.
        const val COMPACT_BG_WIDTH_PX = 540
        const val COMPACT_BG_HEIGHT_PX = 96
        const val EXPANDED_BG_WIDTH_PX = 540
        const val EXPANDED_BG_HEIGHT_PX = 246

        internal fun shouldPostLiveProgressUpdate(
            elapsedSec: Long,
            lastPostedElapsedSec: Long,
            progressStep: Int,
            lastPostedProgressStep: Int,
            nowMs: Long,
            lastPostedRealtimeMs: Long
        ): Boolean {
            if (elapsedSec == lastPostedElapsedSec && progressStep == lastPostedProgressStep) {
                return false
            }
            return (nowMs - lastPostedRealtimeMs) >= MIN_LIVE_UPDATE_INTERVAL_MS
        }
    }
}
