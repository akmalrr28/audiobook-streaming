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
 *   Provided natively by [ChapterAwarePlayer] so Control Center, Output Switcher, OEM Floating
 *   Island / Live Alerts, and Lock Screen all have active Previous/Next Chapter controls.
 * - **Secondary notification slots:** Quick Rewind (`SLOT_BACK_SECONDARY`) & Quick Forward
 *   (`SLOT_FORWARD_SECONDARY`) so the full Notification Tray shows all 5 buttons without duplicates.
 */
@OptIn(UnstableApi::class)
internal object NotificationMediaButtonBuilder {

    internal data class ButtonSpec(
        val customAction: String,
        val displayName: String,
        val iconConstant: Int,
        val primarySlot: Int
    )

    internal fun describeButtons(
        skipBackSeconds: Int,
        skipForwardSeconds: Int
    ): List<ButtonSpec> {
        val safeBack = PlaybackRewindConfig.clampSkipSec(skipBackSeconds)
        val safeForward = PlaybackRewindConfig.clampSkipSec(skipForwardSeconds)
        return listOf(
            ButtonSpec(
                customAction = PlaybackCommands.ACTION_SEEK_BACK,
                displayName = "Rewind ${safeBack}s",
                iconConstant = resolveRewindIcon(safeBack),
                primarySlot = CommandButton.SLOT_BACK_SECONDARY
            ),
            ButtonSpec(
                customAction = PlaybackCommands.ACTION_SEEK_FORWARD,
                displayName = "Forward ${safeForward}s",
                iconConstant = resolveForwardIcon(safeForward),
                primarySlot = CommandButton.SLOT_FORWARD_SECONDARY
            )
        )
    }

    fun build(
        skipBackSeconds: Int,
        skipForwardSeconds: Int
    ): List<CommandButton> {
        return describeButtons(skipBackSeconds, skipForwardSeconds).map { spec ->
            val command = if (spec.customAction == PlaybackCommands.ACTION_SEEK_BACK) {
                PlaybackCommands.COMMAND_SEEK_BACK
            } else {
                PlaybackCommands.COMMAND_SEEK_FORWARD
            }
            CommandButton.Builder(spec.iconConstant)
                .setDisplayName(spec.displayName)
                .setSessionCommand(command)
                .setSlots(spec.primarySlot, CommandButton.SLOT_OVERFLOW)
                .build()
        }
    }

    internal fun resolveRewindIcon(seconds: Int): Int = when (seconds) {
        5 -> CommandButton.ICON_SKIP_BACK_5
        10 -> CommandButton.ICON_SKIP_BACK_10
        15 -> CommandButton.ICON_SKIP_BACK_15
        30 -> CommandButton.ICON_SKIP_BACK_30
        else -> CommandButton.ICON_SKIP_BACK
    }

    internal fun resolveForwardIcon(seconds: Int): Int = when (seconds) {
        5 -> CommandButton.ICON_SKIP_FORWARD_5
        10 -> CommandButton.ICON_SKIP_FORWARD_10
        15 -> CommandButton.ICON_SKIP_FORWARD_15
        30 -> CommandButton.ICON_SKIP_FORWARD_30
        else -> CommandButton.ICON_SKIP_FORWARD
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
    private var lastSkipButtonPair: Pair<Int, Int>? = null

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
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        sessionManager?.previousChapter()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        sessionManager?.nextChapter()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        sessionManager?.seekByConfiguredDelta(forward = false)
                        return true
                    }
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
        val settings = app.latestSettings
        return NotificationMediaButtonBuilder.build(
            skipBackSeconds = settings.skipBackSeconds,
            skipForwardSeconds = settings.skipForwardSeconds
        )
    }

    private fun syncMediaButtonPreferences() {
        val session = mediaSession ?: return
        val app = application as AudiobookApplication
        val settings = app.latestSettings
        val pair = PlaybackRewindConfig.clampSkipSec(settings.skipBackSeconds) to
            PlaybackRewindConfig.clampSkipSec(settings.skipForwardSeconds)
        if (pair == lastSkipButtonPair) return
        lastSkipButtonPair = pair
        session.setMediaButtonPreferences(
            NotificationMediaButtonBuilder.build(
                skipBackSeconds = pair.first,
                skipForwardSeconds = pair.second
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
