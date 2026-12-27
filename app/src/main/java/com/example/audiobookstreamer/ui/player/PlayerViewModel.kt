package com.example.audiobookstreamer.ui.player

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.audiobookstreamer.data.db.BookProgressEntity
import com.example.audiobookstreamer.data.model.WebDavItem
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.preferences.SettingsRepository
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.player.AudiobookPlaybackService
import com.example.audiobookstreamer.player.MediaCacheManager
import com.example.audiobookstreamer.player.PlaybackCommands
import com.example.audiobookstreamer.player.PlaybackPositionHelper
import com.example.audiobookstreamer.player.PlaybackSpeedConfig
import com.example.audiobookstreamer.player.PlaybackStateStore
import com.example.audiobookstreamer.player.PlayerUiState
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Connects the Compose player UI to [AudiobookPlaybackService] via Media3 [MediaController].
 */
class PlayerViewModel(
    context: Context,
    private val settingsRepository: SettingsRepository,
    progressRepository: ProgressRepository,
    private val mediaCacheManager: MediaCacheManager,
    playbackStateStore: PlaybackStateStore
) : ViewModel() {

    private val appContext = context.applicationContext
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    val playerState: StateFlow<PlayerUiState> = playbackStateStore.uiState

    val lastPlayedBook: StateFlow<BookProgressEntity?> = progressRepository.observeLastPlayed().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = null
    )

    val settingsState: StateFlow<WebDavSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = WebDavSettings()
    )

    private data class LastLoadRequest(
        val filePath: String,
        val displayName: String?,
        val relativePath: String?
    )

    private var lastLoadRequest: LastLoadRequest? = null

    init {
        connectToService()
    }

    fun openBook(item: WebDavItem) {
        val displayPath = item.relativePath.ifBlank { item.url }
        lastLoadRequest = LastLoadRequest(
            filePath = item.bookId,
            displayName = item.name,
            relativePath = displayPath
        )
        viewModelScope.launch {
            settingsRepository.saveLastFilePath(displayPath)
        }
        withController { controller ->
            controller.sendCustomCommand(
                PlaybackCommands.COMMAND_LOAD_BOOK,
                PlaybackCommands.buildLoadBookArgs(
                    filePath = item.bookId,
                    displayName = item.name,
                    relativePath = displayPath
                )
            )
        }
    }

    fun resumeBook(book: BookProgressEntity) {
        val displayPath = book.relativePath.ifBlank { book.bookId }
        lastLoadRequest = LastLoadRequest(
            filePath = book.bookId,
            displayName = book.title,
            relativePath = displayPath
        )
        viewModelScope.launch {
            settingsRepository.saveLastFilePath(displayPath)
        }
        withController { controller ->
            controller.sendCustomCommand(
                PlaybackCommands.COMMAND_LOAD_BOOK,
                PlaybackCommands.buildLoadBookArgs(
                    filePath = book.bookId,
                    displayName = book.title,
                    relativePath = displayPath
                )
            )
        }
    }

    fun retryCurrentBook() {
        val req = lastLoadRequest
        if (req != null) {
            withController { controller ->
                controller.sendCustomCommand(
                    PlaybackCommands.COMMAND_LOAD_BOOK,
                    PlaybackCommands.buildLoadBookArgs(
                        filePath = req.filePath,
                        displayName = req.displayName,
                        relativePath = req.relativePath
                    )
                )
            }
            return
        }
        lastPlayedBook.value?.let { resumeBook(it) }
    }

    fun skipBy(deltaMs: Long) {
        withController { controller ->
            val currentPos = controller.currentPosition.coerceAtLeast(0L)
            val duration = controller.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                ?: playerState.value.durationMs
            val target = PlaybackPositionHelper.computeSkipTargetMs(
                currentPositionMs = currentPos,
                deltaMs = deltaMs,
                durationMs = duration,
                chapters = playerState.value.chapters
            )
            if (kotlin.math.abs(target - currentPos) < 50L) return@withController
            controller.seekTo(target)
        }
    }

    fun togglePlayPause() {
        withController { controller ->
            if (controller.playbackState == Player.STATE_ENDED) {
                controller.seekTo(0L)
                controller.playWhenReady = true
            } else if (controller.isPlaying) {
                controller.pause()
            } else {
                controller.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        withController { controller ->
            val duration = controller.duration.takeIf { it != C.TIME_UNSET && it > 0L }
            val clamped = if (duration != null) {
                positionMs.coerceIn(0L, duration)
            } else {
                positionMs.coerceAtLeast(0L)
            }
            controller.seekTo(clamped)
        }
    }

    fun previousChapter() {
        withController { controller ->
            controller.sendCustomCommand(PlaybackCommands.COMMAND_PREVIOUS_CHAPTER, Bundle.EMPTY)
        }
    }

    fun nextChapter() {
        withController { controller ->
            controller.sendCustomCommand(PlaybackCommands.COMMAND_NEXT_CHAPTER, Bundle.EMPTY)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = PlaybackSpeedConfig.clampAndSnap(speed)
        withController { controller ->
            controller.setPlaybackSpeed(normalized)
        }
    }

    fun persistProgressNow() {
        val controller = mediaController ?: return
        if (controller.isConnected) {
            controller.sendCustomCommand(PlaybackCommands.COMMAND_PERSIST_PROGRESS, Bundle.EMPTY)
        }
    }

    fun stopPlayback() {
        lastLoadRequest = null
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            controller.sendCustomCommand(PlaybackCommands.COMMAND_STOP_PLAYBACK, Bundle.EMPTY)
        } else {
            withController { connected ->
                connected.sendCustomCommand(PlaybackCommands.COMMAND_STOP_PLAYBACK, Bundle.EMPTY)
            }
        }
    }

    suspend fun clearPlaybackCache() {
        val controller = mediaController
        if (controller != null && controller.isConnected) {
            val future = controller.sendCustomCommand(PlaybackCommands.COMMAND_CLEAR_CACHE, Bundle.EMPTY)
            suspendCancellableCoroutine<Unit> { cont ->
                future.addListener(
                    {
                        try {
                            future.get()
                            cont.resume(Unit)
                        } catch (e: Exception) {
                            cont.resumeWithException(e)
                        }
                    },
                    ContextCompat.getMainExecutor(appContext)
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                mediaCacheManager.clearAllCache()
            }
        }
    }

    private fun connectToService(onConnected: ((MediaController) -> Unit)? = null) {
        val existing = mediaController
        if (existing != null && existing.isConnected) {
            onConnected?.invoke(existing)
            return
        }

        val currentFuture = controllerFuture
        if (currentFuture != null && !currentFuture.isCancelled) {
            if (onConnected != null) {
                currentFuture.addListener({
                    runCatching { currentFuture.get() }.getOrNull()?.let { controller ->
                        mediaController = controller
                        onConnected(controller)
                    }
                }, ContextCompat.getMainExecutor(appContext))
            }
            return
        }

        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, AudiobookPlaybackService::class.java)
        )
        val future = MediaController.Builder(appContext, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull()
            if (controller != null) {
                mediaController = controller
                onConnected?.invoke(controller)
            } else {
                controllerFuture = null
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    private fun withController(action: (MediaController) -> Unit) {
        connectToService(onConnected = action)
    }

    override fun onCleared() {
        mediaController = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onCleared()
    }

    class Factory(
        private val context: Context,
        private val settingsRepository: SettingsRepository,
        private val progressRepository: ProgressRepository,
        private val mediaCacheManager: MediaCacheManager,
        private val playbackStateStore: PlaybackStateStore
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PlayerViewModel(
                context.applicationContext,
                settingsRepository,
                progressRepository,
                mediaCacheManager,
                playbackStateStore
            ) as T
        }
    }
}
