package com.example.audiobookstreamer.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.audiobookstreamer.AudiobookApplication
import com.example.audiobookstreamer.MainActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Foreground MediaSessionService keeping audiobook playback alive with screen off,
 * exposing media notification, lock-screen, and Bluetooth headset controls.
 */
@OptIn(UnstableApi::class)
class AudiobookPlaybackService : MediaSessionService() {

    private var sessionManager: PlaybackSessionManager? = null
    private var mediaSession: MediaSession? = null
    private var notificationProvider: AudiobookNotificationProvider? = null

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
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommandsBuilder.build())
                .build()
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
            .build()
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
        notificationProvider?.clearLiveBinding()
        notificationProvider = null
        mediaSession?.release()
        mediaSession = null
        sessionManager?.release()
        sessionManager = null
        super.onDestroy()
    }
}
