package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Controls ExoPlayer lifecycle for Phase 1 single-file WebDAV streaming.
 */
class SingleFilePlayerController(
    context: Context
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private var player: ExoPlayer? = null
    private var positionTickerJob: Job? = null

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val status = when (playbackState) {
                Player.STATE_IDLE -> PlaybackStatus.IDLE
                Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
                Player.STATE_READY -> PlaybackStatus.READY
                Player.STATE_ENDED -> PlaybackStatus.ENDED
                else -> PlaybackStatus.IDLE
            }
            updatePlayerMetrics(statusOverride = status, clearError = playbackState != Player.STATE_IDLE)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTicker()
            } else {
                stopPositionTicker()
                updatePlayerMetrics()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopPositionTicker()
            _uiState.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    isPlaying = false,
                    errorMessage = mapPlaybackError(error)
                )
            }
        }
    }

    fun loadAndPlay(settings: WebDavSettings, filePath: String) {
        if (!settings.hasCredentials) {
            _uiState.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    errorMessage = "Lengkapi URL WebDAV, username, dan password di menu Pengaturan dulu."
                )
            }
            return
        }

        val resolvedUrl = WebDavUrlResolver.resolveFileUrl(settings.baseUrl, filePath).getOrElse { err ->
            _uiState.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    errorMessage = err.message ?: "URL file tidak valid."
                )
            }
            return
        }

        releasePlayerInstance()

        val displayTitle = resolvedUrl.pathSegments.lastOrNull { it.isNotEmpty() } ?: filePath
        _uiState.value = PlayerUiState(
            status = PlaybackStatus.LOADING,
            activeBookTitle = displayTitle
        )

        val newPlayer = StreamingPlayerFactory.create(
            context = appContext,
            settings = settings,
            onRangeDiagnostics = { diagnostics ->
                _uiState.update { state ->
                    state.copy(rangeDiagnostics = diagnostics)
                }
            }
        )
        player = newPlayer
        newPlayer.addListener(playerListener)
        newPlayer.setMediaItem(MediaItem.fromUri(resolvedUrl.toString()))
        newPlayer.prepare()
        newPlayer.playWhenReady = true
    }

    fun togglePlayPause() {
        val currentPlayer = player ?: return
        if (currentPlayer.playbackState == Player.STATE_ENDED) {
            currentPlayer.seekTo(0L)
            currentPlayer.playWhenReady = true
        } else if (currentPlayer.isPlaying) {
            currentPlayer.pause()
        } else {
            currentPlayer.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val currentPlayer = player ?: return
        val duration = currentPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
        val clamped = if (duration != null) {
            positionMs.coerceIn(0L, duration)
        } else {
            positionMs.coerceAtLeast(0L)
        }
        currentPlayer.seekTo(clamped)
        _uiState.update { it.copy(currentPositionMs = clamped) }
    }

    fun release() {
        stopPositionTicker()
        releasePlayerInstance()
        scope.cancel()
    }

    private fun releasePlayerInstance() {
        stopPositionTicker()
        player?.let { existing ->
            existing.removeListener(playerListener)
            existing.release()
        }
        player = null
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                updatePlayerMetrics()
                delay(POSITION_POLL_INTERVAL_MS)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun updatePlayerMetrics(
        statusOverride: PlaybackStatus? = null,
        clearError: Boolean = false
    ) {
        val currentPlayer = player ?: return
        val duration = currentPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = currentPlayer.currentPosition.coerceAtLeast(0L)

        _uiState.update { state ->
            state.copy(
                status = statusOverride ?: state.status,
                isPlaying = currentPlayer.isPlaying,
                currentPositionMs = position,
                durationMs = duration,
                errorMessage = if (clearError) null else state.errorMessage
            )
        }
    }

    @OptIn(UnstableApi::class)
    private fun mapPlaybackError(error: PlaybackException): String {
        val cause = error.cause
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            return when (cause.responseCode) {
                401 -> "Autentikasi gagal (HTTP 401). Periksa username atau App Password."
                403 -> "Akses ditolak (HTTP 403)."
                404 -> "File .m4b tidak ditemukan di server (HTTP 404)."
                else -> "Server mengembalikan HTTP ${cause.responseCode}."
            }
        }
        return error.localizedMessage ?: "Gagal memutar audio (${error.errorCodeName})."
    }

    private companion object {
        const val POSITION_POLL_INTERVAL_MS = 500L
    }
}
