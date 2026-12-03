package com.example.audiobookstreamer.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.example.audiobookstreamer.data.model.WebDavSettings
import com.example.audiobookstreamer.data.progress.ProgressRepository
import com.example.audiobookstreamer.data.progress.ResumePositionCalculator
import com.example.audiobookstreamer.data.webdav.ChapterClient
import com.example.audiobookstreamer.data.webdav.ChapterFetchResult
import com.example.audiobookstreamer.data.webdav.WebDavUrlResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Controls ExoPlayer lifecycle, sidecar chapter loading, and Room progress persistence.
 */
class SingleFilePlayerController(
    context: Context,
    private val progressRepository: ProgressRepository,
    private val chapterClient: ChapterClient = ChapterClient()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(PlayerUiState())
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    private var player: ExoPlayer? = null
    private var positionTickerJob: Job? = null
    private var autoSaveJob: Job? = null
    private var chapterFetchJob: Job? = null
    private var loadJob: Job? = null

    private var activeBookId: String? = null
    private var activeRelativePath: String = ""
    private var activePlaybackSpeed: Float = 1.0f
    private var hasReachedReadyForCurrentBook: Boolean = false

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                hasReachedReadyForCurrentBook = true
            }
            val status = when (playbackState) {
                Player.STATE_IDLE -> PlaybackStatus.IDLE
                Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
                Player.STATE_READY -> PlaybackStatus.READY
                Player.STATE_ENDED -> PlaybackStatus.ENDED
                else -> PlaybackStatus.IDLE
            }
            updatePlayerMetrics(statusOverride = status, clearError = playbackState != Player.STATE_IDLE)
            if (playbackState == Player.STATE_ENDED) {
                persistProgressNow()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _uiState.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startPositionTicker()
                startAutoSaveTicker()
            } else {
                stopPositionTicker()
                stopAutoSaveTicker()
                updatePlayerMetrics()
                persistProgressNow()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            stopPositionTicker()
            stopAutoSaveTicker()
            persistProgressNow()
            _uiState.update {
                it.copy(
                    status = PlaybackStatus.ERROR,
                    isPlaying = false,
                    errorMessage = mapPlaybackError(error)
                )
            }
        }
    }

    fun loadAndPlay(
        settings: WebDavSettings,
        filePath: String,
        displayNameOverride: String? = null,
        relativePathOverride: String? = null
    ) {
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

        persistProgressNow()
        loadJob?.cancel()
        releasePlayerInstance()

        val bookId = resolvedUrl.toString()
        val displayTitle = displayNameOverride?.takeIf { it.isNotBlank() }
            ?: resolvedUrl.pathSegments.lastOrNull { it.isNotEmpty() }
            ?: filePath
        val resolvedRelativePath = relativePathOverride?.takeIf { it.isNotBlank() }
            ?: settings.baseUrl.trim().toHttpUrlOrNull()?.let { base ->
                WebDavUrlResolver.computeRelativePath(base, resolvedUrl)
            }.orEmpty()

        activeBookId = bookId
        activeRelativePath = resolvedRelativePath
        activePlaybackSpeed = 1.0f
        hasReachedReadyForCurrentBook = false

        _uiState.value = PlayerUiState(
            status = PlaybackStatus.LOADING,
            activeBookTitle = displayTitle,
            chapterLoadState = ChapterLoadState.LOADING
        )

        loadJob = scope.launch {
            val savedProgress = progressRepository.getProgress(bookId)
            val resumeMs = ResumePositionCalculator.computeResumePositionMs(
                savedPositionMs = savedProgress?.positionMs ?: 0L,
                durationMs = savedProgress?.durationMs?.takeIf { it > 0L }
            )
            val restoredSpeed = PlaybackSpeedConfig.clampAndSnap(
                savedProgress?.playbackSpeed ?: PlaybackSpeedConfig.DEFAULT_SPEED
            )
            activePlaybackSpeed = restoredSpeed

            _uiState.update { state ->
                state.copy(
                    activeBookTitle = savedProgress?.title?.takeIf { it.isNotBlank() } ?: displayTitle,
                    playbackSpeed = restoredSpeed,
                    currentPositionMs = resumeMs,
                    durationMs = savedProgress?.durationMs?.coerceAtLeast(0L) ?: 0L
                )
            }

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
            newPlayer.playbackParameters = PlaybackParameters(restoredSpeed, PITCH_NORMAL)
            newPlayer.setMediaItem(MediaItem.fromUri(bookId), resumeMs)
            newPlayer.prepare()
            newPlayer.playWhenReady = true

            loadSidecarChapters(settings, resolvedUrl)
        }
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
        _uiState.update { state ->
            state.copy(
                currentPositionMs = clamped,
                activeChapterIndex = ChapterNavigator.findActiveChapterIndex(state.chapters, clamped)
            )
        }
        persistProgressNow(positionOverrideMs = clamped)
    }

    fun previousChapter() {
        val state = _uiState.value
        val targetMs = ChapterNavigator.previousChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(targetMs)
    }

    fun nextChapter() {
        val state = _uiState.value
        val targetMs = ChapterNavigator.nextChapterStartMs(state.chapters, state.currentPositionMs) ?: return
        seekTo(targetMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        val normalized = PlaybackSpeedConfig.clampAndSnap(speed)
        activePlaybackSpeed = normalized
        _uiState.update { it.copy(playbackSpeed = normalized) }
        player?.playbackParameters = PlaybackParameters(normalized, PITCH_NORMAL)

        val bookId = activeBookId ?: return
        if (hasReachedReadyForCurrentBook) {
            persistProgressNow()
        } else {
            scope.launch(NonCancellable) {
                val existing = progressRepository.getProgress(bookId)
                if (existing != null) {
                    progressRepository.updatePlaybackSpeed(bookId, normalized)
                } else {
                    val snapshot = _uiState.value
                    progressRepository.saveProgress(
                        bookId = bookId,
                        title = snapshot.activeBookTitle,
                        relativePath = activeRelativePath,
                        positionMs = snapshot.currentPositionMs,
                        durationMs = snapshot.durationMs,
                        playbackSpeed = normalized
                    )
                }
            }
        }
    }

    fun persistProgressNow(positionOverrideMs: Long? = null) {
        val bookId = activeBookId ?: return
        val currentPlayer = player ?: return
        if (!hasReachedReadyForCurrentBook) return

        val snapshot = _uiState.value
        val positionMs = (positionOverrideMs ?: currentPlayer.currentPosition).coerceAtLeast(0L)
        val durationMs = currentPlayer.duration
            .takeIf { it != C.TIME_UNSET && it > 0L }
            ?: snapshot.durationMs

        scope.launch(NonCancellable) {
            progressRepository.saveProgress(
                bookId = bookId,
                title = snapshot.activeBookTitle,
                relativePath = activeRelativePath,
                positionMs = positionMs,
                durationMs = durationMs,
                playbackSpeed = activePlaybackSpeed
            )
        }
    }

    fun release() {
        persistProgressNow()
        loadJob?.cancel()
        chapterFetchJob?.cancel()
        stopPositionTicker()
        stopAutoSaveTicker()
        releasePlayerInstance()
        scope.cancel()
    }

    private fun loadSidecarChapters(settings: WebDavSettings, bookUrl: HttpUrl) {
        chapterFetchJob?.cancel()
        chapterFetchJob = scope.launch {
            when (val result = chapterClient.fetchChapters(settings, bookUrl)) {
                is ChapterFetchResult.Loaded -> {
                    val bookChapters = result.bookChapters
                    _uiState.update { state ->
                        val resolvedTitle = bookChapters.title.ifBlank { state.activeBookTitle }
                        val resolvedDuration = if (state.durationMs > 0L) {
                            state.durationMs
                        } else {
                            bookChapters.durationMs
                        }
                        state.copy(
                            activeBookTitle = resolvedTitle,
                            durationMs = resolvedDuration,
                            chapterLoadState = if (bookChapters.chapters.isEmpty()) {
                                ChapterLoadState.UNAVAILABLE
                            } else {
                                ChapterLoadState.LOADED
                            },
                            chapters = bookChapters.chapters,
                            activeChapterIndex = ChapterNavigator.findActiveChapterIndex(
                                bookChapters.chapters,
                                state.currentPositionMs
                            )
                        )
                    }
                }
                ChapterFetchResult.NotFound,
                ChapterFetchResult.Unavailable -> {
                    _uiState.update { state ->
                        state.copy(
                            chapterLoadState = ChapterLoadState.UNAVAILABLE,
                            chapters = emptyList(),
                            activeChapterIndex = null
                        )
                    }
                }
            }
        }
    }

    private fun releasePlayerInstance() {
        chapterFetchJob?.cancel()
        chapterFetchJob = null
        stopPositionTicker()
        stopAutoSaveTicker()
        player?.let { existing ->
            existing.removeListener(playerListener)
            existing.release()
        }
        player = null
        hasReachedReadyForCurrentBook = false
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

    private fun startAutoSaveTicker() {
        if (autoSaveJob?.isActive == true) return
        autoSaveJob = scope.launch {
            while (isActive) {
                delay(AUTO_SAVE_INTERVAL_MS)
                persistProgressNow()
            }
        }
    }

    private fun stopAutoSaveTicker() {
        autoSaveJob?.cancel()
        autoSaveJob = null
    }

    private fun updatePlayerMetrics(
        statusOverride: PlaybackStatus? = null,
        clearError: Boolean = false
    ) {
        val currentPlayer = player ?: return
        val duration = currentPlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val position = currentPlayer.currentPosition.coerceAtLeast(0L)

        _uiState.update { state ->
            val resolvedDuration = if (duration > 0L) duration else state.durationMs
            state.copy(
                status = statusOverride ?: state.status,
                isPlaying = currentPlayer.isPlaying,
                currentPositionMs = position,
                durationMs = resolvedDuration,
                activeChapterIndex = ChapterNavigator.findActiveChapterIndex(state.chapters, position),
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
        const val AUTO_SAVE_INTERVAL_MS = 5_000L
        const val PITCH_NORMAL = 1.0f
    }
}
