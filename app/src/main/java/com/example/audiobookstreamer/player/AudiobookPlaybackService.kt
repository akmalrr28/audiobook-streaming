package com.example.audiobookstreamer.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.audiobookstreamer.AudiobookApplication
import com.example.audiobookstreamer.MainActivity
import com.example.audiobookstreamer.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Pure builder for Android 13–16 SystemUI media notification secondary button preferences:
 * - **Standard primary OS slots (`ACTION_SKIP_TO_PREVIOUS` / `ACTION_SKIP_TO_NEXT`):**
 *   Mapped in [ChapterAwarePlayer] to Quick Rewind & Quick Forward so Control Center,
 *   Output Switcher, OEM Floating Island / Live Alerts, and Lock Screen always rewind/forward.
 * - **Secondary notification slots:** Previous Chapter (`|«`) & Next Chapter (`»|`) using
 *   visually distinct chapter-jump icons so the full Notification Shade shows all 5 controls
 *   without duplicating the standard `|<` / `>|` icons.
 */
@OptIn(UnstableApi::class)
internal object NotificationMediaButtonBuilder {

    internal data class ButtonSpec(
        val customAction: String,
        val displayName: String,
        val customIconResId: Int,
        val primarySlot: Int
    )

    internal fun describeButtons(
        hasPreviousChapter: Boolean,
        hasNextChapter: Boolean
    ): List<ButtonSpec> {
        val specs = mutableListOf<ButtonSpec>()
        if (hasPreviousChapter) {
            specs += ButtonSpec(
                customAction = PlaybackCommands.ACTION_PREVIOUS_CHAPTER,
                displayName = "Previous chapter",
                customIconResId = R.drawable.ic_notif_prev_chapter,
                primarySlot = CommandButton.SLOT_BACK_SECONDARY
            )
        }
        if (hasNextChapter) {
            specs += ButtonSpec(
                customAction = PlaybackCommands.ACTION_NEXT_CHAPTER,
                displayName = "Next chapter",
                customIconResId = R.drawable.ic_notif_next_chapter,
                primarySlot = CommandButton.SLOT_FORWARD_SECONDARY
            )
        }
        return specs
    }

    fun build(
        hasPreviousChapter: Boolean,
        hasNextChapter: Boolean
    ): List<CommandButton> {
        return describeButtons(hasPreviousChapter, hasNextChapter).map { spec ->
            val command = if (spec.customAction == PlaybackCommands.ACTION_PREVIOUS_CHAPTER) {
                PlaybackCommands.COMMAND_PREVIOUS_CHAPTER
            } else {
                PlaybackCommands.COMMAND_NEXT_CHAPTER
            }
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(spec.customIconResId)
                .setDisplayName(spec.displayName)
                .setSessionCommand(command)
                .setSlots(spec.primarySlot, CommandButton.SLOT_OVERFLOW)
                .build()
        }
    }
}

/**
 * Foreground MediaSessionService keeping audiobook playback alive with screen off,
 * exposing Android 13–16 media notification slots, chapter-scoped scrubbing,
 * Quick Settings media resumption, and Bluetooth headset controls.
 */
@OptIn(UnstableApi::class)
class AudiobookPlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sessionManager: PlaybackSessionManager? = null
    private var mediaSession: MediaSession? = null
    private var notificationProvider: AudiobookNotificationProvider? = null
    private var lastChapterButtonPair: Pair<Boolean, Boolean>? = null

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val baseResult = super.onConnect(session, controller)
            val sessionCommandsBuilder = baseResult.availableSessionCommands.buildUpon()
            PlaybackCommands.ALL_CUSTOM_COMMANDS.forEach { command ->
                sessionCommandsBuilder.add(command)
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(sessionCommandsBuilder.build())
                .setMediaButtonPreferences(currentMediaButtonPreferences())
                .build()
        }

        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            val keyEvent = extractMediaKeyEvent(intent)
            if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN) {
                when (keyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        sessionManager?.seekByConfiguredDelta(forward = false)
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        sessionManager?.seekByConfiguredDelta(forward = true)
                        return true
                    }
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val manager = sessionManager
                ?: return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_UNKNOWN))

            return when (customCommand.customAction) {
                PlaybackCommands.ACTION_LOAD_BOOK -> {
                    val filePath = args.getString(PlaybackCommands.EXTRA_FILE_PATH).orEmpty()
                    val displayName = args.getString(PlaybackCommands.EXTRA_DISPLAY_NAME)
                    val relativePath = args.getString(PlaybackCommands.EXTRA_RELATIVE_PATH)
                    if (filePath.isBlank()) {
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                    } else {
                        manager.loadBook(
                            filePath = filePath,
                            displayNameOverride = displayName,
                            relativePathOverride = relativePath
                        )
                        Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                    }
                }
                PlaybackCommands.ACTION_PREVIOUS_CHAPTER -> {
                    manager.previousChapter()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_NEXT_CHAPTER -> {
                    manager.nextChapter()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_SEEK_BACK -> {
                    manager.seekByConfiguredDelta(forward = false)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_SEEK_FORWARD -> {
                    manager.seekByConfiguredDelta(forward = true)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_SEEK_ABSOLUTE -> {
                    val positionMs = args.getLong(PlaybackCommands.EXTRA_POSITION_MS, 0L)
                    manager.seekTo(positionMs)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_SKIP_BY -> {
                    val deltaMs = args.getLong(PlaybackCommands.EXTRA_DELTA_MS, 0L)
                    manager.seekByDelta(deltaMs)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_PERSIST_PROGRESS -> {
                    manager.persistProgressNow()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_CLEAR_CACHE -> {
                    manager.clearCacheSafely()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                PlaybackCommands.ACTION_STOP_PLAYBACK -> {
                    manager.stopPlaybackSafely()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val manager = sessionManager
                ?: return Futures.immediateFailedFuture(IllegalStateException("PlaybackSessionManager unavailable"))
            val resultFuture = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            serviceScope.launch {
                val snapshot = runCatching { manager.buildLastPlayedResumptionSnapshot() }.getOrNull()
                if (snapshot == null) {
                    resultFuture.setException(IllegalStateException("No previously played audiobook to resume"))
                    return@launch
                }
                val (mediaItem, startPosMs) = snapshot
                if (isForPlayback) {
                    manager.resumeLastPlayedFromSystem()
                }
                resultFuture.set(
                    MediaSession.MediaItemsWithStartPosition(
                        listOf(mediaItem),
                        0,
                        startPosMs
                    )
                )
            }
            return resultFuture
        }
    }

    override fun onCreate() {
        super.onCreate()
        val app = application as AudiobookApplication
        val provider = AudiobookNotificationProvider(
            context = this,
            bookCoverRepository = app.bookCoverRepository,
            playerStateProvider = { app.playbackStateStore.current },
            settingsProvider = { app.latestSettings }
        )
        notificationProvider = provider
        setMediaNotificationProvider(provider)
        val manager = PlaybackSessionManager(
            context = this,
            settingsRepository = app.settingsRepository,
            settingsProvider = { app.latestSettings },
            progressRepository = app.progressRepository,
            chapterCacheRepository = app.chapterCacheRepository,
            mediaCacheManager = app.mediaCacheManager,
            stateStore = app.playbackStateStore,
            bookCoverRepository = app.bookCoverRepository,
            headerCache = app.mp4HeaderCache,
            onLiveNotificationTick = { force -> provider.refreshLiveProgress(force = force) },
            onMediaControlsChanged = { syncMediaButtonPreferences() },
            localDownloadUriProvider = { bookId -> app.bookDownloadManager.resolvePlayableLocalUri(bookId) },
            onSyncPullBeforeLoad = { app.syncProgressWithWebDav(pushIfDirty = false) },
            onSyncPushAfterSave = { app.syncProgressWithWebDav(pushIfDirty = true) }
        )
        sessionManager = manager

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, manager.sessionPlayer)
            .setSessionActivity(sessionActivity)
            .setCallback(sessionCallback)
            .setMediaButtonPreferences(currentMediaButtonPreferences())
            .build()

        // Keep Android 13–16 notification skip buttons synced immediately when user edits skip seconds in Settings.
        serviceScope.launch {
            app.settingsRepository.settingsFlow.collect {
                syncMediaButtonPreferences()
            }
        }
    }

    private fun currentMediaButtonPreferences(): List<CommandButton> {
        val app = application as AudiobookApplication
        val uiState = app.playbackStateStore.current
        return NotificationMediaButtonBuilder.build(
            hasPreviousChapter = uiState.hasPreviousChapter,
            hasNextChapter = uiState.hasNextChapter
        )
    }

    private fun syncMediaButtonPreferences() {
        val session = mediaSession ?: return
        val app = application as AudiobookApplication
        val uiState = app.playbackStateStore.current
        val pair = uiState.hasPreviousChapter to uiState.hasNextChapter
        if (pair == lastChapterButtonPair) return
        lastChapterButtonPair = pair
        session.setMediaButtonPreferences(
            NotificationMediaButtonBuilder.build(
                hasPreviousChapter = pair.first,
                hasNextChapter = pair.second
            )
        )
    }

    @Suppress("DEPRECATION")
    private fun extractMediaKeyEvent(intent: Intent): KeyEvent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        sessionManager?.persistProgressNow()
        val player = mediaSession?.player
        if (player == null ||
            !player.playWhenReady ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        notificationProvider?.clearLiveBinding()
        notificationProvider = null
        mediaSession?.release()
        mediaSession = null
        sessionManager?.release()
        sessionManager = null
        super.onDestroy()
    }
}
